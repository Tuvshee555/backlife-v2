package com.backlife.feed.ui

import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.backlife.feed.Network
import com.backlife.feed.databinding.ActivityStatsBinding
import com.backlife.feed.prefs.Prefs
import com.backlife.feed.usage.Usage
import com.google.android.material.color.MaterialColors
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

class StatsActivity : AppCompatActivity() {

    private lateinit var b: ActivityStatsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityStatsBinding.inflate(layoutInflater)
        setContentView(b.root)
        Edge.pad(b.statsScreen)
        setSupportActionBar(b.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    private fun render() {
        val root = b.statsRoot
        root.removeAllViews()
        val d = resources.displayMetrics.density

        // ---- streak
        val streak = Usage.streak()
        big(root, "$streak", if (streak == 1) "day streak" else "day streak")
        caption(root, "A day counts when you used the app and stayed inside every daily limit.")

        // ---- today
        header(root, "Today")
        for (n in Network.entries) {
            val secs = Usage.seconds(n)
            val limit = Prefs.limitMinutes(n)
            val label = if (limit > 0) "${n.label} · ${Usage.format(secs)} of ${limit}m" else "${n.label} · ${Usage.format(secs)}"
            row(root, label, secs, if (limit > 0) limit * 60 else maxOf(secs, 1))
        }
        caption(root, "Total ${Usage.format(Usage.sumDays(1))}")

        // ---- last 7 days
        header(root, "Last 7 days · ${Usage.format(Usage.sumDays(7))}")
        val today = LocalDate.now()
        var max = 1
        val days = (6 downTo 0).map { today.minusDays(it.toLong()) }
        for (day in days) max = maxOf(max, Usage.totalSeconds(day))
        for (day in days) {
            val secs = Usage.totalSeconds(day)
            val name = day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
            row(root, "$name · ${Usage.format(secs)}", secs, max)
        }

        // ---- last 30 days per network
        header(root, "Last 30 days · ${Usage.format(Usage.sumDays(30))}")
        for (n in Network.entries) {
            val secs = Usage.sumDays(30, n)
            row(root, "${n.label} · ${Usage.format(secs)}", secs, maxOf(1, Usage.sumDays(30)))
        }

        root.addView(TextView(this).apply { height = (24 * d).toInt() })
    }

    private fun big(root: LinearLayout, value: String, label: String) {
        root.addView(TextView(this).apply {
            text = value
            textSize = 56f
            gravity = Gravity.CENTER
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary))
        })
        root.addView(TextView(this).apply {
            text = label
            textSize = 16f
            gravity = Gravity.CENTER
        })
    }

    private fun header(root: LinearLayout, text: String) {
        root.addView(TextView(this).apply {
            this.text = text
            textSize = 18f
            setPadding(0, (24 * resources.displayMetrics.density).toInt(), 0, (8 * resources.displayMetrics.density).toInt())
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary))
        })
    }

    private fun caption(root: LinearLayout, text: String) {
        root.addView(TextView(this).apply {
            this.text = text
            textSize = 13f
            alpha = 0.7f
            gravity = Gravity.CENTER
            setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, 0)
        })
    }

    private fun row(root: LinearLayout, label: String, value: Int, max: Int) {
        val d = resources.displayMetrics.density
        root.addView(TextView(this).apply {
            text = label
            textSize = 15f
            setPadding(0, (8 * d).toInt(), 0, (2 * d).toInt())
        })
        root.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            this.max = maxOf(max, 1)
            progress = minOf(value, this.max)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (10 * d).toInt())
        })
    }
}
