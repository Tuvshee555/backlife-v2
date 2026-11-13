package com.backlife.feed.blocker

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import com.backlife.feed.prefs.Prefs
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Blocks feeds inside the real Instagram and YouTube apps.
 *
 * An accessibility service cannot remove anything from another app's screen. What it can do
 * is notice which screen is open and immediately leave it: tap another tab or press Back.
 *
 *  - Instagram: Home feed, Reels and Search/Explore jump to Messages. A reel opened from a
 *    chat may be watched, but swiping to the next one closes the viewer.
 *  - YouTube: Home, Shorts and Subscriptions jump to the You tab. The Shorts player closes.
 */
class BlockerService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var checkScheduled = false
    private val checkRunnable = Runnable {
        checkScheduled = false
        try { check() } catch (e: Exception) { Diag.log("check failed: $e") }
    }

    private var lastActionAt = 0L
    private val recentActions = ArrayDeque<Long>()
    private var lastSignature = ""
    private var lastFallbackScanAt = 0L

    // A reel opened outside the Reels tab (from a chat).
    private var viewerSince = 0L
    private var viewerIndex = -1
    private val seenScrollSources = HashSet<String>()

    override fun onServiceConnected() {
        instance = this
        Diag.log("service connected")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        Diag.log("service unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString() ?: return
        if (pkg != IG && pkg != YT) return
        if (pkg == IG && event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            try { onInstagramScroll(event) } catch (e: Exception) { Diag.log("scroll failed: $e") }
        }
        // Throttle, don't debounce: a playing video emits content changes non-stop.
        if (!checkScheduled) {
            checkScheduled = true
            handler.postDelayed(checkRunnable, CHECK_DELAY_MS)
        }
    }

    private fun check() {
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: return
        when (root.packageName?.toString()) {
            IG -> checkInstagram(root)
            YT -> checkYouTube(root)
        }
    }

    // ------------------------------------------------------------------ Instagram

    private fun checkInstagram(root: AccessibilityNodeInfo) {
        val feed = byId(root, IG, "feed_tab")
        val clips = byId(root, IG, "clips_tab")
        val search = byId(root, IG, "search_tab")
        val direct = byId(root, IG, "direct_tab")
        val profile = byId(root, IG, "profile_tab")
        val viewer = byId(root, IG, "clips_viewer_view_pager") ?: byId(root, IG, "clips_video_container")

        val sel = when {
            feed != null && selected(feed) -> "feed"
            clips != null && selected(clips) -> "clips"
            search != null && selected(search) -> "search"
            direct != null && selected(direct) -> "direct"
            profile != null && selected(profile) -> "profile"
            else -> "none"
        }
        note(
            "ig tabs=" + listOf("feed" to feed, "clips" to clips, "search" to search, "direct" to direct, "profile" to profile)
                .joinToString(",") { (n, v) -> if (v == null) "-$n" else n } + " sel=$sel viewer=${viewer != null}",
        )

        if (sel == "feed" || sel == "clips" || sel == "search") {
            viewerSince = 0L
            act(IG, "ig:$sel->messages") { goToInstagramMessages(root, direct) }
            return
        }

        if (viewer != null) {
            val now = SystemClock.uptimeMillis()
            if (viewerSince == 0L) {
                viewerSince = now
                viewerIndex = -1
                seenScrollSources.clear()
                Diag.log("ig reel viewer opened outside the Reels tab")
            } else if (now - viewerSince > VIEWER_MAX_MS) {
                viewerSince = 0L
                act(IG, "ig:viewer-timeout") { back() }
            }
        } else {
            viewerSince = 0L
        }
    }

    private fun goToInstagramMessages(root: AccessibilityNodeInfo, direct: AccessibilityNodeInfo?): String {
        if (direct != null && click(direct)) return "tapped direct_tab"
        byId(root, IG, "action_bar_inbox_button")?.let { if (click(it)) return "tapped inbox button" }
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("instagram://direct-inbox"))
                    .setPackage(IG)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return "opened direct-inbox link"
        } catch (_: Exception) {
        }
        return back()
    }

    /** Swiping to the next reel in a viewer opened from a chat closes the viewer. */
    private fun onInstagramScroll(event: AccessibilityEvent) {
        if (viewerSince == 0L) return
        val src = try { event.source } catch (_: Exception) { null } ?: return
        val id = src.viewIdResourceName?.substringAfter(":id/") ?: "(no id) ${src.className}"
        if (seenScrollSources.add(id)) Diag.log("ig scroll source while viewer open: $id")
        if (id != "clips_viewer_view_pager") return

        val idx = event.fromIndex
        val now = SystemClock.uptimeMillis()
        if (now - viewerSince < VIEWER_GRACE_MS) {
            if (idx >= 0) viewerIndex = idx
            return
        }
        val deltaMoved = Build.VERSION.SDK_INT >= 28 && event.scrollDeltaY != 0
        val indexMoved = idx >= 0 && viewerIndex >= 0 && idx != viewerIndex
        if (viewerIndex < 0 && idx >= 0) viewerIndex = idx
        if (deltaMoved || indexMoved) {
            viewerSince = 0L
            act(IG, "ig:viewer-swipe") { back() }
        }
    }

    // ------------------------------------------------------------------ YouTube

    private fun checkYouTube(root: AccessibilityNodeInfo) {
        val shortsId = SHORTS_IDS.firstOrNull { byId(root, YT, it) != null }
        val bar = byId(root, YT, "pivot_bar")
        var tabs = if (bar != null) tabsOf(bar) else emptyList()
        if (tabs.size < 3) {
            // Fallback when the bar id changed: look for the tab labels themselves.
            val now = SystemClock.uptimeMillis()
            if (now - lastFallbackScanAt > 500) {
                lastFallbackScanAt = now
                tabs = tabsByLabel(root)
            }
        }
        tabs = tabs.sortedBy { left(it) }
        val labels = tabs.map { label(it) }
        val selIndex = tabs.indexOfFirst { selected(it) }
        val youIndex = labels.indexOfFirst { l -> YOU_LABELS.any { l.lowercase().startsWith(it) } }
            .let { if (it >= 0) it else tabs.lastIndex }

        note(
            "yt bar=${bar != null} tabs=" + labels.mapIndexed { i, l -> if (i == selIndex) "$l*" else l }.joinToString("|") +
                " shorts=${shortsId ?: "-"}",
        )

        val you = if (tabs.size >= 3 && youIndex >= 0) tabs[youIndex] else null

        if (shortsId != null) {
            act(YT, "yt:shorts($shortsId)") {
                if (you != null && selIndex != youIndex && click(you)) "tapped ${labels[youIndex]}" else back()
            }
            return
        }
        if (you != null && selIndex >= 0 && selIndex != youIndex) {
            act(YT, "yt:${labels[selIndex]}->${labels[youIndex]}") {
                if (click(you)) "tapped ${labels[youIndex]}" else "tap failed"
            }
        }
    }

    private fun tabsOf(bar: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            for (i in 0 until n.childCount) {
                val c = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
                if (c.isClickable) out.add(c) else if (depth < 3) walk(c, depth + 1)
            }
        }
        walk(bar, 0)
        return out
    }

    private fun tabsByLabel(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var seen = 0
        while (queue.isNotEmpty() && seen < 600) {
            val n = queue.removeFirst()
            seen++
            val l = label(n).lowercase()
            if (n.isClickable && TAB_LABELS.any { l == it || l.startsWith("$it:") || l.startsWith("$it,") }) {
                out.add(n)
                continue
            }
            for (i in 0 until n.childCount) {
                val c = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
                queue.add(c)
            }
        }
        return out
    }

    // ------------------------------------------------------------------ helpers

    private fun byId(root: AccessibilityNodeInfo, pkg: String, name: String): AccessibilityNodeInfo? = try {
        root.findAccessibilityNodeInfosByViewId("$pkg:id/$name")?.firstOrNull { it.isVisibleToUser }
    } catch (_: Exception) {
        null
    }

    private fun selected(n: AccessibilityNodeInfo): Boolean {
        if (n.isSelected) return true
        for (i in 0 until n.childCount) {
            val c = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
            if (c.isSelected) return true
        }
        return false
    }

    private fun label(n: AccessibilityNodeInfo): String {
        (n.contentDescription ?: n.text)?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        for (i in 0 until n.childCount) {
            val c = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
            (c.contentDescription ?: c.text)?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        return "?"
    }

    private fun left(n: AccessibilityNodeInfo): Int {
        val r = android.graphics.Rect()
        n.getBoundsInScreen(r)
        return r.left
    }

    private fun click(n: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = n
        var hops = 0
        while (cur != null && hops < 4) {
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            cur = try { cur.parent } catch (_: Exception) { null }
            hops++
        }
        return false
    }

    private fun back(): String = if (performGlobalAction(GLOBAL_ACTION_BACK)) "pressed back" else "back failed"

    /** Log a screen summary, but only when it changes. */
    private fun note(signature: String) {
        if (signature != lastSignature) {
            lastSignature = signature
            Diag.log(signature)
        }
    }

    private fun act(pkg: String, rule: String, action: () -> String) {
        val now = SystemClock.uptimeMillis()
        if (now - lastActionAt < COOLDOWN_MS) return
        lastActionAt = now

        // Loop guard: if we keep acting without the screen getting anywhere allowed, the rules
        // are wrong for this app version. Leave the app instead of fighting it.
        while (recentActions.isNotEmpty() && now - recentActions.first() > LOOP_WINDOW_MS) recentActions.removeFirst()
        recentActions.addLast(now)
        if (recentActions.size >= LOOP_LIMIT) {
            recentActions.clear()
            performGlobalAction(GLOBAL_ACTION_HOME)
            Diag.log("LOOP GUARD after $rule -> went to home screen")
            return
        }

        val result = try { action() } catch (e: Exception) { "failed: $e" }
        Diag.log("$rule => $result")
        countBlock(pkg)
    }

    // ------------------------------------------------------------------ diagnostics capture

    fun captureIn(ms: Long) {
        handler.postDelayed({ capture() }, ms)
    }

    private fun capture() {
        val root = try { rootInActiveWindow } catch (_: Exception) { null }
        if (root == null) {
            Diag.log("capture: no active window")
            Toast.makeText(this, "BackLife: nothing to capture", Toast.LENGTH_SHORT).show()
            return
        }
        val label = "${root.packageName} captured ${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())}"
        Diag.addDump(Diag.dump(root, label))
        Diag.log("captured ${root.packageName}")
        Toast.makeText(this, "BackLife: screen captured", Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val IG = "com.instagram.android"
        const val YT = "com.google.android.youtube"

        private const val CHECK_DELAY_MS = 120L
        private const val COOLDOWN_MS = 600L
        private const val LOOP_WINDOW_MS = 8_000L
        private const val LOOP_LIMIT = 7
        private const val VIEWER_GRACE_MS = 1_200L
        private const val VIEWER_MAX_MS = 3 * 60_000L

        private val SHORTS_IDS = listOf(
            "reel_recycler", "reel_player_page_container", "reel_watch_fragment_root",
            "reel_progress_bar", "reel_watch_player", "reel_time_bar",
        )
        private val YOU_LABELS = listOf("you", "library")
        private val TAB_LABELS = listOf("home", "shorts", "subscriptions", "you", "library")

        @Volatile
        var instance: BlockerService? = null
            private set

        /** Switched on in Android's accessibility settings (it may still be starting up). */
        fun isEnabled(ctx: Context): Boolean {
            val flat = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val me = ComponentName(ctx, BlockerService::class.java)
            return flat.split(':').any { ComponentName.unflattenFromString(it) == me }
        }

        private val DAY: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE
        private fun countKey(pkg: String) = "blk:$pkg:${LocalDate.now().format(DAY)}"
        private fun countBlock(pkg: String) {
            try {
                val k = countKey(pkg)
                Prefs.sp.edit().putInt(k, Prefs.sp.getInt(k, 0) + 1).apply()
            } catch (_: Exception) {
            }
        }
        fun blockedToday(pkg: String): Int = try { Prefs.sp.getInt(countKey(pkg), 0) } catch (_: Exception) { 0 }
    }
}
