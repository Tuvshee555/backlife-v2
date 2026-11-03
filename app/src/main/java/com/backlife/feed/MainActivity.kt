package com.backlife.feed

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.backlife.feed.databinding.ActivityMainBinding
import com.backlife.feed.prefs.Prefs
import com.backlife.feed.ui.Edge
import com.backlife.feed.ui.SettingsActivity
import com.backlife.feed.web.NetworkFragment

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private var current: Network? = null

    /** Fullscreen-video bookkeeping (WebChromeClient.onShowCustomView). */
    private var fullscreenView: View? = null
    private var fullscreenDone: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        Edge.pad(b.content)

        b.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_instagram -> { showTab(Network.INSTAGRAM); true }
                R.id.nav_youtube -> { showTab(Network.YOUTUBE); true }
                R.id.nav_facebook -> { showTab(Network.FACEBOOK); true }
                R.id.nav_messenger -> { showTab(Network.MESSENGER); true }
                R.id.nav_settings -> { startActivity(Intent(this, SettingsActivity::class.java)); false }
                else -> false
            }
        }
        b.bottomNav.setOnItemReselectedListener { item ->
            if (item.itemId != R.id.nav_settings) currentFragment()?.goHomeOrReload()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (fullscreenView != null) { exitFullscreen(); return }
                val f = currentFragment()
                if (f != null && f.goBack()) return
                moveTaskToBack(true)
            }
        })

        if (savedInstanceState == null) {
            val start = Network.byId(Prefs.lastTab) ?: Network.INSTAGRAM
            b.bottomNav.selectedItemId = menuIdFor(start)
        } else {
            // Fragments were restored; re-select the saved tab.
            val start = Network.byId(Prefs.lastTab) ?: Network.INSTAGRAM
            showTab(start)
            b.bottomNav.selectedItemId = menuIdFor(start)
        }
    }

    private fun menuIdFor(n: Network) = when (n) {
        Network.INSTAGRAM -> R.id.nav_instagram
        Network.YOUTUBE -> R.id.nav_youtube
        Network.FACEBOOK -> R.id.nav_facebook
        Network.MESSENGER -> R.id.nav_messenger
    }

    private fun showTab(n: Network) {
        if (current == n) return
        val fm = supportFragmentManager
        val tx = fm.beginTransaction()
        current?.let { fm.findFragmentByTag(it.id)?.let { f -> tx.hide(f) } }
        val existing = fm.findFragmentByTag(n.id)
        if (existing == null) {
            tx.add(R.id.container, NetworkFragment.newInstance(n), n.id)
        } else {
            tx.show(existing)
        }
        tx.commitNowAllowingStateLoss()
        current = n
        Prefs.lastTab = n.id
    }

    private fun currentFragment(): NetworkFragment? =
        current?.let { supportFragmentManager.findFragmentByTag(it.id) as? NetworkFragment }

    // ------------------------------------------------------------------ fullscreen video

    fun enterFullscreen(view: View, onDone: () -> Unit) {
        if (fullscreenView != null) { onDone(); return }
        fullscreenView = view
        fullscreenDone = onDone
        b.fullscreenContainer.addView(view)
        b.fullscreenContainer.visibility = View.VISIBLE
        b.content.visibility = View.INVISIBLE
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, b.root).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    fun exitFullscreen() {
        val v = fullscreenView ?: return
        b.fullscreenContainer.removeView(v)
        b.fullscreenContainer.visibility = View.GONE
        b.content.visibility = View.VISIBLE
        fullscreenView = null
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        WindowCompat.setDecorFitsSystemWindows(window, true)
        WindowInsetsControllerCompat(window, b.root).show(WindowInsetsCompat.Type.systemBars())
        val done = fullscreenDone
        fullscreenDone = null
        done?.invoke()
    }
}
