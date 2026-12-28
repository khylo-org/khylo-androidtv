package org.khylo.tv.core.auth.repository

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.khylo.tv.core.auth.model.ApiClientErrorLoginState
import org.khylo.tv.core.auth.model.AuthenticateMethod
import org.khylo.tv.core.auth.model.AuthenticatedState
import org.khylo.tv.core.auth.model.AuthenticatingState
import org.khylo.tv.core.auth.model.AuthenticationStoreUser
import org.khylo.tv.core.auth.model.AutomaticAuthenticateMethod
import org.khylo.tv.core.auth.model.CredentialAuthenticateMethod
import org.khylo.tv.core.auth.model.LoginState
import org.khylo.tv.core.auth.model.PrivateUser
import org.khylo.tv.core.auth.model.QuickConnectAuthenticateMethod
import org.khylo.tv.core.auth.model.RequireSignInState
import org.khylo.tv.core.auth.model.Server
import org.khylo.tv.core.auth.model.ServerUnavailableState
import org.khylo.tv.core.auth.model.ServerVersionNotSupported
import org.khylo.tv.core.auth.model.User
import org.khylo.tv.core.auth.store.AuthenticationPreferences
import org.khylo.tv.core.auth.store.AuthenticationStore
import org.khylo.tv.core.util.apiclient.KhyloImage
import org.khylo.tv.core.util.apiclient.KhyloImageSource
import org.khylo.tv.core.util.apiclient.getUrl
import org.khylo.tv.core.util.apiclient.primaryImage
import org.khylo.tv.core.util.sdk.forUser
import org.khylo.sdk.KhyloSdk
import org.khylo.sdk.api.client.exception.ApiClientException
import org.khylo.sdk.api.client.exception.InvalidStatusException
import org.khylo.sdk.api.client.exception.TimeoutException
import org.khylo.sdk.api.client.extensions.authenticateUserByName
import org.khylo.sdk.api.client.extensions.authenticateWithQuickConnect
import org.khylo.sdk.api.client.extensions.sessionApi
import org.khylo.sdk.api.client.extensions.userApi
import org.khylo.sdk.model.DeviceInfo
import org.khylo.sdk.model.api.AuthenticationResult
import org.khylo.sdk.model.api.ImageType
import org.khylo.sdk.model.api.UserDto
import timber.log.Timber
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/**
 * Repository to manage authentication of the user in the app.
 */
interface AuthenticationRepository {
	fun authenticate(server: Server, method: AuthenticateMethod): Flow<LoginState>
	fun logout(user: User): Boolean
	fun getUserImageUrl(server: Server, user: User): String?
}

