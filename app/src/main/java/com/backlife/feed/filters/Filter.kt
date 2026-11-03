package com.backlife.feed.filters

import com.backlife.feed.Network

/** A URL rewrite: when the page path (pathname + search) matches [pattern], navigate to [to]. */
data class Kick(val pattern: String, val to: String)

/**
 * One toggle in the settings screen. Everything here is turned into CSS + JS that is
 * injected into the network's WebView.
 */
data class Filter(
    val id: String,
    val network: Network,
    val title: String,
    val summary: String,
    val defaultOn: Boolean = false,
    /** Cannot be switched off (the core "no Reels / no Shorts" promise). */
    val alwaysOn: Boolean = false,
    /** CSS selectors hidden with display:none. Each gets its own rule so one bad selector can't break the rest. */
    val hide: List<String> = emptyList(),
    /** Raw extra CSS. */
    val css: String = "",
    /** Selectors whose enclosing feed card (post / list item) gets hidden. */
    val cards: List<String> = emptyList(),
    /** Exact label texts (case-insensitive) whose enclosing feed card gets hidden. */
    val texts: List<String> = emptyList(),
    /** Texts that mark the end of the real feed; everything after the card is hidden too. */
    val endTexts: List<String> = emptyList(),
    val kicks: List<Kick> = emptyList(),
    /** JS function body, run on every tick with the engine object as `B`. */
    val js: String = "",
    /** Pause videos that start on their own (without a tap). */
    val noAutoplay: Boolean = false,
)
