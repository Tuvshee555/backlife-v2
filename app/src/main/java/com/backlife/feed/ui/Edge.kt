package com.backlife.feed.ui

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Android 15 draws apps under the status and navigation bars. Pad the given view so content
 * never sits under them (and above the keyboard when it is open).
 */
object Edge {
    fun pad(view: View, bottom: Boolean = true) {
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, if (bottom) maxOf(bars.bottom, ime.bottom) else 0)
            WindowInsetsCompat.CONSUMED
        }
    }
}
