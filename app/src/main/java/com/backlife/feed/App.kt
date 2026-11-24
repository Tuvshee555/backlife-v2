package com.backlife.feed

import android.app.Application
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatDelegate
import com.backlife.feed.blocker.Diag
import com.backlife.feed.blocker.Heal
import com.backlife.feed.prefs.Prefs

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        applyTheme(Prefs.theme)

        // Keep the real-app blocker alive: a check every 15 minutes, and one shortly after
        // any start of this process (opening the app, a reboot, the periodic check itself).
        Heal.schedule(this)
        Handler(Looper.getMainLooper()).postDelayed({
            try {
                val result = Heal.ensure(this)
                if (result != "running") Diag.log("startup check: $result")
            } catch (e: Throwable) {
                Diag.log("startup check failed: $e")
            }
        }, 4000)
    }

    companion object {
        fun applyTheme(theme: String) {
            AppCompatDelegate.setDefaultNightMode(
                when (theme) {
                    "light" -> AppCompatDelegate.MODE_NIGHT_NO
                    "dark" -> AppCompatDelegate.MODE_NIGHT_YES
                    else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                },
            )
        }
    }
}
