package com.backlife.feed.blocker

import java.time.LocalTime

/**
 * At night the watched apps are closed altogether: Instagram, YouTube and Facebook, in their
 * own apps, in this app's tabs, and (while the adult lock is on) on their websites.
 *
 * The hours are fixed here on purpose. There is no switch for them on the phone.
 */
object NightBlock {
    private const val START_MIN = 22 * 60 // 22:00
    private const val END_MIN = 6 * 60 // 06:00
    const val ENDS = "06:00"

    fun isNight(now: LocalTime = LocalTime.now()): Boolean {
        val m = now.hour * 60 + now.minute
        return m >= START_MIN || m < END_MIN
    }

    /** The websites of the watched apps, for the browser guard. */
    private val SITES = listOf("youtube.com", "youtu.be", "instagram.com", "facebook.com", "fb.com", "fb.watch")

    fun isWatchedSite(address: String): Boolean {
        val a = address.lowercase()
        return SITES.any { it in a }
    }
}
