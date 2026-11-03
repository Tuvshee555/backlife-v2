package com.backlife.feed.lock

import com.backlife.feed.prefs.Prefs
import java.time.LocalTime

/** Decides whether settings may be changed right now. */
object Lock {
    enum class Reason { HARDCORE, SCHEDULE }

    const val HARDCORE_COOLDOWN_MS = 24L * 60 * 60 * 1000

    fun reason(): Reason? {
        if (Prefs.hardcore) return Reason.HARDCORE
        if (Prefs.scheduleOn && inSchedule()) return Reason.SCHEDULE
        return null
    }

    fun locked(): Boolean = reason() != null

    fun inSchedule(now: LocalTime = LocalTime.now()): Boolean {
        val cur = now.hour * 60 + now.minute
        val s = Prefs.scheduleStart
        val e = Prefs.scheduleEnd
        return if (s <= e) cur in s until e else (cur >= s || cur < e) // overnight block
    }

    fun describe(): String = when (reason()) {
        Reason.HARDCORE -> "Hardcore mode is on. Settings are locked."
        Reason.SCHEDULE -> "Strict schedule is active (${hhmm(Prefs.scheduleStart)}–${hhmm(Prefs.scheduleEnd)}). Settings are locked until it ends."
        null -> ""
    }

    fun hhmm(minutes: Int): String = "%02d:%02d".format(minutes / 60, minutes % 60)
}
