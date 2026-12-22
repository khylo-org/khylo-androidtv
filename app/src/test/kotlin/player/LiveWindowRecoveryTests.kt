package org.khylo.tv.player

import androidx.media3.common.PlaybackException
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class LiveWindowRecoveryTests : FunSpec({
	val behind = PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW

	test("falling behind the live window jumps back to live") {
		LiveWindowRecovery().shouldJumpToLive(behind) shouldBe true
	}

	test("any other error is not a reason to jump") {
		val recovery = LiveWindowRecovery()
		recovery.shouldJumpToLive(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED) shouldBe false
		recovery.shouldJumpToLive(PlaybackException.ERROR_CODE_DECODING_FAILED) shouldBe false
		recovery.shouldJumpToLive(PlaybackException.ERROR_CODE_UNSPECIFIED) shouldBe false
	}

	test("a channel that keeps falling behind ends on the error after three jumps in a row") {
		val recovery = LiveWindowRecovery()
		recovery.shouldJumpToLive(behind) shouldBe true
		recovery.shouldJumpToLive(behind) shouldBe true
		recovery.shouldJumpToLive(behind) shouldBe true
		recovery.shouldJumpToLive(behind) shouldBe false
	}

	test("once playback is ready again, the next fall behind is a new one") {
		val recovery = LiveWindowRecovery()
		repeat(3) { recovery.shouldJumpToLive(behind) shouldBe true }
		recovery.playbackRecovered()
		recovery.shouldJumpToLive(behind) shouldBe true
	}
})