class AuthenticationRepositoryImpl(
	private val sdk: KhyloSdk,
	private val sessionRepository: SessionRepository,
	private val authenticationStore: AuthenticationStore,
	private val authenticationPreferences: AuthenticationPreferences,
	private val defaultDeviceInfo: DeviceInfo,
) : AuthenticationRepository {
	override fun authenticate(server: Server, method: AuthenticateMethod): Flow<LoginState> {
		return when (method) {
			is AutomaticAuthenticateMethod -> authenticateAutomatic(server, method.user)
			is CredentialAuthenticateMethod -> authenticateCredential(server, method.username, method.password)
			is QuickConnectAuthenticateMethod -> authenticateQuickConnect(server, method.secret)
			is org.khylo.tv.core.auth.model.AuthenticationResultMethod -> authenticateAuthenticationResult(server, method.result)
		}
	}

	private fun authenticateAutomatic(server: Server, user: User): Flow<LoginState> {
		Timber.i("Authenticating user ${user.id}")

		// Automatic logic is disabled when the always authenticate preference is enabled
		if (authenticationPreferences[AuthenticationPreferences.alwaysAuthenticate]) return flowOf(RequireSignInState)

		val authStoreUser = authenticationStore.getUser(server.id, user.id)
		// Try login with access token
		return if (authStoreUser?.accessToken != null) authenticateToken(server, user.withToken(authStoreUser.accessToken))
		// Require login
		else flowOf(RequireSignInState)
	}

	private fun authenticateCredential(server: Server, username: String, password: String) = flow {
		val api = sdk.createApi(server.address, deviceInfo = defaultDeviceInfo.forUser(username))
		val result = try {
			val response = api.userApi.authenticateUserByName(username, password)
			response.content
		} catch (err: TimeoutException) {
			Timber.e(err, "Failed to connect to server trying to sign in $username")
			emit(ServerUnavailableState)
			return@flow
		} catch (err: ApiClientException) {
			Timber.e(err, "Unable to sign in as $username")
			emit(ApiClientErrorLoginState(err))
			return@flow
		}

		emitAll(authenticateAuthenticationResult(server, result))
	}.flowOn(Dispatchers.IO)

	private fun authenticateQuickConnect(server: Server, secret: String) = flow {
		val api = sdk.createApi(server.address, deviceInfo = defaultDeviceInfo)
		val result = try {
			val response = api.userApi.authenticateWithQuickConnect(secret)
			response.content
		} catch (err: TimeoutException) {
			Timber.e(err, "Failed to connect to server")
			emit(ServerUnavailableState)
			return@flow
		} catch (err: ApiClientException) {
			Timber.e(err, "Unable to sign in with Quick Connect secret")
			emit(ApiClientErrorLoginState(err))
			return@flow
		}

		emitAll(authenticateAuthenticationResult(server, result))
	}.flowOn(Dispatchers.IO)

	private fun authenticateAuthenticationResult(server: Server, result: AuthenticationResult) = flow {
		val accessToken = result.accessToken ?: return@flow emit(RequireSignInState)
		val userInfo = result.user ?: return@flow emit(RequireSignInState)
		val user = PrivateUser(
			id = userInfo.id,
			serverId = server.id,
			name = userInfo.name!!,
			accessToken = result.accessToken,
			imageTag = userInfo.primaryImage?.tag,
			lastUsed = Instant.now().toEpochMilli(),
		)

		// A sign-in that was given up on (its screen was left) must not switch the TV when its answer arrives
		currentCoroutineContext().ensureActive()
		authenticateFinish(server, userInfo, accessToken)
		val success = setActiveSession(user, server)
		if (success) {
			emit(AuthenticatedState)
		} else {
			Timber.w("Failed to set active session after authenticating")
			if (!server.versionSupported) emit(ServerVersionNotSupported(server))
			else emit(RequireSignInState)
		}
	}.flowOn(Dispatchers.IO)

	private fun authenticateToken(server: Server, user: User) = flow {
		emit(AuthenticatingState)

		// The saved key is tried on a client of its own before anything on the TV changes, so a server that is off is
		// told apart from a key it no longer takes: only the second asks for the password
		val userInfo = try {
			sdk.createApi(server.address, accessToken = user.accessToken, deviceInfo = defaultDeviceInfo.forUser(user.id))
				.userApi.getCurrentUser().content
		} catch (err: TimeoutException) {
			Timber.e(err, "Failed to connect to server")
			emit(ServerUnavailableState)
			return@flow
		} catch (err: InvalidStatusException) {
			Timber.e(err, "Unable to sign in with the saved key")
			when {
				err.status == 401 -> emit(RequireSignInState)
				err.status >= 500 -> emit(ServerUnavailableState)
				else -> emit(ApiClientErrorLoginState(err))
			}
			return@flow
		} catch (err: ApiClientException) {
			Timber.e(err, "Unable to get current user data")
			emit(ApiClientErrorLoginState(err))
			return@flow
		}

		currentCoroutineContext().ensureActive()
		authenticateFinish(server, userInfo, user.accessToken.orEmpty())
		if (setActiveSession(user, server)) emit(AuthenticatedState)
		else if (!server.versionSupported) emit(ServerVersionNotSupported(server))
		// The key was just accepted, so whatever failed isn't the key
		else emit(ServerUnavailableState)
	}.flowOn(Dispatchers.IO)

	private suspend fun authenticateFinish(server: Server, userInfo: UserDto, accessToken: String) {
		val currentUser = authenticationStore.getUser(server.id, userInfo.id)

		val updatedUser = currentUser?.copy(
			name = userInfo.name!!,
			lastUsed = Instant.now().toEpochMilli(),
			imageTag = userInfo.primaryImage?.tag,
			accessToken = accessToken,
		) ?: AuthenticationStoreUser(
			name = userInfo.name!!,
			imageTag = userInfo.primaryImage?.tag,
			accessToken = accessToken,
		)
		authenticationStore.putUser(server.id, userInfo.id, updatedUser)
	}

	private suspend fun setActiveSession(user: User, server: Server): Boolean {
		val authenticated = sessionRepository.switchCurrentSession(server.id, user.id)

		if (authenticated) {
			// Update last use in store
			authenticationStore.getServer(server.id)?.let { storedServer ->
				authenticationStore.putServer(server.id, storedServer.copy(lastUsed = Instant.now().toEpochMilli()))
			}

			authenticationStore.getUser(server.id, user.id)?.let { storedUser ->
				authenticationStore.putUser(server.id, user.id, storedUser.copy(lastUsed = Instant.now().toEpochMilli()))
			}
		}

		return authenticated
	}

	// For telling the server a sign-in has ended: nothing waits for it, and its answer changes nothing here
	private val signOuts = CoroutineScope(SupervisorJob() + Dispatchers.IO)

	override fun logout(user: User): Boolean {
		val authStoreUser = authenticationStore.getUser(user.serverId, user.id) ?: return false

		// The old key is read before it is cleared, so the server can be told to end it
		authStoreUser.accessToken?.let { endServerSession(user, it) }

		return authenticationStore.putUser(user.serverId, user.id, authStoreUser.copy(accessToken = null))
	}

	/** One try, in the background: the TV is signed out whether the server hears of it or not. */
	private fun endServerSession(user: User, accessToken: String) {
		val server = authenticationStore.getServer(user.serverId) ?: return

		signOuts.launch {
			runCatching {
				// Its own client with the old key only, so a new sign-in is never touched
				val api = sdk.createApi(server.address, accessToken = accessToken, deviceInfo = defaultDeviceInfo.forUser(user.id))
				withTimeoutOrNull(10.seconds) { api.sessionApi.reportSessionEnded() }
			}.onFailure { Timber.w(it, "Couldn't end the session on the server") }
		}
	}

	override fun getUserImageUrl(server: Server, user: User): String? = user.imageTag?.let { primaryImageTag ->
		KhyloImage(
			item = user.id,
			source = KhyloImageSource.USER,
			type = ImageType.PRIMARY,
			tag = primaryImageTag,
			blurHash = null,
			aspectRatio = null,
			index = null
		)
	}?.getUrl(sdk.createApi(server.address))
}
