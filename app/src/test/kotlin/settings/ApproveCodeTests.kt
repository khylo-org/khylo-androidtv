package org.khylo.tv.settings

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

class ApproveCodeTests : FunSpec({
	test("a code is typed in capitals, letters and digits only, six at most") {
		ApproveCode.clean("ab-c 12") shouldBe "ABC12"
		ApproveCode.clean("abc123xyz") shouldBe "ABC123"
		ApproveCode.clean("") shouldBe ""
	}

	test("the letters O, I and L are kept, new codes no longer use them but a typed one is read by the server") {
		ApproveCode.clean("o1il0l") shouldBe "O1IL0L"
		ApproveCode.clean("OIL") shouldBe "OIL"
	}

	test("each result says plainly what happened") {
		ApproveCode.message(ApproveCode.Result.ResetApproved("mom")) shouldContain "new password for mom"
		ApproveCode.message(ApproveCode.Result.DeviceSignedIn) shouldContain "sign in as you"
		ApproveCode.message(ApproveCode.Result.TooManyTries) shouldContain "Too many wrong codes"
		ApproveCode.message(ApproveCode.Result.NotFound) shouldContain "didn't work"
		ApproveCode.message(ApproveCode.Result.Unreachable) shouldContain "Couldn't reach"
	}
})
