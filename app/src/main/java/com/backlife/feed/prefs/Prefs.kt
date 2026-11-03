package com.backlife.feed.prefs

import android.content.Context
import android.content.SharedPreferences
import com.backlife.feed.Network
import com.backlife.feed.filters.Filter
import java.security.MessageDigest
import java.security.SecureRandom

/** All persisted settings, usage data and lock state. */
object Prefs {
    lateinit var sp: SharedPreferences
        private set

    fun init(context: Context) {
        sp = context.applicationContext.getSharedPreferences("backlife", Context.MODE_PRIVATE)
    }

    // ---------------------------------------------------------------- filters
    fun filterKey(f: Filter) = "f:${f.id}"
    fun isFilterOn(f: Filter): Boolean = f.alwaysOn || sp.getBoolean(filterKey(f), f.defaultOn)
    fun setFilter(f: Filter, on: Boolean) { sp.edit().putBoolean(filterKey(f), on || f.alwaysOn).apply() }

    // ---------------------------------------------------------------- daily limits (minutes, 0 = none)
    fun limitKey(n: Network) = "limit:${n.id}"
    fun limitMinutes(n: Network): Int = sp.getInt(limitKey(n), 0)
    fun setLimitMinutes(n: Network, m: Int) { sp.edit().putInt(limitKey(n), m).apply() }

    // ---------------------------------------------------------------- passcode
    fun hasPin(): Boolean = sp.contains("pin_hash")
    fun setPin(pin: String?) {
        val e = sp.edit()
        if (pin.isNullOrEmpty()) {
            e.remove("pin_hash").remove("pin_salt")
        } else {
            val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
            e.putString("pin_salt", salt).putString("pin_hash", hash(pin, salt))
        }
        e.apply()
    }
    fun checkPin(pin: String): Boolean {
        val salt = sp.getString("pin_salt", null) ?: return false
        return sp.getString("pin_hash", null) == hash(pin, salt)
    }
    private fun hash(pin: String, salt: String): String =
        MessageDigest.getInstance("SHA-256").digest("$salt:$pin".toByteArray()).joinToString("") { "%02x".format(it) }

    // ---------------------------------------------------------------- strict schedule (minutes of day)
    var scheduleOn: Boolean
        get() = sp.getBoolean("schedule_on", false)
        set(v) = sp.edit().putBoolean("schedule_on", v).apply()
    var scheduleStart: Int
        get() = sp.getInt("schedule_start", 9 * 60)
        set(v) = sp.edit().putInt("schedule_start", v).apply()
    var scheduleEnd: Int
        get() = sp.getInt("schedule_end", 23 * 60)
        set(v) = sp.edit().putInt("schedule_end", v).apply()

    // ---------------------------------------------------------------- hardcore mode
    var hardcore: Boolean
        get() = sp.getBoolean("hardcore", false)
        set(v) = sp.edit().putBoolean("hardcore", v).apply()
    /** Epoch millis after which hardcore may be switched off (0 = no request pending). */
    var hardcoreOffAt: Long
        get() = sp.getLong("hardcore_off_at", 0L)
        set(v) = sp.edit().putLong("hardcore_off_at", v).apply()

    // ---------------------------------------------------------------- appearance
    /** "system" | "light" | "dark" */
    var theme: String
        get() = sp.getString("theme", "system") ?: "system"
        set(v) = sp.edit().putString("theme", v).apply()

    // ---------------------------------------------------------------- misc
    var lastTab: String
        get() = sp.getString("last_tab", Network.INSTAGRAM.id) ?: Network.INSTAGRAM.id
        set(v) = sp.edit().putString("last_tab", v).apply()
}
