package org.khylo.tv.player

import androidx.media3.common.PlaybackException

/**
 * A live channel only keeps a short stretch of what was just on air (the server keeps the last 45 minutes).
 * Pause for longer, or lose the connection for long enough, and the position falls out the back of that stretch:
 * the player stops with "behind live window". That isn't a failure of the channel: the right answer is to
 * jump back to what's on now and carry on, not to say "This couldn't play".
 *
 * One instance per player. It lets a few jumps in a row through, so a channel that really is broken still ends
 * on the error message instead of jumping forever; reaching READY again clears the count.
 */
internal class LiveWindowRecovery(private val maxInARow: Int = 3) {
	private var inARow = 0

	/** True when this error is "behind the live window" and the player should jump back to live. */
	fun shouldJumpToLive(errorCode: Int): Boolean {
		if (errorCode != PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) return false
		if (inARow >= maxInARow) return false
		inARow++
		return true
	}

	/** The player got going again: the next fall behind is a new one. */
	fun playbackRecovered() {
		inARow = 0
	}
}
