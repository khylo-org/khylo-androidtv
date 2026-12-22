package org.khylo.tv.data

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response

/** The server this TV is signed in to, and the Authorization header that signs requests to it in. */
class ServerSignIn(val server: HttpUrl, val authorization: String)

/**
 * Signs requests to the server this TV is signed in to, so a sign-in key never has to be put in an address (where it
 * would be kept in logs and could be handed to other apps). Only the same scheme, host and port get it, only when the
 * request doesn't already carry its own, and the key is read for each request, so switching profile is followed.
 */
class ServerAuthInterceptor(private val signedIn: () -> ServerSignIn?) : Interceptor {
	override fun intercept(chain: Interceptor.Chain): Response {
		val request = chain.request()
		val session = signedIn()
		if (session == null || request.header("Authorization") != null || !isSameServer(session.server, request.url)) {
			return chain.proceed(request)
		}
		return chain.proceed(request.newBuilder().header("Authorization", session.authorization).build())
	}

	companion object {
		fun isSameServer(server: HttpUrl, url: HttpUrl): Boolean =
			server.scheme == url.scheme && server.host.equals(url.host, ignoreCase = true) && server.port == url.port
	}
}

/** Addresses the server makes for playing something. */
object StreamAddress {
	private val tokenNames = setOf("apikey", "api_key")

	/**
	 * The address without the sign-in key the server puts in it. The players send the key in a header, which also covers
	 * every part of a stream the playlist points to, so the address doesn't need it.
	 */
	fun withoutAccessToken(address: String): String {
		val queryStart = address.indexOf('?')
		if (queryStart < 0) return address
		val queryEnd = address.indexOf('#', queryStart).let { if (it < 0) address.length else it }
		val parts = address.substring(queryStart + 1, queryEnd).split('&').filter { it.isNotEmpty() }
		val kept = parts.filter { it.substringBefore('=').lowercase() !in tokenNames }
		if (kept.size == parts.size) return address
		return address.substring(0, queryStart) + (if (kept.isEmpty()) "" else "?" + kept.joinToString("&")) + address.substring(queryEnd)
	}
}
