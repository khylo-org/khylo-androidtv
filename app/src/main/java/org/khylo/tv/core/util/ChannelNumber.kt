package org.khylo.tv.core.util

private val SHOWN_CHANNEL_NUMBER = Regex("""^\d{1,4}(\.\d{1,2})?$""")

/**
 * The channel number to show, or null when there is nothing worth showing. A real channel number is one to
 * four digits, with an optional one or two digit part after a dot ("4", "204", "4.1"). Some IPTV providers have
 * no channel numbers, so what arrives is their stream id (like 339245), which means nothing to a viewer.
 *
 * Display only: sorting, search and channel up/down keep using the stored number. Every place that shows a
 * channel's number goes through this one rule, and shows the name alone, with no gap, when it returns null.
 */
fun displayChannelNumber(number: String?): String? = number?.trim()?.takeIf { SHOWN_CHANNEL_NUMBER.matches(it) }
