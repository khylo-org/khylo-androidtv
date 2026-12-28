package org.khylo.tv.core.ui.startup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.khylo.tv.core.auth.model.AuthenticatingState
import org.khylo.tv.core.auth.model.AutomaticAuthenticateMethod
import org.khylo.tv.core.auth.model.ConnectedQuickConnectState
import org.khylo.tv.core.auth.model.CredentialAuthenticateMethod
import org.khylo.tv.core.auth.model.LoginState
import org.khylo.tv.core.auth.model.PendingQuickConnectState
import org.khylo.tv.core.auth.model.QuickConnectAuthenticateMethod
import org.khylo.tv.core.auth.model.QuickConnectState
import org.khylo.tv.core.auth.model.Server
import org.khylo.tv.core.auth.model.UnavailableQuickConnectState
import org.khylo.tv.core.auth.model.UnknownQuickConnectState
import org.khylo.tv.core.auth.model.User
import org.khylo.tv.core.auth.repository.AuthenticationRepository
import org.khylo.tv.core.auth.repository.ServerRepository
import org.khylo.tv.core.util.sdk.forUser
import org.khylo.sdk.KhyloSdk
import org.khylo.sdk.api.client.extensions.quickConnectApi
import org.khylo.sdk.model.DeviceInfo
import timber.log.Timber
import java.util.UUID
import kotlin.time.TimeSource

class UserLoginViewModel(
	sdk: KhyloSdk,
	private val serverRepository: ServerRepository,
	private val authenticationRepository: AuthenticationRepository,
	private val defaultDeviceInfo: DeviceInfo,
) : ViewModel() {
	private val _loginState = MutableStateFlow<LoginState?>(null)
	val loginState = _loginState.asStateFlow()

	var forcedUsername: String? = null

	private val _server = MutableStateFlow<Server?>(null)
	val server = _server.asStateFlow()

	private val quickConnectApi = sdk.createApi()
	private var quickConnectSecret: String? = null
	private var quickConnectJob: Job? = null
	private val _quickConnectState = MutableStateFlow<QuickConnectState>(UnknownQuickConnectState)
	val quickConnectState = _quickConnectState.asStateFlow()
	fun authenticate(server: Server, user: User): Flow<LoginState> =
		authenticationRepository.authenticate(server, AutomaticAuthenticateMethod(user))

	private var loginJob: Job? = null

	fun login(username: String, password: String) {
		val server = server.value ?: return
		loginJob?.cancel()
		_loginState.value = AuthenticatingState
		loginJob = authenticationRepository.authenticate(server, CredentialAuthenticateMethod(username, password)).onEach {
			_loginState.value = it
		}.launchIn(viewModelScope)
	}

	/** Gives up on a name and password sign-in that hasn't finished, so its late answer can't sign anyone in. */
	fun cancelLogin() {
		loginJob?.cancel()
		loginJob = null
		_loginState.value = null
	}

	fun clearLoginState() {
		quickConnectJob?.cancel()
		quickConnectJob = null
		quickConnectSecret = null
		_loginState.value = null
		_quickConnectState.value = UnknownQuickConnectState
	}

	/**
	 * Start a new Quick Connect flow. Does nothing when already active.
	 *
	 * The flow keeps a usable code on screen by itself: a new one is asked for a minute before the
	 * old one runs out, a code the server no longer knows (404) is replaced, and any other failed
	 * check just waits and checks again. "Turned off" is shown only when the server says so (401).
	 */
	suspend fun initiateQuickconnect() {
		// Already initialized
		if (quickConnectState.value != UnknownQuickConnectState) return
		if (quickConnectJob?.isActive == true) return

		val server = server.value ?: return
		quickConnectSecret = null
		quickConnectJob = viewModelScope.launch { runQuickConnect(server) }
	}

	private class IssuedCode(val secret: String, val code: String)

	private suspend fun runQuickConnect(server: Server) {
		var issued: IssuedCode? = null
		var issuedAt = TimeSource.Monotonic.markNow()

		while (currentCoroutineContext().isActive) {
			// A first code, or a fresh one before the old one runs out
			if (issued == null || QuickConnectRules.isTimeForNewCode(issuedAt.elapsedNow())) {
				try {
					val fresh = requestCode(server)
					issued = fresh
					issuedAt = TimeSource.Monotonic.markNow()
					quickConnectSecret = fresh.secret
					_quickConnectState.emit(PendingQuickConnectState(fresh.code))
				} catch (err: CancellationException) {
					throw err
				} catch (err: Exception) {
					Timber.e(err, "Unable to get a QuickConnect code")
					if (QuickConnectRules.afterGettingCodeFailed(err) == QuickConnectRules.AfterGettingCode.TurnedOff) {
						_quickConnectState.emit(UnavailableQuickConnectState)
						return
					}
					// Otherwise keep the code that is showing (if any) and try again at the next check
				}
			}

			delay(QuickConnectRules.CHECK_EVERY)
			val current = issued ?: continue

			val state = try {
				withContext(Dispatchers.IO) { quickConnectApi.quickConnectApi.getQuickConnectState(secret = current.secret).content }
			} catch (err: CancellationException) {
				throw err
			} catch (err: Exception) {
				Timber.e(err, "Unable to check the QuickConnect code")
				if (QuickConnectRules.afterCheckFailed(err) == QuickConnectRules.AfterCheck.NewCode) {
					// The server doesn't know this code any more: show the spinner and ask for a new one
					issued = null
					quickConnectSecret = null
					_quickConnectState.emit(UnknownQuickConnectState)
				}
				continue
			}

			if (state.authenticated) {
				_quickConnectState.emit(ConnectedQuickConnectState)
				authenticationRepository.authenticate(server, QuickConnectAuthenticateMethod(state.secret)).collect {
					_loginState.emit(it)
				}
				return
			}
			_quickConnectState.emit(PendingQuickConnectState(state.code))
		}
	}

	private suspend fun requestCode(server: Server): IssuedCode {
		val response = withContext(Dispatchers.IO) {
			quickConnectApi.update(
				baseUrl = server.address,
				deviceInfo = defaultDeviceInfo.forUser(UUID.randomUUID()),
			)

			quickConnectApi.quickConnectApi.initiateQuickConnect().content
		}
		return IssuedCode(response.secret, response.code)
	}

	fun setServer(id: UUID?) {
		_server.value = serverRepository.storedServers.value
			.firstOrNull { it.id == id }
	}
}
