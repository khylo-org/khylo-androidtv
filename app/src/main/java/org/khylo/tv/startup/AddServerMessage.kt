package org.khylo.tv.startup

import org.khylo.sdk.api.client.exception.InvalidContentException
import org.khylo.sdk.api.client.exception.InvalidStatusException
import org.khylo.sdk.discovery.RecommendedServerIssue
import org.khylo.tv.core.auth.model.UnableToConnectState
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.UnknownHostException

/**
 * What to tell someone when a server couldn't be added: the reason the address gave (it answered but isn't a Khylo server, it
 * is too old, its secure connection failed), not one sentence for every kind of failure. Below it, one line for each address
 * the TV tried and what happened there (no answer in time, name not found, an error or redirect from a proxy), so the next
 * attempt says what went wrong.
 */
internal fun addServerFailureMessage(state: UnableToConnectState, typed: String): String {
	val issues = state.addressCandidates.values.flatten()
	val address = typed.trim()
	val secure = address.startsWith("https://", ignoreCase = true)
	val headline = when {
		issues.any { it is RecommendedServerIssue.InvalidProductName } ->
			"Something answered at that address, but it isn't a Khylo server. Check the address and the port (Khylo uses 8096)."
		issues.any { it is RecommendedServerIssue.UnsupportedServerVersion } ->
			"That Khylo server is too old for Khylo TV. Update the server, then try again."
		secure && issues.any { it is RecommendedServerIssue.SecureConnectionFailed } ->
			"The secure connection to that address failed."
		else ->
			"Couldn't reach a Khylo server there. Check the address, e.g. 192.168.1.20:8096." +
				// Plain http is only for the home network, so a name that isn't https gets the reason too
				(if (address.any { it.isLetter() } && !secure) {
					" A server outside your home network needs https://, for example https://khylo.example.com."
				} else {
					""
				}) +
				// A name that works from outside often doesn't from inside the same home: many routers can't reach their own
				// public address (no "NAT loopback"). Nothing answered at all, so say so and point to the home address
				(if (address.any { it.isLetter() } && issues.isNotEmpty() && issues.all { it is RecommendedServerIssue.ServerUnreachable }) {
					" If this TV is at home with the server, use the server's home address instead: many routers can't reach " +
						"their own internet address from inside the home."
				} else {
					""
				})
	}
	// Addresses that failed the same way share a line, so it fits on the screen
	val tried = state.addressCandidates.entries
		.groupBy({ it.value.whatHappened() }, { it.key })
		.entries
		.joinToString("\n") { (what, addresses) -> "${addresses.joinToString(", ")}: $what" }
	return if (tried.isEmpty()) headline else "$headline\n\n$tried"
}

/** What happened at one address, in a few words. A failure to answer at all says more than the checks on an answer. */
internal fun Collection<RecommendedServerIssue>.whatHappened(): String {
	val failure = firstNotNullOfOrNull { issue ->
		when (issue) {
			is RecommendedServerIssue.ServerUnreachable -> when (issue.throwable.cause) {
				is UnknownHostException -> "the name wasn't found (DNS)"
				is ConnectException -> "the connection was refused or blocked"
				is InterruptedIOException -> "no answer within 3.5 seconds"
				else -> "no answer"
			}
			is RecommendedServerIssue.SecureConnectionFailed ->
				"the secure connection failed (${issue.sslException.cause?.message ?: issue.sslException.message})"
			is RecommendedServerIssue.MissingSystemInfo -> when (val cause = issue.throwable) {
				is InvalidStatusException -> if (cause.status in 300..399) {
					"it redirected elsewhere (HTTP ${cause.status})"
				} else {
					"it answered with an error (HTTP ${cause.status})"
				}
				is InvalidContentException -> "it answered, but not like a Khylo server"
				else -> cause?.cause?.message ?: cause?.message ?: "no usable answer"
			}
			else -> null
		}
	}
	if (failure != null) return failure

	val notes = mapNotNull { issue ->
		when (issue) {
			is RecommendedServerIssue.InvalidProductName -> "it answered as \"${issue.productName ?: "unknown"}\", not a Khylo server"
			is RecommendedServerIssue.UnsupportedServerVersion -> "the server is too old (${issue.version})"
			RecommendedServerIssue.MissingVersion -> "it answered without a version"
			is RecommendedServerIssue.SlowResponse -> "it answered slowly (${issue.responseTime} ms)"
			else -> null
		}
	}
	return notes.joinToString(", ").ifEmpty { "it answered" }
}
