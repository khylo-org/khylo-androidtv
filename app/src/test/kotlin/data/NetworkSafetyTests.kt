package org.khylo.tv.data

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

private fun chainFor(
	request: Request,
	onProceed: (Request) -> Unit = {},
): Interceptor.Chain {
	val chain = mockk<Interceptor.Chain>()
	every { chain.request() } returns request
	every { chain.proceed(any()) } answers {
		onProceed(firstArg())
		mockk<Response>()
	}
	return chain
}

class NetworkSafetyTests : FunSpec({
	context("signing requests to the server in") {
		val server = "http://10.1.2.3:8096".toHttpUrl()

		fun send(url: String, signedIn: () -> ServerSignIn?, existing: String? = null): Request? {
			var sent: Request? = null
			val request = Request.Builder().url(url).apply { existing?.let { header("Authorization", it) } }.build()
			ServerAuthInterceptor(signedIn).intercept(chainFor(request) { sent = it })
			return sent
		}

		test("requests to the server get the header") {
			val sent = send("http://10.1.2.3:8096/Khylo/Disc/1/Image?menu=true", { ServerSignIn(server, "MediaBrowser Token=\"abc\"") })

			sent?.header("Authorization") shouldBe "MediaBrowser Token=\"abc\""
			sent?.url?.toString() shouldBe "http://10.1.2.3:8096/Khylo/Disc/1/Image?menu=true"
		}

		test("another host, port or scheme never gets the key") {
			val signedIn = { ServerSignIn(server, "MediaBrowser Token=\"abc\"") }

			send("http://10.1.2.4:8096/x", signedIn)?.header("Authorization") shouldBe null
			send("http://10.1.2.3:8097/x", signedIn)?.header("Authorization") shouldBe null
			send("https://10.1.2.3:8096/x", signedIn)?.header("Authorization") shouldBe null
			send("https://image.tmdb.org/t/p/w500/poster.jpg", signedIn)?.header("Authorization") shouldBe null
		}

		test("a request that already has its own header keeps it") {
			val sent = send("http://10.1.2.3:8096/x", { ServerSignIn(server, "MediaBrowser Token=\"abc\"") }, existing = "MediaBrowser Token=\"own\"")

			sent?.header("Authorization") shouldBe "MediaBrowser Token=\"own\""
		}

		test("nobody signed in means no header, and the key is read for every request") {
			var current: ServerSignIn? = null
			val signedIn = { current }

			send("http://10.1.2.3:8096/x", signedIn)?.header("Authorization") shouldBe null

			current = ServerSignIn(server, "MediaBrowser Token=\"first\"")
			send("http://10.1.2.3:8096/x", signedIn)?.header("Authorization") shouldBe "MediaBrowser Token=\"first\""

			current = ServerSignIn(server, "MediaBrowser Token=\"second\"")
			send("http://10.1.2.3:8096/x", signedIn)?.header("Authorization") shouldBe "MediaBrowser Token=\"second\""
		}
	}

	context("stream addresses") {
		test("the sign-in key is taken out, whatever it is called") {
			StreamAddress.withoutAccessToken("http://10.0.0.5:8096/videos/1/master.m3u8?DeviceId=d&ApiKey=secret&MediaSourceId=m") shouldBe
				"http://10.0.0.5:8096/videos/1/master.m3u8?DeviceId=d&MediaSourceId=m"
			StreamAddress.withoutAccessToken("https://khylo.example.com/videos/1/master.m3u8?api_key=secret") shouldBe
				"https://khylo.example.com/videos/1/master.m3u8"
			StreamAddress.withoutAccessToken("http://10.0.0.5/v?APIKEY=a&x=1&apikey=b") shouldBe "http://10.0.0.5/v?x=1"
		}

		test("an address without a key, or that isn't an address, is left alone") {
			StreamAddress.withoutAccessToken("http://10.0.0.5:8096/videos/1/stream?static=true&mediaSourceId=m") shouldBe
				"http://10.0.0.5:8096/videos/1/stream?static=true&mediaSourceId=m"
			StreamAddress.withoutAccessToken("not an address") shouldBe "not an address"
		}

		test("it works on an address without its host too, and keeps the rest exactly as it was") {
			StreamAddress.withoutAccessToken("/videos/1/master.m3u8?ApiKey=secret") shouldBe "/videos/1/master.m3u8"
			StreamAddress.withoutAccessToken("/v?a=%2F&ApiKey=s&b=c#frag") shouldBe "/v?a=%2F&b=c#frag"
		}
	}
})
