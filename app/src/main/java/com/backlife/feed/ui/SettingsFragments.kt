package com.backlife.feed.ui

import android.content.Intent
import android.os.Bundle
import android.text.format.DateUtils
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import com.backlife.feed.App
import com.backlife.feed.Network
import com.backlife.feed.filters.Filters
import com.backlife.feed.lock.Lock
import com.backlife.feed.prefs.Prefs
import com.backlife.feed.usage.Usage
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat

/** Shared plumbing: every settings screen writes straight into the app's SharedPreferences. */
abstract class BaseSettingsFragment : PreferenceFragmentCompat() {

    protected lateinit var screen: PreferenceScreen

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceManager.sharedPreferencesName = "backlife"
        screen = preferenceManager.createPreferenceScreen(requireContext())
        preferenceScreen = screen
        build()
    }

    abstract fun build()

    protected fun category(title: String, summary: String? = null): PreferenceCategory =
        PreferenceCategory(requireContext()).apply {
            this.title = title
            isIconSpaceReserved = false
            screen.addPreference(this)
            if (summary != null) this.summary = summary
        }

    protected fun PreferenceCategory.pref(title: String, summary: String? = null, onClick: (() -> Unit)? = null): Preference =
        Preference(requireContext()).apply {
            this.title = title
            this.summary = summary
            isIconSpaceReserved = false
            if (onClick != null) setOnPreferenceClickListener { onClick(); true }
            addPreference(this)
        }

    protected fun lockNotice(cat: PreferenceCategory) {
        if (Lock.locked()) {
            cat.pref("🔒 " + Lock.describe())
        }
    }

    protected fun host(): SettingsActivity = requireActivity() as SettingsActivity

    override fun onResume() {
        super.onResume()
        // Lock state can change over time (schedule window, hardcore cool-down): rebuild.
        screen.removeAll()
        build()
    }
}

// --------------------------------------------------------------------------- root

class RootSettingsFragment : BaseSettingsFragment() {
    override fun build() {
        val filters = category("Filters")
        lockNotice(filters)
        for (n in listOf(Network.INSTAGRAM, Network.YOUTUBE, Network.FACEBOOK)) {
            val total = Filters.forNetwork(n).size
            val on = Filters.forNetwork(n).count { Prefs.isFilterOn(it) }
            filters.pref("${n.label} filters", "$on of $total on") { host().push(FiltersFragment.newInstance(n), "${n.label} filters") }
        }

        val control = category("Control")
        control.pref("Daily time limits", limitsSummary()) { host().push(LimitsFragment(), "Daily time limits") }
        control.pref("Lock", lockSummary()) { host().push(LockFragment(), "Lock") }
        control.pref("Usage & streak", "Streak: ${Usage.streak()} days · Today: ${Usage.format(Usage.sumDays(1))}") {
            startActivity(Intent(requireContext(), StatsActivity::class.java))
        }

        val look = category("Appearance")
        ListPreference(requireContext()).apply {
            key = "theme"
            title = "Theme"
            isIconSpaceReserved = false
            entries = arrayOf("Follow system", "Light", "Dark")
            entryValues = arrayOf("system", "light", "dark")
            setDefaultValue("system")
            summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
            setOnPreferenceChangeListener { _, v -> App.applyTheme(v as String); true }
            look.addPreference(this)
        }

        val about = category("About")
        about.pref("How it works", "Each tab opens the mobile website of the network inside the app and applies the filters you choose. Nothing is sent anywhere except to the networks themselves.")
        about.pref("Tip", "Tap the current tab again to go back to its start page; tap again to reload.")
    }

    private fun limitsSummary(): String {
        val set = Network.entries.filter { Prefs.limitMinutes(it) > 0 }
        return if (set.isEmpty()) "No limits" else set.joinToString(" · ") { "${it.label} ${Prefs.limitMinutes(it)}m" }
    }

