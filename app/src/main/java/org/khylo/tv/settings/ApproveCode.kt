package org.khylo.tv.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.khylo.sdk.api.client.ApiClient
import org.khylo.tv.app.navigator
import org.khylo.tv.design.KButton
import org.khylo.tv.design.KButtonStyle
import org.khylo.tv.design.KText
import org.khylo.tv.design.KTextField
import org.khylo.tv.design.KhyloColors
import org.khylo.tv.design.KhyloType
import org.khylo.tv.design.autoFocusContent
import org.koin.compose.koinInject

/**
 * What typing a code on the TV can do (Docs/SIGN_IN.md): approve this person's own "Forgot password" request (shown on a
 * sign-in page), or let a device that shows a Quick Connect code sign in as them.
 */
internal object ApproveCode {
	const val LENGTH = 6

	/** Letters and digits only, in capitals, at most six: the way codes are shown. */
	fun clean(text: String): String = text.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }.take(LENGTH)

	sealed interface Result {
		data class ResetApproved(val userName: String) : Result
		data object DeviceSignedIn : Result
		data object TooManyTries : Result
		data object NotFound : Result
		data object Unreachable : Result
	}

	fun message(result: Result): String = when (result) {
		is Result.ResetApproved -> "Approved. The sign-in page can now choose a new password for ${result.userName}."
		Result.DeviceSignedIn -> "Approved. The device will sign in as you in a few seconds."
		Result.TooManyTries -> "Too many wrong codes. Try again in a few minutes."
		Result.NotFound -> "That code didn't work. Codes last 10 minutes; check the screen that shows it for its current code."
		Result.Unreachable -> "Couldn't reach your Khylo server. Try again."
	}
}

/** Talks to the server as the person signed in on this TV. */
private class ApproveCodeApi(private val api: ApiClient, private val http: OkHttpClient) {
	private val json = Json { ignoreUnknownKeys = true }

	private fun request(path: String) = Request.Builder()
		.url("${api.baseUrl}$path")
		.header("Authorization", "MediaBrowser Token=\"${api.accessToken}\"")

	// A password reset code first, then a device's Quick Connect code
	suspend fun approve(code: String): ApproveCode.Result = withContext(Dispatchers.IO) {
		runCatching {
			val body = "{\"Code\":\"$code\"}".toRequestBody("application/json".toMediaType())
			http.newCall(request("/Khylo/PasswordReset/Approve").post(body).build()).execute().use { response ->
				when (response.code) {
					200 -> {
						val name = json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject["UserName"]?.jsonPrimitive?.content
						return@runCatching ApproveCode.Result.ResetApproved(name ?: "you")
					}
					409 -> return@runCatching ApproveCode.Result.ResetApproved("you")
					429 -> return@runCatching ApproveCode.Result.TooManyTries
					else -> Unit
				}
			}
			http.newCall(request("/QuickConnect/Authorize?code=$code").post(ByteArray(0).toRequestBody()).build()).execute().use { response ->
				if (response.isSuccessful) ApproveCode.Result.DeviceSignedIn else ApproveCode.Result.NotFound
			}
		}.getOrElse { ApproveCode.Result.Unreachable }
	}
}

/**
 * Settings, Approve a code: type a code shown on a sign-in page (your own password reset) or on a device that wants to sign in
 * as you (Quick Connect).
 */
@Composable
fun ApproveCodeScreen() {
	val navigator = navigator()
	val api = koinInject<ApiClient>()
	val http = koinInject<OkHttpClient>()
	val approver = remember { ApproveCodeApi(api, http) }
	val scope = rememberCoroutineScope()
	var code by remember { mutableStateOf("") }
	var busy by remember { mutableStateOf(false) }
	var result by remember { mutableStateOf<ApproveCode.Result?>(null) }

	fun approve() {
		if (code.length != ApproveCode.LENGTH || busy) return
		busy = true
		result = null
		scope.launch {
			result = approver.approve(code)
			busy = false
			if (result is ApproveCode.Result.ResetApproved || result == ApproveCode.Result.DeviceSignedIn) code = ""
		}
	}

	Box(Modifier.fillMaxSize().background(KhyloColors.Background), contentAlignment = Alignment.Center) {
		Column(Modifier.width(620.dp).autoFocusContent(Unit)) {
			KText("Approve a code", style = KhyloType.Title)
			Spacer(Modifier.height(12.dp))
			KText(
				"Type the 6-character code from a sign-in page where you chose Forgot password, or from a device that wants to sign " +
					"in as you. Only approve codes you asked for.",
				style = KhyloType.Body,
				color = KhyloColors.TextSecondary,
			)
			Spacer(Modifier.height(28.dp))
			KTextField(
				value = code,
				onValueChange = { code = ApproveCode.clean(it) },
				label = "Code",
				placeholder = "ABC123",
				onDone = ::approve,
				modifier = Modifier.width(320.dp),
			)
			Spacer(Modifier.height(24.dp))
			Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
				KButton(
					if (busy) "Approving…" else "Approve",
					onClick = ::approve,
					style = KButtonStyle.Primary,
					enabled = !busy && code.length == ApproveCode.LENGTH,
				)
				KButton("Done", onClick = { navigator.back() })
			}
			result?.let {
				Spacer(Modifier.height(20.dp))
				KText(ApproveCode.message(it), style = KhyloType.Body)
			}
		}
	}
}
