package com.backlife.feed.blocker

import android.Manifest
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.backlife.feed.prefs.Prefs

/**
 * Brings the blocker back when the phone has killed or switched it off.
 *
 * An app normally cannot enable its own accessibility service. It can when it has been given
 * WRITE_SECURE_SETTINGS from a computer:
 *
 *     adb shell pm grant com.backlife.feed android.permission.WRITE_SECURE_SETTINGS
 *
 * Without that grant this does nothing.
 */
object Heal {
    private const val WANTED = "blocker_wanted"
    private const val LAST = "heal_last"
    private const val COUNT = "heal_count"

    fun canRepair(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** The user has turned the blocker on at least once; only then do we ever turn it back on. */
    fun markWanted() {
        try { Prefs.sp.edit().putBoolean(WANTED, true).apply() } catch (_: Exception) {}
    }

    fun lastRepair(): Long = try { Prefs.sp.getLong(LAST, 0L) } catch (_: Exception) { 0L }
    fun repairCount(): Int = try { Prefs.sp.getInt(COUNT, 0) } catch (_: Exception) { 0 }

    /**
     * Call a few seconds after the process started (the system needs a moment to bind a
     * healthy service). Returns what was done, for the log.
     */
    @Volatile
    private var lastEnsureAt = 0L

    fun ensure(ctx: Context): String {
        AdultLock.apply(ctx)
        AdultLock.healthCheck(ctx)
        if (BlockerService.instance != null) return "running"
        // Two callers (app start and the periodic job) can arrive in the same second. A second
        // repair on top of the first would undo its off-then-on, so only one may run.
        val nowUp = android.os.SystemClock.elapsedRealtime()
        if (nowUp - lastEnsureAt < 15_000) return "repair already under way"
        lastEnsureAt = nowUp
        val wanted = try { Prefs.sp.getBoolean(WANTED, false) } catch (_: Exception) { false }
        if (!wanted) return "never turned on"
        if (!canRepair(ctx)) return "not running, no repair permission"

        return try {
            val cr = ctx.contentResolver
            val me = ComponentName(ctx, BlockerService::class.java)
            val key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            val parts = (Settings.Secure.getString(cr, key) ?: "").split(':').filter { it.isNotBlank() }
            val others = parts.filter { ComponentName.unflattenFromString(it) != me }
            val withMe = (others + me.flattenToString()).joinToString(":")
            val wasListed = others.size != parts.size

            if (wasListed) {
                // Listed as on, but dead: switch it off and on again so the system rebinds it.
                Settings.Secure.putString(cr, key, others.joinToString(":"))
                Handler(Looper.getMainLooper()).postDelayed({
                    try {
                        Settings.Secure.putString(cr, key, withMe)
                        Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                    } catch (_: Exception) {
                    }
                }, 800)
            } else {
                Settings.Secure.putString(cr, key, withMe)
                Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            }
            Prefs.sp.edit().putLong(LAST, System.currentTimeMillis()).putInt(COUNT, repairCount() + 1).apply()
            if (wasListed) "restarted" else "switched back on"
        } catch (e: Exception) {
            "repair failed: $e"
        }
    }

    // ------------------------------------------------------------------ periodic check

    private const val JOB_ID = 4101

    fun schedule(ctx: Context) {
        try {
            val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            if (js.getPendingJob(JOB_ID) != null) return
            js.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(ctx, WatchdogJob::class.java))
                    .setPeriodic(15 * 60 * 1000L) // the shortest interval Android allows
                    .setPersisted(true) // survives a reboot
                    .build(),
            )
        } catch (_: Exception) {
        }
    }
}

/** Runs every 15 minutes, even when the app is closed, and repairs the blocker if needed. */
class WatchdogJob : JobService() {
    private val handler = Handler(Looper.getMainLooper())

    override fun onStartJob(params: JobParameters): Boolean {
        handler.postDelayed({
            try {
                val result = Heal.ensure(applicationContext)
                if (result != "running") Diag.log("watchdog: $result")
            } catch (e: Throwable) {
                Diag.log("watchdog failed: $e")
            }
            // A repair switches the service off, then on again 0.8 s later. Keep the job, and
            // with it this process, alive until that has happened.
            handler.postDelayed({ try { jobFinished(params, false) } catch (_: Throwable) {} }, 2500)
        }, 4000)
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        handler.removeCallbacksAndMessages(null)
        return false
    }
}
