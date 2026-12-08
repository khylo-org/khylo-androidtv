package org.khylo.tv.startup

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.khylo.sdk.api.client.exception.InvalidStatusException
import org.khylo.sdk.api.client.exception.SecureConnectionException
import org.khylo.sdk.api.client.exception.TimeoutException
import org.khylo.sdk.discovery.RecommendedServerIssue
import org.khylo.sdk.model.ServerVersion
import org.khylo.tv.core.auth.model.UnableToConnectState
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class AddServerMessageTests : FunSpec({
	fun failed(vararg issues: RecommendedServerIssue) = UnableToConnectState(mapOf("http://192.168.1.5:8096" to issues.toList()))

	test("an address that answered as something else says so") {
		addServerFailureMessage(failed(RecommendedServerIssue.InvalidProductName("Other Server")), "192.168.1.5") shouldContain "isn't a Khylo server"
	}

	test("a server that is too old says to update it") {
		addServerFailureMessage(failed(RecommendedServerIssue.UnsupportedServerVersion(ServerVersion(10, 1, 0))), "192.168.1.5") shouldContain "too old"
	}

	test("a typed https address whose secure connection failed says so, without claiming home-made certificates can't work") {
		val message = addServerFailureMessage(failed(RecommendedServerIssue.SecureConnectionFailed(SecureConnectionException("bad"))), "https://khylo.example.com")
		message shouldContain "secure connection to that address failed"
		message shouldNotContain "won't work"
	}

	test("a name where nothing answered at all points to the home address") {
		val timedOut = RecommendedServerIssue.ServerUnreachable(TimeoutException("slow", SocketTimeoutException()))
		addServerFailureMessage(failed(timedOut), "khylo.example.com") shouldContain "use the server's home address"
		addServerFailureMessage(failed(timedOut), "192.168.1.5") shouldNotContain "home address instead"
		addServerFailureMessage(failed(RecommendedServerIssue.MissingSystemInfo(InvalidStatusException(503))), "khylo.example.com") shouldNotContain "home address instead"
	}

	test("each address tried says what happened there") {
		val state = UnableToConnectState(
			mapOf(
				"https://khylo.example.com" to listOf(RecommendedServerIssue.ServerUnreachable(TimeoutException("slow", SocketTimeoutException()))),
				"https://khylo.example.com:8096" to listOf(RecommendedServerIssue.ServerUnreachable(TimeoutException("refused", ConnectException()))),
				"http://khylo.example.com" to listOf(RecommendedServerIssue.MissingSystemInfo(InvalidStatusException(301))),
				"http://khylo.example.com:8096" to listOf(RecommendedServerIssue.MissingSystemInfo(InvalidStatusException(503))),
				"http://khylo.example.net" to listOf(RecommendedServerIssue.ServerUnreachable(TimeoutException("dns", UnknownHostException()))),
			)
		)
		val message = addServerFailureMessage(state, "khylo.example.com")
		message shouldContain "https://khylo.example.com: no answer within 3.5 seconds"
		message shouldContain "https://khylo.example.com:8096: the connection was refused or blocked"
		message shouldContain "http://khylo.example.com: it redirected elsewhere (HTTP 301)"
		message shouldContain "http://khylo.example.com:8096: it answered with an error (HTTP 503)"
		message shouldContain "http://khylo.example.net: the name wasn't found (DNS)"
	}

	test("an address nothing answered at gets the general sentence, and never says https is needed") {
		val timedOut = RecommendedServerIssue.ServerUnreachable(TimeoutException("slow"))
		addServerFailureMessage(failed(timedOut), "192.168.1.5") shouldContain "Couldn't reach a Khylo server there"
		addServerFailureMessage(failed(timedOut), "192.168.1.5") shouldNotContain "https://"
		addServerFailureMessage(failed(timedOut), "khylo.example.com") shouldNotContain "needs https://"
		addServerFailureMessage(failed(timedOut), "https://khylo.example.com") shouldNotContain "needs https://"
	}
})
