package com.backlife.feed.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.format.DateUtils
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.backlife.feed.blocker.AdultLock
import com.backlife.feed.blocker.BlockerService
import com.backlife.feed.blocker.Diag
import com.backlife.feed.blocker.Heal
import com.backlife.feed.databinding.ActivityBlockerBinding
import com.backlife.feed.prefs.Prefs

/** Status and setup for the real-app blocker, plus a report to share for tuning it. */
class BlockerActivity : AppCompatActivity() {

    private lateinit var b: ActivityBlockerBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityBlockerBinding.inflate(layoutInflater)
        setContentView(b.root)
        Edge.pad(b.blockerRoot)
        setSupportActionBar(b.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        b.btnEnable.setOnClickListener {
            try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) {}
        }
        b.btnAppInfo.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
            }
        }
        b.btnCapture.setOnClickListener {
            val svc = BlockerService.instance
            if (svc == null) {
                toast("Turn the blocker on first.")
            } else {
                svc.captureIn(CAPTURE_DELAY_MS)
                b.captureStatus.text = "Switch to Instagram or YouTube now and open the screen you want me to see. Capturing in ${CAPTURE_DELAY_MS / 1000} seconds…"
            }
        }
        b.btnShare.setOnClickListener {
            try {
                val file = Diag.writeFile(this)
                val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                val send = Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .putExtra(Intent.EXTRA_SUBJECT, "BackLife blocker report")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send.clipData = ClipData.newRawUri("report", uri)
                startActivity(Intent.createChooser(send, "Share report"))
            } catch (e: Exception) {
                toast("Could not share: ${e.message}")
            }
        }
        b.btnCopy.setOnClickListener {
            try {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("BackLife blocker report", Diag.report(this)))
                toast("Report copied")
            } catch (e: Exception) {
                toast("Too large to copy. Use Share instead.")
            }
        }
        b.btnBattery.setOnClickListener {
            // The system's own "let this app run in the background?" question.
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) {}
            }
        }
        b.btnAutostart.setOnClickListener {
            // Xiaomi's list of apps allowed to start by themselves.
            try {
                startActivity(
                    Intent().setComponent(
                        ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                    ),
                )
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                }
                toast("Couldn't open Autostart directly. Look for Autostart on this page.")
            }
        }
        b.btnDeveloper.setOnClickListener {
            try { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) } catch (_: Exception) {
                toast("Developer options aren't enabled on this phone.")
            }
        }
        b.btnAdult.setOnClickListener { onAdultButton() }
        b.btnAdultCancel.setOnClickListener {
            AdultLock.cancelUnlock()
            render()
        }
        b.btnClear.setOnClickListener {
            Diag.clear()
            render()
        }
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    private fun render() {
        val enabled = BlockerService.isEnabled(this)
        val running = BlockerService.instance != null
        when {
            running -> {
                b.statusTitle.text = "Blocker is on"
                b.statusBody.text = "The real Instagram and YouTube apps are being watched."
            }
            enabled -> {
                b.statusTitle.text = "Blocker is on, but not running"
                b.statusBody.text = "Android has stopped it. Turn it off and on again in accessibility settings, then allow autostart and remove battery restrictions in app info."
            }
            else -> {
                b.statusTitle.text = "Blocker is off"
                b.statusBody.text = "Turn it on to block feeds inside the real Instagram and YouTube apps."
            }
        }
        b.autoRepair.text = if (Heal.canRepair(this)) {
            val last = Heal.lastRepair()
            "Auto-repair: on. If the phone stops the blocker it is switched back on within 15 minutes." +
                if (last > 0) " Repaired ${Heal.repairCount()} times, last ${DateUtils.getRelativeTimeSpanString(last)}." else ""
        } else {
            "Auto-repair: off. To let the app switch the blocker back on by itself, run this once from the PC:\n" +
                "platform-tools\\adb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS"
        }
        val setup = if (running) View.GONE else View.VISIBLE
        b.btnEnable.visibility = setup
        b.steps.visibility = setup
        b.counts.text = "Blocked today: Instagram ${BlockerService.blockedToday(BlockerService.IG)} · YouTube ${BlockerService.blockedToday(BlockerService.YT)} · Facebook ${BlockerService.blockedToday(BlockerService.FB)}"
        b.captureStatus.text = "Captures in the report: ${Diag.dumpCount()}"
        renderKeep()
        renderAdult()
    }

    // ------------------------------------------------------------------ keep it running

    private fun renderKeep() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val battery = try { pm.isIgnoringBatteryOptimizations(packageName) } catch (_: Exception) { false }
        val repair = Heal.canRepair(this)
        val starts = Prefs.sp.getInt("svc_starts", 0)
        val last = Prefs.sp.getLong("svc_last_start", 0L)
        val sb = StringBuilder()
        sb.append("Phones, Xiaomi especially, stop apps in the background. When that happens Android shows the blocker as \"malfunctioning\". These three settings stop it:\n\n")
        sb.append(if (battery) "✓ " else "✗ ").append("1. Allowed to run in the background").append(if (battery) "" else " — tap the button and choose Allow").append("\n")
        sb.append("•  2. Autostart: turn BackLife Feed on in the list (the app can't read this one, so no tick)\n")
        sb.append(if (repair) "✓ " else "✗ ").append("3. Self-repair permission").append(
            if (repair) "" else " — in Developer options turn on \"USB debugging (Security settings)\" (a second switch, right under USB debugging), then run the command shown above from the PC",
        ).append("\n\n")
        sb.append("Also: open recent apps, long-press BackLife Feed and tap the lock, so clearing recents doesn't close it.\n\n")
        sb.append("The blocker has started ").append(starts).append(if (starts == 1) " time" else " times")
        if (last > 0) sb.append(", last ").append(DateUtils.getRelativeTimeSpanString(last))
        sb.append(". A number that keeps climbing means the phone keeps stopping it.")
        b.keepStatus.text = sb
        b.btnBattery.isEnabled = !battery
    }

    // ------------------------------------------------------------------ adult content lock

    private fun renderAdult() {
        val on = AdultLock.isOn()
        val at = AdultLock.unlockAt()
        val now = System.currentTimeMillis()
        b.btnAdultCancel.visibility = if (on && at > 0) View.VISIBLE else View.GONE
        when {
            !on && !AdultLock.canEnforce(this) -> {
                b.adultStatus.text = "Off. It needs the same one-time permission as auto-repair. Run this from the PC, then come back:\n" +
                    "platform-tools\\adb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS"
                b.btnAdult.text = "Turn on adult content lock"
                b.btnAdult.isEnabled = false
            }
            !on -> {
                b.adultStatus.text = "Off. When on: adult sites are blocked in every browser and app, safe search is forced, " +
                    "explicit searches are closed, and it can't be switched off on this phone without a 7-day wait."
                b.btnAdult.text = "Turn on adult content lock"
                b.btnAdult.isEnabled = true
            }
            at == 0L -> {
                b.adultStatus.text = "On. Filter: ${AdultLock.provider()}. To switch it off you have to ask and then wait 7 days."
                b.btnAdult.text = "Ask to unlock (7-day wait)"
                b.btnAdult.isEnabled = true
            }
            now < at -> {
                b.adultStatus.text = "On. Unlock requested: possible ${DateUtils.getRelativeTimeSpanString(at, now, DateUtils.HOUR_IN_MILLIS)}. " +
                    "The lock stays fully on until then."
                b.btnAdult.text = "Waiting…"
                b.btnAdult.isEnabled = false
            }
            else -> {
                b.adultStatus.text = "On. The wait is over. You can unlock now, or cancel the request and keep it."
                b.btnAdult.text = "Unlock now"
                b.btnAdult.isEnabled = true
            }
        }
        if (on && !AdultLock.canEnforce(this)) {
            // The lock is on but the permission is gone: say so, and keep the way out visible.
            b.adultStatus.append(
                "\n\nThe permission that lets the app set the filter is missing, so it can't re-apply it by itself right now. " +
                    "Run the permission command from the PC again.",
            )
        }
        if (on) {
            b.adultCheck.text = "Checking the filter…"
            Thread {
                val works = AdultLock.filterWorks()
                runOnUiThread {
                    if (!isFinishing) b.adultCheck.text = when (works) {
                        true -> "Filter check: adult sites are blocked ✓"
                        false -> "Filter check: NOT blocking right now ✗ (a VPN or another DNS may be in the way)"
                        null -> "Filter check: no internet, couldn't test"
                    }
                }
            }.start()
        } else {
            b.adultCheck.text = ""
        }
    }

    private fun onAdultButton() {
        val on = AdultLock.isOn()
        val at = AdultLock.unlockAt()
        when {
            !on -> AlertDialog.Builder(this)
                .setTitle("Turn on the adult content lock?")
                .setMessage(
                    "Adult sites will be blocked across the phone and safe search forced.\n\n" +
                        "Once on, this phone can't switch it off, change the DNS setting, or uninstall this app without " +
                        "asking here and waiting 7 days. Your computer can still remove the app.",
                )
                .setPositiveButton("Turn on") { _, _ ->
                    if (!AdultLock.enable(this)) toast("Couldn't turn it on: the permission is missing.")
                    render()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            at == 0L -> AlertDialog.Builder(this)
                .setTitle("Ask to unlock?")
                .setMessage("The lock stays on for 7 more days. After that you can switch it off here. You can cancel the request any time.")
                .setPositiveButton("Start the 7-day wait") { _, _ ->
                    b.btnAdult.isEnabled = false
                    Thread {
                        val problem = AdultLock.requestUnlock()
                        runOnUiThread {
                            if (problem != null) toast(problem)
                            if (!isFinishing) render()
                        }
                    }.start()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            else -> {
                b.btnAdult.isEnabled = false
                Thread {
                    val msg = AdultLock.tryUnlock(applicationContext)
                    runOnUiThread {
                        toast(msg)
                        if (!isFinishing) render()
                    }
                }.start()
            }
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    companion object {
        private const val CAPTURE_DELAY_MS = 8_000L
    }
}
