package com.backlife.feed.blocker

import java.time.LocalTime

/**
 * At night the watched apps are closed altogether: Instagram, YouTube and Facebook, in their
 * own apps and in this app's tabs. (Their websites are closed in browsers at any hour.)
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
}
