package org.khylo.tv.core.ui.startup

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.khylo.sdk.api.client.exception.ApiClientException
import org.khylo.sdk.api.client.exception.InvalidStatusException
import org.khylo.sdk.api.client.exception.TimeoutException
import java.io.IOException
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class QuickConnectRulesTests : FunSpec({
	test("a 404 on a check means the code ran out: get a new one") {
		QuickConnectRules.afterCheckFailed(InvalidStatusException(404)) shouldBe QuickConnectRules.AfterCheck.NewCode
	}

	test("a 404 is found even when something wrapped it") {
		QuickConnectRules.afterCheckFailed(ApiClientException("wrapped", InvalidStatusException(404))) shouldBe QuickConnectRules.AfterCheck.NewCode
	}

	test("any other failed check keeps the code and tries again") {
		QuickConnectRules.afterCheckFailed(InvalidStatusException(500)) shouldBe QuickConnectRules.AfterCheck.KeepCode
		QuickConnectRules.afterCheckFailed(InvalidStatusException(401)) shouldBe QuickConnectRules.AfterCheck.KeepCode
		QuickConnectRules.afterCheckFailed(InvalidStatusException(503)) shouldBe QuickConnectRules.AfterCheck.KeepCode
		QuickConnectRules.afterCheckFailed(IOException("no route")) shouldBe QuickConnectRules.AfterCheck.KeepCode
		QuickConnectRules.afterCheckFailed(ApiClientException("something else")) shouldBe QuickConnectRules.AfterCheck.KeepCode
	}

	test("only a 401 on asking for a code means signing in with a code is turned off") {
		QuickConnectRules.afterGettingCodeFailed(InvalidStatusException(401)) shouldBe QuickConnectRules.AfterGettingCode.TurnedOff
		QuickConnectRules.afterGettingCodeFailed(ApiClientException("wrapped", InvalidStatusException(401))) shouldBe QuickConnectRules.AfterGettingCode.TurnedOff
	}

	test("every other failure to get a code is tried again, never called turned off") {
		QuickConnectRules.afterGettingCodeFailed(InvalidStatusException(404)) shouldBe QuickConnectRules.AfterGettingCode.TryAgain
		QuickConnectRules.afterGettingCodeFailed(InvalidStatusException(500)) shouldBe QuickConnectRules.AfterGettingCode.TryAgain
		QuickConnectRules.afterGettingCodeFailed(IOException("connection reset")) shouldBe QuickConnectRules.AfterGettingCode.TryAgain
		QuickConnectRules.afterGettingCodeFailed(TimeoutException("slow", null)) shouldBe QuickConnectRules.AfterGettingCode.TryAgain
	}

	test("a new code is asked for a minute before the old one runs out") {
		QuickConnectRules.isTimeForNewCode(0.seconds) shouldBe false
		QuickConnectRules.isTimeForNewCode(8.minutes + 59.seconds) shouldBe false
		QuickConnectRules.isTimeForNewCode(9.minutes) shouldBe true
		QuickConnectRules.isTimeForNewCode(10.minutes) shouldBe true
	}

	test("the code is checked every five seconds") {
		QuickConnectRules.CHECK_EVERY shouldBe 5.seconds
	}
})
