package com.backlife.feed.blocker

import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What the blocker saw and did, kept in memory so it can be shared for tuning the rules.
 * Screen captures keep the structure (view ids, classes, selected state) and mask on-screen
 * text, except short labels on buttons and tabs.
 */
object Diag {
    private const val MAX_LINES = 400
    private const val MAX_DUMPS = 6
    private const val MAX_NODES = 1500

    private val lines = ArrayDeque<String>()
    private val dumps = ArrayDeque<String>()
    private val clock = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun log(msg: String) {
        // Also to the system log, so it can be read from a computer:
        //   adb logcat -d -s BackLife
        try { android.util.Log.i("BackLife", msg) } catch (_: Throwable) {}
        lines.addLast("${clock.format(Date())} $msg")
        while (lines.size > MAX_LINES) lines.removeFirst()
    }

    @Synchronized
    fun addDump(dump: String) {
        dumps.addLast(dump)
        while (dumps.size > MAX_DUMPS) dumps.removeFirst()
    }

    @Synchronized
    fun dumpCount(): Int = dumps.size

    @Synchronized
    fun clear() {
        lines.clear()
        dumps.clear()
    }

    private fun show(s: CharSequence?, keep: Boolean): String = when {
        s.isNullOrEmpty() -> ""
        keep && s.length <= 32 -> "\"$s\""
        else -> "<${s.length}ch>"
    }

    fun dump(root: AccessibilityNodeInfo, label: String): String {
        val sb = StringBuilder("=== $label ===\n")
        var count = 0
        val r = Rect()
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (count >= MAX_NODES || depth > 40) return
            count++
            n.getBoundsInScreen(r)
            val keep = n.isClickable || n.isSelected
            sb.append(" ".repeat(depth))
                .append(n.className?.toString()?.substringAfterLast('.') ?: "?")
            n.viewIdResourceName?.let { sb.append(" #").append(it.substringAfter(":id/")) }
            show(n.text, keep).let { if (it.isNotEmpty()) sb.append(" t=").append(it) }
            show(n.contentDescription, keep).let { if (it.isNotEmpty()) sb.append(" d=").append(it) }
            sb.append(' ')
            if (n.isSelected) sb.append('S')
            if (n.isClickable) sb.append('C')
            if (n.isScrollable) sb.append('R')
            if (!n.isVisibleToUser) sb.append('H')
            sb.append(" [").append(r.left).append(',').append(r.top).append(' ')
                .append(r.right).append(',').append(r.bottom).append("]\n")
            for (i in 0 until n.childCount) {
                val c = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
                walk(c, depth + 1)
            }
        }
        try { walk(root, 0) } catch (e: Exception) { sb.append("!! ").append(e).append('\n') }
        if (count >= MAX_NODES) sb.append("... truncated at $MAX_NODES nodes\n")
        return sb.toString()
    }

    @Synchronized
    fun report(ctx: Context): String {
        val pm = ctx.packageManager
        fun ver(pkg: String): String = try {
            pm.getPackageInfo(pkg, 0).versionName ?: "?"
        } catch (_: Exception) { "not installed" }
        val sb = StringBuilder()
        sb.append("BackLife blocker report\n")
        sb.append("app ").append(ver(ctx.packageName))
            .append(" · Android ").append(Build.VERSION.RELEASE).append(" (").append(Build.VERSION.SDK_INT).append(')')
            .append(" · ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
        sb.append("instagram ").append(ver(BlockerService.IG)).append(" · youtube ").append(ver(BlockerService.YT))
            .append(" · facebook ").append(ver(BlockerService.FB)).append('\n')
        sb.append("auto-repair: ").append(Heal.canRepair(ctx)).append(" · repairs: ").append(Heal.repairCount()).append('\n')
        sb.append("service running: ").append(BlockerService.instance != null).append("\n\n")
        sb.append("--- log (oldest first) ---\n")
        lines.forEach { sb.append(it).append('\n') }
        sb.append("\n--- captures: ").append(dumps.size).append(" ---\n")
        dumps.forEach { sb.append(it).append('\n') }
        return sb.toString()
    }

    fun writeFile(ctx: Context): File {
        val dir = File(ctx.cacheDir, "diag").apply { mkdirs() }
        return File(dir, "backlife-blocker-report.txt").apply { writeText(report(ctx)) }
    }
}
