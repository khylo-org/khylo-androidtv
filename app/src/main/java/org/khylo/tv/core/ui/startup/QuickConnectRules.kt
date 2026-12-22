package org.khylo.tv.core.ui.startup

import org.khylo.sdk.api.client.exception.InvalidStatusException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * What "Sign in with a code" does when the server answers badly. A code lives ten minutes; the screen has to
 * keep showing a usable one without anyone pressing anything, and must only say "turned off" when the server
 * really says so.
 */
internal object QuickConnectRules {
	/** How often the server is asked whether the code was approved. */
	val CHECK_EVERY: Duration = 5.seconds

	/** A new code is asked for this long after the last one, a minute before the old one runs out. */
	val NEW_CODE_AFTER: Duration = 9.minutes

	/** What to do after asking the server for a code failed. */
	enum class AfterGettingCode {
		/** The server says signing in with a code is off (401). */
		TurnedOff,

		/** Anything else (no connection, a busy server): ask again shortly. */
		TryAgain,
	}

	/** What to do after checking a code failed. */
	enum class AfterCheck {
		/** The server no longer knows the code (404): it ran out. Show a spinner and ask for a new one. */
		NewCode,

		/** Any other failure: keep showing the code and check again. */
		KeepCode,
	}

	fun afterGettingCodeFailed(error: Throwable): AfterGettingCode =
		if (statusOf(error) == 401) AfterGettingCode.TurnedOff else AfterGettingCode.TryAgain

	fun afterCheckFailed(error: Throwable): AfterCheck =
		if (statusOf(error) == 404) AfterCheck.NewCode else AfterCheck.KeepCode

	fun isTimeForNewCode(age: Duration): Boolean = age >= NEW_CODE_AFTER

	/** The HTTP status the server answered with, looking through whatever wrapped it. */
	private fun statusOf(error: Throwable): Int? {
		var current: Throwable? = error
		var depth = 0
		while (current != null && depth < 8) {
			if (current is InvalidStatusException) return current.status
			current = current.cause
			depth++
		}
		return null
	}
}
