package org.khylo.tv.core.ui.browsing

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import org.khylo.sdk.api.client.ApiClient
import org.khylo.sdk.api.sockets.subscribe
import org.khylo.sdk.model.api.LibraryChangedMessage
import org.khylo.tv.core.ui.navigation.ProvideRouter
import org.khylo.tv.core.ui.settings.Routes
import org.khylo.tv.core.ui.settings.composable.SettingsDialog
import org.khylo.tv.core.ui.settings.composable.SettingsRouterContent
import org.khylo.tv.core.ui.settings.routes
import java.util.UUID
import kotlin.time.Duration.Companion.seconds

fun BrowseGridFragment.createSettingsVisibility() = MutableStateFlow(false)

/**
 * New media in the library being browsed: while this grid is on screen it looks at the library again when the server pushes a
 * change, and every 90 seconds (a library that was new and empty sends nothing, and a connection can drop). The grid decides
 * whether that is safe to do right now, see recheckLibrary. Without this a library you leave open never shows what arrived.
 */
fun BrowseGridFragment.refreshWhenLibraryChanges(api: ApiClient) {
	lifecycleScope.launch {
		lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
			api.webSocket.subscribe<LibraryChangedMessage>()
				.onEach {
					// Give the server a moment to finish with the new files
					delay(1.5.seconds)
					recheckLibrary()
				}
				.launchIn(this)

			launch {
				while (isActive) {
					delay(LIBRARY_RECHECK)
					recheckLibrary()
				}
			}
		}
	}
}

// How often an open library grid looks at its library again
private val LIBRARY_RECHECK = 90.seconds

fun BrowseGridFragment.addSettings(
	view: ComposeView,
	itemId: UUID,
	displayPreferencesId: String,
	visible: MutableStateFlow<Boolean>,
) {
	view.setContent {
		val isVisible by visible.collectAsState(false)

		ProvideRouter(
			routes,
			Routes.LIBRARIES_DISPLAY,
			mapOf("itemId" to itemId.toString(), "displayPreferencesId" to displayPreferencesId)
		) {
			SettingsDialog(
				visible = isVisible,
				onDismissRequest = {
					visible.value = false
					onResume()
				}
			) {
				SettingsRouterContent()
			}
		}
	}
}
