package com.backlife.feed.usage

import com.backlife.feed.Network
import com.backlife.feed.prefs.Prefs
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Per-day, per-network screen time, stored in SharedPreferences as seconds. */
object Usage {
    private val fmt: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE // yyyyMMdd

    fun key(n: Network, day: LocalDate = LocalDate.now()) = "u:${n.id}:${day.format(fmt)}"
    private fun exceededKey(day: LocalDate) = "ex:${day.format(fmt)}"

    fun seconds(n: Network, day: LocalDate = LocalDate.now()): Int = Prefs.sp.getInt(key(n, day), 0)

    fun add(n: Network, secs: Int) {
        val k = key(n)
        Prefs.sp.edit().putInt(k, Prefs.sp.getInt(k, 0) + secs).apply()
    }

    fun totalSeconds(day: LocalDate): Int = Network.entries.sumOf { seconds(it, day) }

    fun markExceeded(day: LocalDate = LocalDate.now()) {
        Prefs.sp.edit().putBoolean(exceededKey(day), true).apply()
    }

    fun exceeded(day: LocalDate): Boolean = Prefs.sp.getBoolean(exceededKey(day), false)

    fun usedAny(day: LocalDate): Boolean = totalSeconds(day) > 0

    /** Is the network over its daily limit right now? */
    fun overLimit(n: Network): Boolean {
        val limit = Prefs.limitMinutes(n)
        if (limit <= 0) return false
        return seconds(n) >= limit * 60
    }

    /** Sum over the last [days] days including today. */
    fun sumDays(days: Int, n: Network? = null): Int {
        var total = 0
        val today = LocalDate.now()
        for (i in 0 until days) {
            val d = today.minusDays(i.toLong())
            total += if (n == null) totalSeconds(d) else seconds(n, d)
        }
        return total
    }

    /**
     * Consecutive days (ending today or yesterday) on which the app was used and no daily
     * limit was blown through.
     */
    fun streak(): Int {
        var day = LocalDate.now()
        if (!usedAny(day) || exceeded(day)) {
            if (exceeded(day)) return 0
            day = day.minusDays(1)
        }
        var n = 0
        while (n < 3650 && usedAny(day) && !exceeded(day)) {
            n++
            day = day.minusDays(1)
        }
        return n
    }

    fun format(secs: Int): String {
        val h = secs / 3600
        val m = (secs % 3600) / 60
        return when {
            h > 0 -> "${h}h ${m}m"
            m > 0 -> "${m}m"
            else -> "${secs}s"
        }
    }
}
