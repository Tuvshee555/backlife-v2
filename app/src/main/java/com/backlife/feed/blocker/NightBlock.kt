package com.backlife.feed.blocker

import java.time.DayOfWeek
import java.time.LocalDateTime

/**
 * At night the watched apps are closed altogether: Instagram, YouTube and Facebook, in their
 * own apps and in this app's tabs, and browsers too. (Their websites are closed in browsers
 * at any hour.)
 *
 * From 22:00 to 06:00, except on Friday, Saturday and Sunday nights (the owner's choice),
 * when it starts at 01:00 instead. A night belongs to the evening it starts on: 00:30 on a
 * Saturday is still Friday night, and open.
 *
 * The hours are fixed here on purpose. There is no switch for them on the phone. The same
 * rule is in the computer's browser extension (tools/pc/ext/common.js); keep the two alike.
 */
object NightBlock {
    private const val START_MIN = 22 * 60 // 22:00
    private const val LATE_START_MIN = 1 * 60 // 01:00, on the nights below
    private const val END_MIN = 6 * 60 // 06:00
    const val ENDS = "06:00"
    private val LATE_NIGHTS = setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

    fun isNight(now: LocalDateTime = LocalDateTime.now()): Boolean {
        val m = now.hour * 60 + now.minute
        if (m in END_MIN until START_MIN) return false // daytime
        val evening = if (m >= START_MIN) now.dayOfWeek else now.dayOfWeek.minus(1)
        return if (evening in LATE_NIGHTS) m in LATE_START_MIN until END_MIN else true
    }

    /** When the block starts tonight, for messages: "22:00" or "01:00". */
    fun startsTonight(now: LocalDateTime = LocalDateTime.now()): String {
        val m = now.hour * 60 + now.minute
        val evening = if (m < END_MIN) now.dayOfWeek.minus(1) else now.dayOfWeek
        return if (evening in LATE_NIGHTS) "01:00" else "22:00"
    }
}