    private fun lockSummary(): String {
        val parts = mutableListOf<String>()
        if (Prefs.hasPin()) parts += "Passcode on"
        if (Prefs.scheduleOn) parts += "Schedule ${Lock.hhmm(Prefs.scheduleStart)}–${Lock.hhmm(Prefs.scheduleEnd)}"
        if (Prefs.hardcore) parts += "Hardcore"
        return if (parts.isEmpty()) "Passcode, strict schedule, hardcore mode" else parts.joinToString(" · ")
    }
}

// --------------------------------------------------------------------------- filters per network

class FiltersFragment : BaseSettingsFragment() {
    override fun build() {
        val n = Network.byId(requireArguments().getString("n")) ?: Network.INSTAGRAM
        val locked = Lock.locked()
        val cat = category(n.label, if (locked) Lock.describe() else "Changes apply instantly, no reload needed.")
        for (f in Filters.forNetwork(n)) {
            SwitchPreferenceCompat(requireContext()).apply {
                key = Prefs.filterKey(f)
                title = f.title + if (f.alwaysOn) " (always on)" else ""
                summary = f.summary
                isIconSpaceReserved = false
                setDefaultValue(f.defaultOn)
                if (f.alwaysOn) { isChecked = true; isEnabled = false }
                if (locked) isEnabled = false
                cat.addPreference(this)
            }
        }
    }

    companion object {
        fun newInstance(n: Network) = FiltersFragment().apply { arguments = Bundle().apply { putString("n", n.id) } }
    }
}

// --------------------------------------------------------------------------- daily limits

class LimitsFragment : BaseSettingsFragment() {
    override fun build() {
        val locked = Lock.locked()
        val cat = category("Daily time limits", if (locked) Lock.describe() else "When a tab hits its limit it is blocked until midnight.")
        val values = arrayOf("0", "5", "10", "15", "20", "30", "45", "60", "90", "120", "180")
        val labels = values.map { if (it == "0") "No limit" else "$it minutes" }.toTypedArray()
        for (n in Network.entries) {
            ListPreference(requireContext()).apply {
                key = "limit_ui_${n.id}" // dialogs look preferences up by key
                title = n.label
                isIconSpaceReserved = false
                entries = labels
                entryValues = values
                value = Prefs.limitMinutes(n).toString()
                summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
                isPersistent = false
                isEnabled = !locked
                setOnPreferenceChangeListener { _, v ->
                    val minutes = (v as String).toInt()
                    // While locked by schedule/hardcore you may only tighten limits.
                    val current = Prefs.limitMinutes(n)
                    if (Lock.locked() && (minutes == 0 || (current in 1 until minutes))) {
                        Toast.makeText(requireContext(), "Locked: you can only lower limits right now.", Toast.LENGTH_SHORT).show()
                        false
                    } else {
                        Prefs.setLimitMinutes(n, minutes); true
                    }
                }
                cat.addPreference(this)
            }
        }
    }
}

// --------------------------------------------------------------------------- lock

