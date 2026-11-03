package com.backlife.feed.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.backlife.feed.R
import com.backlife.feed.prefs.Prefs

/** Hosts the settings screens. Protected by the passcode when one is set. */
class SettingsActivity : AppCompatActivity() {

    private var unlocked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        Edge.pad(findViewById(R.id.settingsRoot))
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        unlocked = savedInstanceState?.getBoolean("unlocked") ?: false

        if (savedInstanceState == null) {
            if (Prefs.hasPin()) {
                PinDialog.verify(this) { ok ->
                    if (ok) { unlocked = true; showRoot() } else finish()
                }
            } else {
                unlocked = true
                showRoot()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("unlocked", unlocked)
    }

    private fun showRoot() {
        supportFragmentManager.beginTransaction()
            .replace(R.id.settingsContainer, RootSettingsFragment())
            .commit()
    }

    fun push(fragment: androidx.fragment.app.Fragment, title: String) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.settingsContainer, fragment)
            .addToBackStack(null)
            .commit()
        supportActionBar?.title = title
    }

    override fun onSupportNavigateUp(): Boolean {
        if (supportFragmentManager.backStackEntryCount > 0) {
            supportFragmentManager.popBackStack()
            supportActionBar?.title = getString(R.string.settings)
        } else {
            finish()
        }
        return true
    }
}
