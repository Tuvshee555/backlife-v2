package com.backlife.feed.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateUtils
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.backlife.feed.blocker.BlockerService
import com.backlife.feed.blocker.Diag
import com.backlife.feed.blocker.Heal
import com.backlife.feed.databinding.ActivityBlockerBinding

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
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    companion object {
        private const val CAPTURE_DELAY_MS = 8_000L
    }
}