class LockFragment : BaseSettingsFragment() {
    override fun build() {
        val ctx = requireContext()
        val locked = Lock.locked()

        // ---- passcode
        val pin = category("Passcode", "Required to open settings.")
        if (Prefs.hasPin()) {
            pin.pref("Change passcode") {
                PinDialog.verify(ctx) { ok -> if (ok) PinDialog.create(ctx) { p -> if (p != null) { Prefs.setPin(p); rebuild() } } }
            }
            pin.pref("Remove passcode", if (locked) "Locked" else null) {
                if (Lock.locked()) { Toast.makeText(ctx, Lock.describe(), Toast.LENGTH_SHORT).show(); return@pref }
                PinDialog.verify(ctx) { ok -> if (ok) { Prefs.setPin(null); rebuild() } }
            }
        } else {
            pin.pref("Set passcode") {
                PinDialog.create(ctx) { p -> if (p != null) { Prefs.setPin(p); rebuild() } }
            }
        }

        // ---- strict schedule
        val sched = category(
            "Strict schedule",
            "Choose a time block during which filters and limits can't be loosened, e.g. 09:00–23:00. Overnight blocks (22:00–06:00) work too.",
        )
        SwitchPreferenceCompat(ctx).apply {
            title = "Strict schedule"
            isIconSpaceReserved = false
            isPersistent = false
            isChecked = Prefs.scheduleOn
            isEnabled = !locked
            setOnPreferenceChangeListener { _, v -> Prefs.scheduleOn = v as Boolean; rebuild(); true }
            sched.addPreference(this)
        }
        sched.pref("Starts at", Lock.hhmm(Prefs.scheduleStart)) {
            if (Lock.locked()) { Toast.makeText(ctx, Lock.describe(), Toast.LENGTH_SHORT).show(); return@pref }
            pickTime(Prefs.scheduleStart) { Prefs.scheduleStart = it; rebuild() }
        }
        sched.pref("Ends at", Lock.hhmm(Prefs.scheduleEnd)) {
            if (Lock.locked()) { Toast.makeText(ctx, Lock.describe(), Toast.LENGTH_SHORT).show(); return@pref }
            pickTime(Prefs.scheduleEnd) { Prefs.scheduleEnd = it; rebuild() }
        }

        // ---- hardcore
        val hc = category("Hardcore mode", "Every setting is frozen. Turning it off takes 24 hours: you ask, then wait.")
        val offAt = Prefs.hardcoreOffAt
        val now = System.currentTimeMillis()
        SwitchPreferenceCompat(ctx).apply {
            title = "Hardcore mode"
            isIconSpaceReserved = false
            isPersistent = false
            isChecked = Prefs.hardcore
            summary = when {
                !Prefs.hardcore -> "Off"
                offAt > now -> "On · can be turned off ${DateUtils.getRelativeTimeSpanString(offAt, now, DateUtils.MINUTE_IN_MILLIS)}"
                offAt in 1..now -> "On · cool-down finished, you may turn it off now"
                else -> "On"
            }
            setOnPreferenceChangeListener { _, v ->
                val wantOn = v as Boolean
                if (wantOn) {
                    AlertDialog.Builder(ctx)
                        .setTitle("Turn on hardcore mode?")
                        .setMessage("All filters, limits and lock settings freeze as they are now. To turn it off later you must request it and wait 24 hours.")
                        .setPositiveButton("Turn on") { _, _ -> Prefs.hardcore = true; Prefs.hardcoreOffAt = 0; rebuild() }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                    false
                } else {
                    val t = System.currentTimeMillis()
                    val at = Prefs.hardcoreOffAt
                    when {
                        at == 0L -> {
                            Prefs.hardcoreOffAt = t + Lock.HARDCORE_COOLDOWN_MS
                            Toast.makeText(ctx, "Request noted. Come back in 24 hours to turn hardcore off.", Toast.LENGTH_LONG).show()
                            rebuild(); false
                        }
                        t >= at -> { Prefs.hardcore = false; Prefs.hardcoreOffAt = 0; rebuild(); true }
                        else -> {
                            Toast.makeText(ctx, "Still cooling down.", Toast.LENGTH_SHORT).show(); false
                        }
                    }
                }
            }
            hc.addPreference(this)
        }
        if (Prefs.hardcore && offAt > now) {
            hc.pref("Cancel the turn-off request") { Prefs.hardcoreOffAt = 0; rebuild() }
        }
    }

    private fun pickTime(minutes: Int, onPicked: (Int) -> Unit) {
        val picker = MaterialTimePicker.Builder()
            .setTimeFormat(TimeFormat.CLOCK_24H)
            .setHour(minutes / 60)
            .setMinute(minutes % 60)
            .build()
        picker.addOnPositiveButtonClickListener { onPicked(picker.hour * 60 + picker.minute) }
        picker.show(parentFragmentManager, "time")
    }

    private fun rebuild() { screen.removeAll(); build() }
}
