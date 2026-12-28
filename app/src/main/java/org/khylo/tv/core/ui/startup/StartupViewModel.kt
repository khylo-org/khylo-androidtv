package org.khylo.tv.core.ui.startup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.khylo.tv.core.auth.model.AuthenticationSortBy
import org.khylo.tv.core.auth.model.AutomaticAuthenticateMethod
import org.khylo.tv.core.auth.model.LoginState
import org.khylo.tv.core.auth.model.PrivateUser
import org.khylo.tv.core.auth.model.Server
import org.khylo.tv.core.auth.model.User
import org.khylo.tv.core.auth.repository.AuthenticationRepository
import org.khylo.tv.core.auth.repository.ServerRepository
import org.khylo.tv.core.auth.repository.ServerUserRepository
import org.khylo.tv.core.auth.store.AuthenticationPreferences
import java.util.UUID

class StartupViewModel(
	private val serverRepository: ServerRepository,
	private val serverUserRepository: ServerUserRepository,
	private val authenticationRepository: AuthenticationRepository,
	private val authenticationPreferences: AuthenticationPreferences,
) : ViewModel() {
	val storedServers = serverRepository.storedServers
	val discoveredServers = serverRepository.discoveredServers

	private val _users = MutableStateFlow<List<User>>(emptyList())
	val users = _users.asStateFlow()

	private val userComparator = compareByDescending<User> { user ->
		if (
			authenticationPreferences[AuthenticationPreferences.sortBy] == AuthenticationSortBy.LAST_USE &&
			user is PrivateUser
		) user.lastUsed
		else null
	}.thenBy { user -> user.name }

	private val discoveryMutex = Mutex()

	// True while the home network is being searched for servers, so the screen can say so
	private val _searching = MutableStateFlow(false)
	val searching = _searching.asStateFlow()

	fun getServer(id: UUID) = serverRepository.storedServers.value
		.find { it.id == id }

	private var usersJob: Job? = null

	fun loadUsers(server: Server) {
		// Only the server on screen: a slow answer from the one before must not replace its profiles
		usersJob?.cancel()
		usersJob = viewModelScope.launch {
			val storedUsers = serverUserRepository.getStoredServerUsers(server)
			_users.value = storedUsers.sortedWith(userComparator)

			val storedUserIds = storedUsers.map { it.id }
			val publicUsers = serverUserRepository.getPublicServerUsers(server)
				.filterNot { it.id in storedUserIds }
			_users.value = (storedUsers + publicUsers).sortedWith(userComparator)
		}
	}

	fun addServer(address: String) = serverRepository.addServer(address)

	fun deleteServer(serverId: UUID) {
		viewModelScope.launch { serverRepository.deleteServer(serverId) }
	}

	fun authenticate(server: Server, user: User): Flow<LoginState> =
		authenticationRepository.authenticate(server, AutomaticAuthenticateMethod(user))

	fun getUserImage(server: Server, user: User): String? =
		authenticationRepository.getUserImageUrl(server, user)

	fun loadDiscoveryServers() {
		// Only run one discovery process at a time
		if (discoveryMutex.isLocked) return

		viewModelScope.launch(Dispatchers.IO) {
			discoveryMutex.withLock {
				_searching.value = true
				try {
					serverRepository.loadDiscoveryServers()
				} finally {
					_searching.value = false
				}
			}
		}
	}

	fun reloadStoredServers() {
		viewModelScope.launch { serverRepository.loadStoredServers() }
	}

	suspend fun getLastServer(): Server? {
		serverRepository.loadStoredServers()
		return serverRepository.storedServers.value.maxByOrNull { it.dateLastAccessed }
	}

	suspend fun updateServer(server: Server): Boolean = serverRepository.updateServer(server)
}

