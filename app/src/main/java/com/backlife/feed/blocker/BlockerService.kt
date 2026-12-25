package com.backlife.feed.blocker

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.media.AudioManager
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.backlife.feed.R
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
        try { check() } catch (e: Throwable) { Diag.log("check failed: $e") }
    }

    private var lastActionAt = 0L
    private val recentActions = ArrayDeque<Long>()
    private var lastSignature = ""
    private var lastFallbackScanAt = 0L

    // The real colour of each app's bar, read from the screen, so covers blend in.
    private var fbHeaderBottom = 0
    private var fbHeaderAt = 0L
    private val barColors = HashMap<String, Int>()
    private val lastSampleAt = HashMap<String, Long>()
    private var sampling = false
    private val sampleFails = HashMap<String, Int>()

    override fun onServiceConnected() {
        instance = this
        Heal.markWanted()
        Diag.log("service connected")
        try {
            Prefs.sp.edit()
                .putInt("svc_starts", Prefs.sp.getInt("svc_starts", 0) + 1)
                .putLong("svc_last_start", System.currentTimeMillis())
                .apply()
        } catch (_: Throwable) {
        }
        refreshWatched()
        try {
            contentResolver.registerContentObserver(Settings.Global.getUriFor("private_dns_mode"), false, dnsObserver)
            contentResolver.registerContentObserver(Settings.Global.getUriFor("private_dns_specifier"), false, dnsObserver)
        } catch (e: Exception) {
            Diag.log("dns observer failed: $e")
        }
        handler.removeCallbacks(healthTick)
        handler.postDelayed(healthTick, 5_000)
        // One of the apps may already be open (the service was restarted under it).
        handler.postDelayed({ scheduleCheck(urgent = true) }, 300)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        clearCovers()
        Diag.log("service unbound")
        dropFloat()
        dropShadeGuard()
        dropEntry()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        try { contentResolver.unregisterContentObserver(dnsObserver) } catch (_: Exception) {}
        clearCovers()
        dropFloat()
        dropShadeGuard()
        dropEntry()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    /** Meant for services that speak: "stop talking". Nothing here is feedback to be cut short. */
    override fun onInterrupt() {}

    /** The phone was turned while the screen was covered: the cover is refitted at once. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        fitEntry()
    }

    // ---- timing: react to the moment an app is opened or left, not to the next poll

    /** The watched app in front at the last check, or null. */
    private var currentPkg: String? = null
    private var liveWanted: Map<String, Rect> = emptyMap()
    private var liveColor = 0
    /** Covers each app had when it was last left; put back the instant it reopens. */
    private val lastCovers = HashMap<String, Pair<Map<String, Rect>, Int>>()
    /** The last non-empty covers of each app, with their colour and when they were last up. */
    private val lastShown = HashMap<String, Triple<Map<String, Rect>, Int, Long>>()
    /** While reopening: keep the put-back covers until the app has drawn enough to be read. */
    private var optimisticUntil = 0L
    /** Just after leaving: the app is still animating away and must not be covered again. */
    private var holdOffUntil = 0L
    private var lastCheckAt = 0L
    /** Until when home-screen events are the launcher animating an open, not the user leaving. */
    private var graceUntil = 0L
    private var checkDueAt = 0L
    /** How many looks in a row found the screen reading the same. */
    private var stableChecks = 0
    private var nullRoots = 0

    private val homePkgs: Set<String> by lazy {
        val set = hashSetOf("com.miui.home", "com.mi.android.globallauncher")
        try {
            packageManager.resolveActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY,
            )?.activityInfo?.packageName?.let { set.add(it) }
        } catch (_: Exception) {
        }
        set
    }

    private fun holdingOptimistic() = SystemClock.uptimeMillis() < optimisticUntil

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Nothing thrown in here may escape: an uncaught error kills the whole service, and
        // Android then shows it as "malfunctioning" until it is switched off and on again.
        try { handleEvent(event ?: return) } catch (e: Throwable) { Diag.log("event failed: $e") }
    }

    private fun handleEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString()
        if (pkg == packageName) return // our own cover windows
        val t = event.eventType
        val now = SystemClock.uptimeMillis()
        val stateChange = t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED

        if (pkg == IG || pkg == YT || pkg == FB) {
            if (pkg == FB && (stateChange || t == AccessibilityEvent.TYPE_VIEW_CLICKED ||
                    t == AccessibilityEvent.TYPE_VIEW_SCROLLED || t == AccessibilityEvent.TYPE_VIEW_SELECTED)
            ) {
                fbDirty = true
                // A tap on one of Facebook's tabs says which tab is showing, sooner than the
                // screen can be read. Without it, Friends -> Home -> scroll at once left the
                // service believing it was still on Friends, and the feed went unrecognised.
                val tapped = (event.contentDescription ?: event.text?.joinToString(" "))?.toString()
                if (tapped != null) FB_TAB.find(tapped)?.let { fbPrevSel = it.groupValues[1].trim().lowercase() }
            }
            if (pkg == FB && t == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
                fbScrolled = true
                fbScrollSource = try { event.source } catch (_: Exception) { null }
                // Scrolling before the tabs were ever seen: the feed was reached ahead of the cover.
                if (!fbSeenThisVisit && !fbRecoverDone) fbSuspicious = true
            }
            // Flicked to the app switcher and straight back: a new window event from the app, well
            // after the home screen's, with the app in use again, is the return and not the
            // leaving animation. Do not wait the hold-off out with nothing covered.
            if (stateChange && currentPkg == null && now < holdOffUntil && holdOffUntil - now < HOLD_OFF_MS - 200) {
                val front = try { rootInActiveWindow?.packageName?.toString() } catch (_: Throwable) { null }
                if (front == pkg) {
                    holdOffUntil = 0L
                    checkNow()
                    return
                }
            }
            // A tap, a tab change or a new screen is the user doing something: look promptly.
            // Everything else (a playing video redrawing itself) can wait its turn.
            val touched = stateChange || t == AccessibilityEvent.TYPE_VIEW_CLICKED || t == AccessibilityEvent.TYPE_VIEW_SELECTED
            val ytScroll = pkg == YT && t == AccessibilityEvent.TYPE_VIEW_SCROLLED
            if (pkg == YT && (touched || ytScroll)) ytDirty = true
            // The list of reels moving under the cover over a sent reel (a swipe that got
            // through along an edge): that is no longer the reel that was sent.
            if (pkg == IG && igSentReel && t == AccessibilityEvent.TYPE_VIEW_SCROLLED && now - igShieldAt > 1_500) igSentScrolled = true
            scheduleCheck(urgent = touched || ytScroll)
            return
        }

        // A tap on a watched app's icon. The app is on screen and can be touched a moment
        // before it reports itself, which was enough to tap a story or start a scroll. So its
        // covers go up now, on the tap, and are corrected once the app can be read.
        if (pkg != null && pkg in homePkgs && t == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            val name = (event.contentDescription ?: event.text?.joinToString(" "))?.toString()?.trim()?.lowercase()
            val target = HOME_LABELS[name]
            if (target != null && !NightBlock.isNight()) {
                showEntry(target, fromTap = true, restart = true)
                pauseDue.remove(target) // this is that pause
            }
            if (target != null && covers.isEmpty() && !NightBlock.isNight()) {
                val put = loadTemplate(target)
                if (put != null) {
                    smallMode = false
                    smallSince = 0L
                    currentPkg = target
                    graceUntil = now + PRE_OPEN_MS
                    optimisticUntil = now + PRE_OPEN_MS
                    setCovers(put.first, put.second)
                    startWatchdog()
                    Diag.log("tapped \"$name\" on the home screen: covers up before it opens")
                    handler.postDelayed({ scheduleCheck(urgent = true) }, PRE_OPEN_MS + 30)
                }
            }
            return
        }

        // Home screen or recents came forward while a watched app was in front: it is gone
        // this instant. The app keeps reporting itself as in front while it animates away, so
        // ignore it for a moment.
        if (stateChange && pkg != null && pkg in homePkgs && (currentPkg != null || covers.isNotEmpty())) {
            if (now < graceUntil) {
                // The home screen also reports itself while it animates an app open. Taking
                // that for "left" pulled the covers down for half a second right after they
                // went up. A real exit this early is caught by the watchdog instead.
                Diag.log("home-screen event while an app is opening: ignored")
                return
            }
            optimisticUntil = 0L
            holdOffUntil = now + HOLD_OFF_MS
            Diag.log("left to home screen ($pkg)")
            leave(pkg)
            handler.postDelayed({ checkNow() }, HOLD_OFF_MS + 20)
            return
        }

        // The shade starting to come down over a watched app. Waiting for it to announce
        // itself as a new window was slow: by then it was fully open. Any event from it is
        // enough to ask one cheap question, whether it is the window in use now.
        if (pkg == SYSTEM_UI && (currentPkg != null || covers.isNotEmpty() || entryView != null)) {
            if ((stateChange || now - shadeLookAt > 40) && (stateChange || now - lastCheckAt > 100)) {
                shadeLookAt = now
                val front = try { rootInActiveWindow?.packageName?.toString() } catch (_: Throwable) { null }
                if (front == SYSTEM_UI && !otherSystemWindow(now) && !keyguardUp()) {
                    // Cover first, look after: the look takes a moment, the cover does not.
                    val app = currentPkg ?: entryPkg
                    if (app == IG || app == YT || app == FB) holdForShade(app)
                    checkNow()
                }
            }
            return
        }

        // Browsers are always watched (the apps' websites are closed in them); the adult lock
        // adds the apps that go around it and the settings that could remove it.
        if (pkg != null) {
            val lock = AdultLock.isOn()
            val watch = when {
                pkg in browserApps || pkg in OTHER_CLIENTS -> true
                !lock -> false
                pkg in bypassApps -> true
                pkg in homePkgs -> true // its uninstall question can be drawn inside the same window, with no new window to announce it
                pkg in AdultLock.SETTINGS_APPS -> true
                else -> false
            }
            if (watch) {
                scheduleCheck(urgent = stateChange, slow = true)
                return
            }
        }

        // Anything else coming forward while a watched app was in front: look right away.
        // The notification shade is one of those, and it is looked at even when no app has
        // been checked yet (the app was opened a moment ago and the shade pulled at once).
        if (stateChange && (pkg == SYSTEM_UI || covers.isNotEmpty() || currentPkg != null)) checkNow()
    }

    /**
     * Only listen to the apps that matter. Without this the service is woken by every change
     * on every screen of every app, which costs battery and makes the phone kill it.
     */
    fun refreshWatched() {
        try {
            val info = serviceInfo ?: return
            val set = LinkedHashSet<String>()
            set += listOf(IG, YT, FB, "com.android.systemui")
            set += homePkgs
            browserApps = AdultLock.BROWSERS + AdultLock.SEARCH_APPS + installedBrowsers()
            set += browserApps
            set += OTHER_CLIENTS
            if (AdultLock.isOn()) {
                bypassApps = AdultLock.BYPASS_APPS + vpnApps()
                set += AdultLock.SETTINGS_APPS
                set += bypassApps
            }
            info.packageNames = set.toTypedArray()
            serviceInfo = info
            Diag.log("watching ${set.size} apps" + (bypassApps - AdultLock.BYPASS_APPS).let { if (it.isEmpty()) "" else ", VPN apps closed: ${it.joinToString(",")}" })
            (browserApps - AdultLock.BROWSERS - AdultLock.SEARCH_APPS).let { if (it.isNotEmpty()) Diag.log("also treated as browsers: ${it.joinToString(",")}") }
        } catch (e: Throwable) {
            Diag.log("could not narrow watched apps: $e")
        }
    }

    /**
     * Everything that shows the web: the known browsers and search apps, plus whatever is
     * installed that offers to open a web link. Watched for the address they show, and
     * closed altogether at night.
     */
    private var browserApps: Set<String> = AdultLock.BROWSERS + AdultLock.SEARCH_APPS

    private fun installedBrowsers(): Set<String> = try {
        val view = Intent(Intent.ACTION_VIEW, Uri.parse("http://www.example.com/")).addCategory(Intent.CATEGORY_BROWSABLE)
        packageManager.queryIntentActivities(view, PackageManager.MATCH_ALL)
            .mapNotNull { it.activityInfo?.packageName }
            .filter { it != packageName && it != IG && it != YT && it != FB && it !in AdultLock.SETTINGS_APPS && it !in homePkgs }
            .toSet()
    } catch (e: Throwable) {
        Diag.log("could not list browsers: $e")
        emptySet()
    }

    /** Apps closed outright while the adult lock is on: the fixed list plus installed VPN apps. */
    private var bypassApps: Set<String> = AdultLock.BYPASS_APPS

    /**
     * Installed apps that are VPNs (they declare a VPN service). Apps that came with the
     * phone are left alone, and so are ordinary browsers, which are handled on their own.
     */
    private fun vpnApps(): Set<String> = try {
        packageManager.queryIntentServices(Intent("android.net.VpnService"), 0)
            .mapNotNull { it.serviceInfo }
            .filter { (it.applicationInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0 }
            .map { it.packageName }
            .filter {
                it != packageName && it != IG && it != YT && it != FB && it !in browserApps &&
                    it !in AdultLock.SETTINGS_APPS && it !in homePkgs
            }
            .toSet()
    } catch (e: Throwable) {
        Diag.log("could not list VPN apps: $e")
        emptySet()
    }

    /**
     * Throttle, don't debounce: a playing video emits content changes non-stop. Every look at
     * the screen runs on the watched app's own UI thread, so looking too often makes that app
     * stutter. While the screen keeps reading the same, look less often; an [urgent] event
     * (a tap, a new screen) is looked at promptly.
     */
    private fun scheduleCheck(urgent: Boolean = false, slow: Boolean = false) {
        val gap = when {
            urgent -> URGENT_DELAY_MS
            slow -> SLOW_DELAY_MS // a page being scrolled in a browser: no need to keep up with it
            stableChecks >= 3 -> STABLE_DELAY_MS
            else -> CHECK_DELAY_MS
        }
        val wait = (gap - (SystemClock.uptimeMillis() - lastCheckAt)).coerceIn(0L, gap)
        if (!checkScheduled) {
            checkScheduled = true
            checkDueAt = SystemClock.uptimeMillis() + wait
            handler.postDelayed(checkRunnable, wait)
        } else if (urgent && SystemClock.uptimeMillis() + wait < checkDueAt - 20) {
            // A slower check is already waiting; bring it forward.
            handler.removeCallbacks(checkRunnable)
            checkDueAt = SystemClock.uptimeMillis() + wait
            handler.postDelayed(checkRunnable, wait)
        }
    }

    private fun checkNow() {
        handler.removeCallbacks(checkRunnable)
        checkScheduled = false
        try { check() } catch (e: Throwable) { Diag.log("check failed: $e") }
    }

    private fun check() {
        val now = SystemClock.uptimeMillis()
        lastCheckAt = now
        val root = try { rootInActiveWindow } catch (_: Exception) { null }
        if (root == null) {
            // Between screens there is briefly no window to read. Only a lasting absence counts.
            if (++nullRoots < 3) {
                if (covers.isNotEmpty() || currentPkg != null) handler.postDelayed({ scheduleCheck() }, 150)
                return
            }
        } else {
            nullRoots = 0
        }
        val pkg = root?.packageName?.toString()
        if (pkg == IG || pkg == YT || pkg == FB) {
            shadeMisses = 0
            if (shadeMode) {
                shadeMode = false
                        Diag.log("shade closed: $pkg is in front again")
            }
            if (now < holdOffUntil) return // still animating away
            if (floatPkg == pkg) dropFloat() // in front now: the small-window rule below deals with it
            if (now - floatScanAt > FLOAT_SCAN_MS) scanFloat(pkg) // another watched app may be floating over this one

            // A watched app shrunk into a floating window or a split screen. The phone then
            // reports its contents at full size and merely shifted, so covers land in the
            // wrong place (seen on the device). Covers are not used there at all: wherever
            // one would be needed, the app is sent Back until it closes. See closeSmall().
            // An app also reports odd bounds for a moment while it opens or closes, and a
            // pop-up dialog is a small window too, so this only counts once it has lasted,
            // and then only acts on screens that have something to hide.
            val small = smallWindow(root)
            if (small) {
                if (smallSince == 0L || now - smallSeenAt > 700) smallSince = now
                smallSeenAt = now
            } else {
                smallSince = 0L
            }
            val wasSmall = smallMode
            smallMode = small && now - smallSince >= SMALL_WINDOW_MS
            if (smallMode != wasSmall) {
                val r = Rect()
                root.getBoundsInScreen(r)
                Diag.log("$pkg window ${if (smallMode) "is small" else "is full again"} [${r.left},${r.top} ${r.right},${r.bottom}]")
                // Really a small window, not one still growing out of the app switcher: its own
                // rule deals with it. The pause waits until the app fills the screen.
                if (smallMode && entryPkg == pkg && !entryShade) {
                    dropEntry()
                    pauseDue.add(pkg)
                }
            }
            if (small && !smallMode) handler.postDelayed({ scheduleCheck(urgent = true) }, 300)

            // Night: closed.
            if (NightBlock.isNight()) {
                dropEntry()
                dropShadeGuard()
                if (covers.isNotEmpty()) clearCovers()
                liveWanted = emptyMap()
                when {
                    // Home would leave a floating window on screen, still playing. Back closes it.
                    smallMode -> act(pkg, "night:small-window") {
                        toastOnce("Closed until ${NightBlock.ENDS}")
                        back()
                    }
                    small -> Unit // opening, or a floating window: known in a moment
                    else -> act(pkg, "night") {
                        toastOnce("Closed until ${NightBlock.ENDS}")
                        if (performGlobalAction(GLOBAL_ACTION_HOME)) "sent to the home screen" else "home failed"
                    }
                }
                // Keep looking for as long as it stays in front.
                handler.postDelayed({ scheduleCheck(urgent = true) }, 700)
                return
            }
            val shape = Rect()
            root.getBoundsInScreen(shape)
            if (!small && shape.width() <= shape.height()) showShadeGuard() else dropShadeGuard()
            currentPkg?.let {
                if (it != pkg) { // straight from one of these apps to another
                    remember()
                    pauseDue.add(it)
                }
            }
            val justOpened = currentPkg != pkg
            // Away for more than a moment (not a volume panel or a dialog flickering past):
            // the opening pause. See showEntry().
            val seen = lastFront[pkg] ?: 0L
            lastFront[pkg] = now
            // Coming back out of the app switcher the window is small while it grows: that is
            // the moment to cover, not one to wait out.
            if (!small || justOpened) {
                val due = pauseDue.remove(pkg)
                if (due || (justOpened && now - seen > ENTRY_AWAY_MS)) {
                    showEntry(pkg, restart = due)
                }
            }
            currentPkg = pkg
            if (justOpened) graceUntil = maxOf(graceUntil, now + OPEN_GRACE_MS)
            if (justOpened) {
                // The app has just come to the front. Put its covers back where they were when
                // it was left, before it has even finished drawing; the checks that follow
                // correct them if it opened on a different screen.
                // Preferred: the saved covers of its home screen, which is where a fresh start
                // lands and where a wrong guess costs nothing but a brief flash.
                val last = lastCovers[pkg]
                val put = loadTemplate(pkg) ?: last?.takeIf { it.first.isNotEmpty() }
                if (put != null && covers.isEmpty() && !small) {
                    // If it was last left on a screen without covers (a chat), let go sooner.
                    val hold = if (last != null && last.first.isEmpty()) 350L else OPTIMISTIC_MS
                    optimisticUntil = now + hold
                    setCovers(put.first, put.second)
                    Diag.log("opened $pkg: covers up at once")
                    // Look again the moment the hold ends, so a wrong guess never outstays it.
                    handler.postDelayed({ scheduleCheck(urgent = true) }, hold + 30)
                }
            }
            startWatchdog()
            when (pkg) {
                IG -> checkInstagram(root)
                YT -> checkYouTube(root)
                else -> checkFacebook(root)
            }
        } else {
            // The notification shade or quick settings over a watched app: the app is still on
            // screen beneath it, so it is still checked (see "the notification shade" below).
            if (pkg == SYSTEM_UI && now >= holdOffUntil) {
                // The power menu, the volume panel, a screenshot...: not the pull-down panel,
                // and nothing to do about them (the watchdog also arrives here, not only events).
                if (otherSystemWindow(now)) return
                val under = try { appUnderShade() } catch (e: Throwable) { Diag.log("shade lookup failed: $e"); null }
                if (under != null) {
                    shadeMisses = 0
                    smallMode = false
                    smallSince = 0L
                    checkUnderShade(under.first, under.second)
                    return
                }
                // The lookup can fail for a moment while the shade animates (no windows listed
                // yet, the app busy). Look again before deciding the app has gone: leaving now
                // would stop the watchdog, and with it every further look.
                if ((shadeMode || currentPkg != null) && ++shadeMisses < 3 && !keyguardUp()) {
                    handler.postDelayed({ scheduleCheck(urgent = true) }, 200)
                    return
                }
            } else {
                shadeMisses = 0
            }
            if (shadeMode) {
                shadeMode = false
                        Diag.log("shade closed")
            }
            // Home screen, another app, notification shade... unless the app we just covered
            // is still on its way in.
            smallMode = false
            smallSince = 0L
            if (!holdingOptimistic()) leave(pkg)
            if (entryShade && pkg != null && pkg != SYSTEM_UI) cutEntry() // sent home: nothing to hold any more
            if (pkg == SYSTEM_UI) { // still the system's window: look once more
                handler.removeCallbacks(systemLook)
                handler.postDelayed(systemLook, 500)
            }
            if (root != null && pkg != null) {
                try { guard(root, pkg) } catch (e: Throwable) { Diag.log("guard failed: $e") }
                if (now - floatScanAt > FLOAT_SCAN_MS) scanFloat(pkg)
            }
        }
    }

    // ------------------------------------------------------------------ adult lock

    /** Re-applies the DNS filter the moment anything changes the Private DNS setting. */
    private val dnsObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            try { AdultLock.apply(this@BlockerService) } catch (e: Throwable) { Diag.log("dns observer failed: $e") }
        }
    }

    private val healthTick = object : Runnable {
        override fun run() {
            try {
                AdultLock.apply(this@BlockerService)
                AdultLock.healthCheck(this@BlockerService)
                // At night, look at what is open even if it reports nothing by itself (a browser
                // left on a full-screen video since before the hour).
                if (NightBlock.isNight()) scheduleCheck()
                // A browser installed since the last look is watched like the rest.
                if (AdultLock.BROWSERS + AdultLock.SEARCH_APPS + installedBrowsers() != browserApps) {
                    Diag.log("browsers changed")
                    refreshWatched()
                }
                // A VPN app installed since the last look joins the closed apps.
                if (AdultLock.isOn()) {
                    val now = AdultLock.BYPASS_APPS + vpnApps()
                    if (now != bypassApps) {
                        Diag.log("VPN apps now: ${(now - AdultLock.BYPASS_APPS).joinToString(",").ifEmpty { "none" }}")
                        refreshWatched()
                    }
                }
            } catch (e: Throwable) {
                Diag.log("health tick failed: $e")
            }
            handler.postDelayed(this, HEALTH_MS)
        }
    }

    private fun guard(root: AccessibilityNodeInfo, pkg: String) {
        val lock = AdultLock.isOn()
        when {
            pkg in OTHER_CLIENTS -> act(pkg, "other-client") {
                toastOnce("BackLife: this app is off")
                sendAway(root)
            }
            // Night: no browser and no search app at all. This is the hour the filter gets
            // tested hardest, and a filtered search still finds something to look at.
            NightBlock.isNight() && pkg in browserApps -> act(pkg, "night:browser-app") {
                toastOnce("Browsers are closed until ${NightBlock.ENDS}")
                sendAway(root)
            }
            lock && pkg in bypassApps -> act(pkg, "adult:bypass-app") {
                toastOnce("Blocked while the adult lock is on")
                sendAway(root)
            }
            pkg in browserApps -> {
                val shown = browserAddress(root, pkg)
                if (shown == null) {
                    if (lock && secureDnsPage(root)) act(pkg, "adult:secure-dns") {
                        toastOnce("Locked. Ask to unlock in BackLife Feed and wait.")
                        back()
                    }
                    return
                }
                val site = Sites.blocked(shown)
                // Picture and video search: a filtered search still fills these with thumbnails.
                val media = lock && !site && Sites.mediaSearch(shown)
                val relay = lock && !site && !media && Sites.relayed(shown)
                if (site || media || relay || lock && AdultLock.isExplicit(shown)) {
                    act(pkg, if (site) "site:browser" else if (media) "adult:media-search" else if (relay) "adult:relay" else "adult:browser") {
                        performGlobalAction(GLOBAL_ACTION_BACK)
                        if (smallWindow(root)) handler.postDelayed({ scheduleCheck(urgent = true) }, 700) // Home would leave it open
                        else handler.postDelayed({ try { performGlobalAction(GLOBAL_ACTION_HOME) } catch (_: Throwable) {} }, 250)
                        toastOnce(
                            when {
                                media -> "Image and video search are off"
                                relay -> "Pages opened through a translator or proxy are off"
                                !site -> "Blocked"
                                NightBlock.isNight() -> "Closed until ${NightBlock.ENDS}"
                                else -> "BackLife: not in a browser. Use the app."
                            },
                        )
                        "left page"
                    }
                }
            }
            lock && pkg in AdultLock.SETTINGS_APPS -> {
                val why = removalScreen(root, pkg) ?: return
                act(pkg, "adult:settings($why)") {
                    val say = if (why == "not-english") "Locked. Set the phone's language to English to open this." else "Locked. Ask to unlock in BackLife Feed and wait."
                    Toast.makeText(this, say, Toast.LENGTH_LONG).show()
                    back()
                }
            }
        }
    }

    /** Out of an app that is off. Home leaves a floating window where it is; Back closes it. */
    private fun sendAway(root: AccessibilityNodeInfo): String {
        handler.postDelayed({ scheduleCheck(urgent = true) }, 700)
        return if (smallWindow(root)) back() else if (performGlobalAction(GLOBAL_ACTION_HOME)) "home" else "home failed"
    }

    /**
     * Chrome's own page for choosing a DNS provider, which would go round the phone's filter.
     * The page above it also says "Use secure DNS", but offers no providers.
     */
    private fun secureDnsPage(root: AccessibilityNodeInfo): Boolean {
        fun has(t: String) = try { !root.findAccessibilityNodeInfosByText(t).isNullOrEmpty() } catch (_: Exception) { false }
        return has("Use secure DNS") && (has("Choose another provider") || has("current service provider") || has("custom provider"))
    }

    /**
     * The address a browser is showing. Only a committed address counts: while the bar is
     * being typed in it holds half-written words.
     */
    private fun browserAddress(root: AccessibilityNodeInfo, pkg: String): String? {
        for (id in URL_BAR_IDS) {
            val n = try { root.findAccessibilityNodeInfosByViewId("$pkg:id/$id")?.firstOrNull() } catch (_: Exception) { null } ?: continue
            if (n.isFocused) return null
            val t = n.text?.toString()
            return if (!t.isNullOrBlank() && !n.isShowingHintText) t else null
        }
        // Unknown browser: the first text field in the top quarter of the screen is its bar.
        val limit = resources.displayMetrics.heightPixels / 4
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        val r = Rect()
        var seen = 0
        while (queue.isNotEmpty() && seen < 150) {
            val n = queue.removeFirst()
            seen++
            n.getBoundsInScreen(r)
            if (r.top > limit) continue
            if (n.isVisibleToUser && r.bottom <= limit && n.className?.toString()?.endsWith("EditText") == true) {
                if (n.isFocused) return null
                val t = n.text?.toString()
                return if (!t.isNullOrBlank() && !n.isShowingHintText) t else null
            }
            for (i in 0 until n.childCount) {
                val c = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
                queue.add(c)
            }
        }
        return null
    }

    /**
     * Is this one of the screens that could take the lock off? Returns which, or null.
     * Goes by the words on screen, so it needs the phone in English.
     */
    private fun removalScreen(root: AccessibilityNodeInfo, pkg: String): String? {
        fun texts(word: String): List<String> = try {
            root.findAccessibilityNodeInfosByText(word)?.mapNotNull { (it.text ?: it.contentDescription)?.toString() } ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        fun has(word: String) = texts(word).isNotEmpty()
        fun exact(word: String) = texts(word).any { it.trim().equals(word, ignoreCase = true) }

        // Changing the date, time or time zone (the night hours go by the phone's clock).
        if (pkg !in homePkgs && (has("Set time automatically") || has("Automatic date"))) return "date-time"

        // Changing Private DNS.
        if (has("Private DNS provider hostname")) return "private-dns"

        // A second space is a second phone, in which this service does not run.
        if (pkg == "com.miui.securitycore" && has("Second space")) return "second-space"

        val mine = texts(APP_LABEL)
        if (mine.isEmpty()) return null
        // Everything below reads English. In another language, any settings screen that names
        // this app is closed, or changing the language would switch the lock's guard off.
        if (pkg !in homePkgs && android.content.res.Resources.getSystem().configuration.locales[0].language != "en") return "not-english"
        // A question that names this app: "Uninstall BackLife Feed?", "Stop BackLife Feed?"...
        if (mine.any {
                it.contains("uninstall", true) || it.contains("delete", true) || it.contains("remove", true) ||
                    it.contains("Stop $APP_LABEL", true) || it.contains("Use $APP_LABEL", true)
            }
        ) {
            return "names-this-app"
        }
        // An uninstall question that shows this app's name on its own line, with the verb only
        // on a button: an "Uninstall" / "Delete" button next to "Cancel", wherever it is asked
        // (the home screen included). The app was uninstalled once through a screen the rules
        // above did not know.
        val confirm = listOf("Uninstall", "Delete", "Remove", "Uninstall app", "OK").any { exact(it) } && exact("Cancel")
        if (confirm && (listOf("Uninstall", "Delete", "Remove", "Uninstall app").any { exact(it) } || has("uninstall"))) {
            return "uninstall-question"
        }
        // A list of apps to tick and uninstall together, with this app ticked.
        if (tickedInList(root)) return "ticked-for-uninstall"
        return when {
            // The system's uninstall question. Installing an update shows the name too and
            // must stay possible, so the word "uninstall" has to be there.
            "packageinstaller" in pkg -> if (has("uninstall")) "uninstall-dialog" else null
            // The home screen: only a dialog that names this app (handled above). Its icon label
            // is always somewhere on the home screen, so nothing looser is safe here.
            pkg in homePkgs -> null
            // This app's info page, and its storage page: clearing the data wipes the lock.
            else -> if (has("Force stop") || has("Clear data") || has("Clear storage") || has("Clear all data") || exact("Clear cache")) "app-info" else null
        }
    }

    /** Is this app's row in a list ticked (a checkbox near its name)? */
    private fun tickedInList(root: AccessibilityNodeInfo): Boolean {
        val rows = try { root.findAccessibilityNodeInfosByText(APP_LABEL) } catch (_: Exception) { null } ?: return false
        for (n in rows.take(4)) {
            // up to the row that holds the name, then anything checkable inside it
            var row: AccessibilityNodeInfo? = n
            // but not up to the list itself, where any other app's tick would count
            repeat(3) {
                val p = try { row?.parent } catch (_: Exception) { null }
                if (p != null && !p.isScrollable && p.collectionInfo == null) row = p
            }
            val top = row ?: continue
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(top)
            var seen = 0
            while (queue.isNotEmpty() && seen < 40) {
                val c = queue.removeFirst()
                seen++
                if (c.isCheckable && c.isChecked) return true
                for (i in 0 until c.childCount) {
                    val k = try { c.getChild(i) } catch (_: Exception) { null } ?: continue
                    queue.add(k)
                }
            }
        }
        return false
    }

    private fun remember() {
        val pkg = currentPkg ?: return
        lastFront[pkg] = SystemClock.uptimeMillis() // it was in front until now
        // On the way out an app first reports an empty screen, which wipes the live covers.
        // What counts is what was up until a moment ago.
        val recent = lastShown[pkg]
        lastCovers[pkg] = when {
            liveWanted.isNotEmpty() -> HashMap(liveWanted) to liveColor
            recent != null && SystemClock.uptimeMillis() - recent.third < 1_500 -> recent.first to recent.second
            else -> emptyMap<String, Rect>() to 0
        }
    }

    /** [front]: what is in front instead, when known. */
    private fun leave(front: String? = null) {
        val left = currentPkg
        if (left != null && front != null && front != SYSTEM_UI) {
            pauseDue.add(left)
            awayUntil = SystemClock.uptimeMillis() + AWAY_WATCH_MS
            handler.removeCallbacks(awayLook)
            handler.postDelayed(awayLook, AWAY_LOOK_MS)
        }
        if (currentPkg == FB) {
            fbTabsSeen = false
            fbSeenThisVisit = false
            fbSentReel = false
            fbOtherSince = 0L
            fbScrolled = false
            fbSuspicious = false
            fbRecoverDone = false
            fbRecoverTries = 0
            fbFeedSeen = false
            fbKind = null
            fbPrevSel = null
            fbHomeTab = null
        }
        remember()
        currentPkg = null
        igReturnTo = null
        dropShadeGuard()
        shadeMode = false
        smallMode = false
        smallSince = 0L
        // A new visit starts clean: Home right after reopening is not "Back from a tab".
        igOtherTabAt = 0L
        fbOtherTabAt = 0L
        clearCovers()
    }

    // ------------------------------------------------------------------ Facebook

    /**
     * Facebook gives its views no ids, but its main tabs announce themselves as
     * "Home, tab 1 of 6", "Reels, tab 2 of 6"... That is what this goes by.
     *
     *  - Reels / Video / Marketplace tabs are covered, and jump away if opened.
     *  - On Home the feed is covered; the header with search stays usable.
     *  - Friends, Notifications, Menu, search and profiles are left alone.
     */
    private fun checkFacebook(root: AccessibilityNodeInfo) {
        val found = try { root.findAccessibilityNodeInfosByText(", tab ") } catch (_: Exception) { null } ?: emptyList()
        val tabs = LinkedHashMap<String, AccessibilityNodeInfo>()
        for (n in found) {
            if (!n.isVisibleToUser) continue
            val m = FB_TAB.find(n.contentDescription?.toString() ?: continue) ?: continue
            tabs.putIfAbsent(m.groupValues[1].trim().lowercase(), n)
        }
        if (tabs.size < 3) {
            note("fb tabs=none(${found.size} candidates)")
            if (fbTabsSeen) {
                // The tabs just went away. Tapping a header button does that, and so does
                // scrolling the Home feed, which hides Facebook's bars.
                fbTabsSeen = false
                if (fbScrolled && fbPrevSel == "home" && !fbRecoverDone) fbSuspicious = true
            }
            // No tabs: work out what this screen is rather than assume it was opened on
            // purpose. The reel player has a back arrow like any ordinary page.
            fbHomeTab = found.firstOrNull { it.contentDescription?.toString()?.startsWith("Home, tab", ignoreCase = true) == true }
            when (val kind = facebookScreen(root, found.size)) {
                "reel", "story" -> {
                    // Facebook opened straight onto a reel, before any of its own screens
                    // were seen: it came from a link someone sent. It may play, shielded
                    // like Instagram's. One reached from inside Facebook is closed.
                    if (kind == "reel" && !fbSeenThisVisit && !smallMode) {
                        if (!fbSentReel) Diag.log("fb: opened on a reel from outside -> allowed, shielded")
                        fbSentReel = true
                        val r = Rect()
                        root.getBoundsInScreen(r)
                        r.top = maxOf(r.top, statusBarHeight())
                        r.bottom -= (24 * resources.displayMetrics.density).toInt() // the home gesture starts down there
                        setCovers(mapOf("fb:reel_shield" to r), 0)
                        return
                    }
                    act(FB, "fb:$kind-viewer") { back() }
                    return
                }
                "feed" -> {
                    fbFeedSeen = true
                    if (!fbRecoverDone) fbSuspicious = true
                }
                "other" -> {
                    fbFeedSeen = false
                    // Settled on one of Facebook's own pages (a profile, a post): from here on a
                    // reel was picked inside Facebook, not opened from a friend's link. Without
                    // this, going to the app switcher and back on a profile made each of its
                    // reels count as "sent".
                    val t = SystemClock.uptimeMillis()
                    if (fbSentReel || fbLabels < 8) fbOtherSince = 0L
                    else if (fbOtherSince == 0L) fbOtherSince = t
                    else if (t - fbOtherSince > 3_000) fbSeenThisVisit = true
                }
            }
            if (fbSuspicious && facebookFeedEscaped(root)) return
            if (fbFeedSeen) {
                // A feed stays covered even when it could not be scrolled back to the top.
                coverFacebookFeed(root)
                return
            }
            if (holdingOptimistic()) return // reopening: not drawn yet
            setCovers(emptyMap(), 0)
            return
        }
        if (smallMode) {
            note("fb small window, tabs showing")
            closeSmall(FB)
            return
        }
        val sel = tabs.entries.firstOrNull { selected(it.value) }?.key
        fbTabsSeen = true
        fbSeenThisVisit = true
        fbPrevSel = sel
        fbScrolled = false
        fbSuspicious = false
        fbRecoverDone = false
        fbRecoverTries = 0
        fbFeedSeen = false
        fbKind = null
        note("fb tabs=" + tabs.keys.joinToString("|") { if (it == sel) "$it*" else it })

        val wanted = HashMap<String, Rect>()
        for ((name, node) in tabs) {
            // Home is hidden with the rest: there is no Home page any more (see below).
            if (name in FB_HIDDEN_TABS || name == "home") coverRect(node)?.let { wanted["fb:tab:$name"] = it }
        }
        if (sel == "home") {
            val rects = tabs.values.mapNotNull { coverRect(it) }
            val rootRect = Rect()
            root.getBoundsInScreen(rootRect)
            if (rects.isNotEmpty() && rootRect.height() > 0) {
                val barTop = rects.minOf { it.top }
                val barBottom = rects.maxOf { it.bottom }
                val content = if (barBottom < rootRect.centerY()) {
                    Rect(rootRect.left, barBottom, rootRect.right, rootRect.bottom) // tab bar at the top
                } else {
                    // Tab bar at the bottom: cover from right under the header (logo, search).
                    val top = facebookHeaderBottom(root)
                        ?: (statusBarHeight() + (48 * resources.displayMetrics.density).toInt())
                    Rect(rootRect.left, top, rootRect.right, barTop)
                }
                if (content.height() > 100) wanted["fb:feed_content"] = content
            }
        }
        val keptTab = tabs.entries.firstOrNull { it.key !in FB_HIDDEN_TABS && it.key != "home" && it.key != sel }?.value
        setCovers(wanted, colorFor(FB, 0xFFFFFFFF.toInt(), coverRect(keptTab)))

        if (sel != null && sel in FB_HIDDEN_TABS) {
            act(FB, "fb:$sel->away") {
                val target = tabs["notifications"] ?: tabs["friends"] ?: tabs["menu"]
                if (target != null && click(target)) "tapped another tab" else back()
            }
            return
        }

        // No Home page, as on Instagram: Facebook opens on it and is moved on to
        // Notifications, with the feed covered meanwhile. Arriving on it by Back from
        // another tab means leaving, so Back is pressed once more.
        val nowFb = SystemClock.uptimeMillis()
        if (sel != null && sel != "home") fbOtherTabAt = nowFb
        if (sel == "home") {
            val target = tabs["notifications"] ?: tabs["friends"] ?: tabs["menu"]
            if (nowFb - fbOtherTabAt < TAB_BACK_MS) {
                act(FB, "fb:home(back)->leave") { back() }
            } else if (target != null) {
                act(FB, "fb:home->notifications") { if (click(target)) "tapped another tab" else "tap failed" }
            }
        }
    }

    // What happened in Facebook since its tabs were last seen.
    private var fbTabsSeen = false
    private var fbSeenThisVisit = false
    private var fbSentReel = false
    /** Since when one of Facebook's ordinary pages is showing, and how much was on it. */
    private var fbOtherSince = 0L
    private var fbLabels = 0
    private var fbPrevSel: String? = null
    /** When a tab other than Home was last seen selected. */
    private var fbOtherTabAt = 0L
    private var fbScrolled = false
    private var fbSuspicious = false
    /** Recovery already ran (or was ruled out) on this visit; don't start it again. */
    private var fbRecoverDone = false
    private var fbScrollSource: AccessibilityNodeInfo? = null
    private var fbRecoverAt = 0L
    private var fbRecoverTries = 0
    /** The user tapped, scrolled or changed screen in Facebook since its screen was last read. */
    private var fbDirty = true
    private var fbReadAt = 0L
    private var fbKind: String? = null
    private var fbFeedSeen = false
    /** Facebook's Home tab as last found in the screen, visible or not. */
    private var fbHomeTab: AccessibilityNodeInfo? = null

    /**
     * What kind of tab-less Facebook screen this is: "reel" (the full-screen video player),
     * "story", "feed" (a list of posts with no way back, i.e. Home scrolled far enough to hide
     * its bars) or "other" (search, a profile, a post, a chat...).
     *
     * Facebook has no view ids and draws most of its screen itself, so the only way to tell is
     * to walk the screen and read what its controls call themselves. That walk is not cheap,
     * so it runs when the user has done something, and otherwise at most every 1.5 s; in
     * between the last answer stands.
     */
    private fun facebookScreen(root: AccessibilityNodeInfo, tabsInTree: Int): String? {
        val now = SystemClock.uptimeMillis()
        val since = now - fbReadAt
        if (fbKind != null && !(since > 1_500 || fbDirty && since > 400)) return fbKind
        fbReadAt = now
        fbDirty = false
        val read = readScreen(root, 350)
        val labels = read.labels
        fbLabels = labels.size
        // What a post in a feed carries, as seen on a real device: a "React" button, a
        // "Comment, 3 comments" button, "Hide post" / "Hide ad", a "Reel" tile, the composer.
        val postMarkers = labels.count {
            it == "react" || it.startsWith("comment, ") || it == "hide post" || it == "hide ad" || it == "reel" ||
                it.startsWith("like button") || it.startsWith("what's on your mind")
        }
        // Things only the Home feed has, whichever tab was last seen: the row of stories, ads,
        // and reel tiles. (The composer is not one of them; a profile has it too.)
        val homeOnly = labels.any { it.contains("'s story") || it == "hide ad" || it == "reel" || it == "create story" }
        val replyBox = labels.any { it.startsWith("send message") || it.startsWith("send a message") || it.startsWith("reply to") }
        val reactions = labels.count { it == "love" || it == "haha" || it == "wow" || it == "like" || it == "care" }
        // The feed's own full-height list. Asked for directly, so it does not depend on how far
        // into a long screen the walk above got.
        val hasList = byId(root, FB, "list")?.let { n ->
            val r = Rect()
            n.getBoundsInScreen(r)
            n.isScrollable && r.height() > resources.displayMetrics.heightPixels / 2
        } == true
        val prevHome = fbPrevSel == null || fbPrevSel == "home"
        val plain = !read.hasBack && !read.typing // not a page opened on purpose
        var kind = when {
            // The reel / video player's comment box.
            labels.any { it.startsWith("add a comment") } -> "reel"
            // The story viewer: its reply box, on a screen of its own (the main screen's tabs
            // are not in it at all) or next to its row of reactions. It has no close button.
            // A business page has a "Send message" button too: it has a way back and followers.
            replyBox && (tabsInTree == 0 || reactions >= 2) &&
                !(read.hasBack && labels.any { "follower" in it || it == "follow" || it == "following" }) -> "story"
            // The Home feed scrolled far enough to hide its bars: the main screen's tabs are
            // still there but not showing, and there is no back arrow. That alone is the
            // evidence. Requiring a post's buttons to be found as well let the feed through
            // whenever the walk did not reach them (a long screen, a row of reels).
            tabsInTree > 0 && plain && (homeOnly || prevHome && (postMarkers >= 1 || hasList)) -> "feed"
            // The same, should Facebook take the hidden tabs out of the screen altogether.
            tabsInTree == 0 && plain && hasList && prevHome && (homeOnly || postMarkers >= 1) -> "feed"
            else -> "other"
        }
        // Once it is a feed it stays one until something says otherwise. What is on screen
        // changes with every scroll; that must not be read as "no longer a feed".
        if (kind == "other" && fbKind == "feed" && plain && !replyBox && (tabsInTree > 0 || hasList)) kind = "feed"
        if (kind != fbKind) Diag.log("fb screen = $kind (tabsInTree=$tabsInTree posts=$postMarkers homeOnly=$homeOnly list=$hasList prev=$fbPrevSel reply=$replyBox reactions=$reactions back=${read.hasBack} typing=${read.typing})")
        if (kind == "other") dumpOnce(FB, read)
        fbKind = kind
        return kind
    }

    /**
     * Covers a scrolled feed completely. Its bars are hidden, so the usual cover (which leaves
     * room for the header and the tab bar) would leave strips of feed showing.
     */
    private fun coverFacebookFeed(root: AccessibilityNodeInfo) {
        val r = Rect()
        val list = byId(root, FB, "list")
        if (list != null) {
            list.getBoundsInScreen(r)
        } else {
            root.getBoundsInScreen(r)
            r.top = statusBarHeight()
        }
        if (r.height() > 100) setCovers(mapOf("fb:feed_full" to Rect(r)), barColors[FB] ?: 0xFFFFFFFF.toInt())
    }

    /**
     * The Home feed was scrolled before its cover was up, which hides Facebook's bars and with
     * them everything this service recognises. Keep the feed covered and scroll it back up
     * until the bars return. Pages opened on purpose (a back arrow, or typing) are left alone.
     * Returns true while it is handling the situation.
     */
    private fun facebookFeedEscaped(root: AccessibilityNodeInfo): Boolean {
        val typing = try { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) != null } catch (_: Exception) { false }
        if (typing || hasBack(root)) {
            // A page opened on purpose: stop, and do not start again on this visit.
            fbSuspicious = false
            fbRecoverDone = true
            return false
        }
        coverFacebookFeed(root)
        val now = SystemClock.uptimeMillis()
        // Quick tries first; if the bars still are not back, keep at it, but slowly. The feed
        // stays covered the whole time either way.
        if (now - fbRecoverAt >= (if (fbRecoverTries < 10) 300L else 1_500L)) {
            fbRecoverAt = now
            fbRecoverTries++
            // The feed's own list (its id is "list"); the first scrollable thing on the screen
            // is a sideways pager, which cannot scroll up.
            val list = byId(root, FB, "list")?.takeIf { it.isScrollable }
                ?: fbScrollSource?.takeIf { it.refresh() && it.isScrollable && !sideways(it) }
                ?: firstScrollable(root)
            var how = "scrolled list up"
            var ok = list?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) == true
            if (!ok || fbRecoverTries >= 4) {
                // Tapping Home while on Home jumps to the top and brings the bars back. The
                // tab is hidden, not gone, and can still be pressed.
                val home = fbHomeTab
                if (home != null && home.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    ok = true
                    how = "tapped hidden Home tab"
                }
            }
            if (fbRecoverTries == 1 || fbRecoverTries == 10 || !ok && fbRecoverTries < 10) {
                Diag.log("fb: feed scrolled past its bars -> $how (ok=$ok, try $fbRecoverTries)")
            }
            if (fbRecoverTries == 1) countBlock(FB)
        }
        handler.postDelayed({ scheduleCheck(urgent = true) }, 320)
        return true
    }

    private fun sideways(n: AccessibilityNodeInfo): Boolean {
        val c = n.className?.toString() ?: return false
        return "Horizontal" in c || "ViewPager" in c
    }

    /** A flat, bounded reading of a screen: what its visible controls call themselves. */
    private class ScreenRead(val labels: List<String>, val lines: List<String>, val hasBack: Boolean, val typing: Boolean)

    private fun readScreen(root: AccessibilityNodeInfo, maxNodes: Int): ScreenRead {
        val labels = ArrayList<String>()
        val lines = ArrayList<String>()
        var hasBack = false
        var typing = false
        val topLimit = resources.displayMetrics.heightPixels / 5
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        val r = Rect()
        var seen = 0
        while (queue.isNotEmpty() && seen < maxNodes) {
            val n = queue.removeFirst()
            seen++
            if (!n.isVisibleToUser) continue // nothing under an invisible node is on screen
            val label = (n.contentDescription ?: n.text)?.toString()?.trim().orEmpty()
            val id = n.viewIdResourceName?.substringAfter(":id/")
            if (label.isNotEmpty() && label.length <= 80) {
                val low = label.lowercase()
                labels.add(low)
                if (low == "back") {
                    n.getBoundsInScreen(r)
                    if (r.top < topLimit) hasBack = true
                }
            }
            if (n.isEditable && n.isFocused) typing = true
            if (lines.size < 45 && (id != null || label.isNotEmpty() || n.isClickable || n.isScrollable)) {
                n.getBoundsInScreen(r)
                // For the log: names of controls are kept, anything longer or not a control
                // is replaced by its length.
                val shown = when {
                    label.isEmpty() -> ""
                    (n.isClickable || n.isEditable) && label.length <= 28 -> "\"$label\""
                    else -> "<${label.length}>"
                }
                lines.add(
                    (n.className?.toString()?.substringAfterLast('.') ?: "?") + (if (id != null) "#$id" else "") +
                        (if (shown.isEmpty()) "" else " $shown") +
                        (if (n.isClickable) " C" else "") + (if (n.isScrollable) " R" else "") + (if (n.isEditable) " E" else "") +
                        " [${r.left},${r.top} ${r.right},${r.bottom}]",
                )
            }
            for (i in 0 until n.childCount) {
                val c = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
                queue.add(c)
            }
        }
        return ScreenRead(labels, lines, hasBack, typing)
    }

    private val dumped = HashSet<Int>()
    private val dumpCount = HashMap<String, Int>()

    /**
     * Writes a screen this service did not recognise to the log, once per distinct screen and
     * only a few per app per run. Reading the log after reproducing a problem then shows what
     * that screen looks like from here, which is what a new rule is written from.
     */
    private fun dumpOnce(pkg: String, read: ScreenRead, limit: Int = 5) {
        val n = dumpCount[pkg] ?: 0
        if (n >= limit || read.lines.isEmpty()) return
        // The same screen with different text on it is still the same screen.
        val shape = (pkg + read.lines.joinToString("|") { it.substringBefore(" [").replace(Regex("<\\d+>"), "<n>") }).hashCode()
        if (!dumped.add(shape)) return
        dumpCount[pkg] = n + 1
        Diag.log("unrecognised $pkg screen #${n + 1} (${read.lines.size} items):")
        for (line in read.lines) Diag.log("  $line")
    }

    private fun firstScrollable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val minHeight = resources.displayMetrics.heightPixels / 3
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        val r = Rect()
        var seen = 0
        while (queue.isNotEmpty() && seen < 300) {
            val n = queue.removeFirst()
            seen++
            if (n.isScrollable && n.isVisibleToUser && !sideways(n)) {
                n.getBoundsInScreen(r)
                if (r.height() > minHeight) return n
            }
            for (i in 0 until n.childCount) {
                val c = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
                queue.add(c)
            }
        }
        return null
    }

    /** Bottom edge of Facebook's header buttons (search, messenger, create). */
    private fun facebookHeaderBottom(root: AccessibilityNodeInfo): Int? {
        val now = SystemClock.uptimeMillis()
        if (fbHeaderBottom > 0 && now - fbHeaderAt < 4_000) return fbHeaderBottom
        val screenH = resources.displayMetrics.heightPixels
        var best: Int? = null
        val r = Rect()
        for (word in FB_HEADER_WORDS) {
            val nodes = try { root.findAccessibilityNodeInfosByText(word) } catch (_: Exception) { null } ?: continue
            for (n in nodes) {
                if (!n.isVisibleToUser) continue
                if (n.contentDescription?.toString()?.startsWith(word, ignoreCase = true) != true) continue
                n.getBoundsInScreen(r)
                if (r.top < screenH / 5 && r.height() in 1 until screenH / 8) best = maxOf(best ?: 0, r.bottom)
            }
        }
        if (best != null) {
            fbHeaderBottom = best
            fbHeaderAt = now
        }
        return best
    }

    // ------------------------------------------------------------------ bar colour

    /**
     * The colour to paint covers for [pkg]. Apps pick their own light/dark theme, so the only
     * reliable source is the screen itself: now and then a screenshot is taken and the colour
     * is read from the edge of a tab that is not covered ([sampleFrom]).
     */
    private fun colorFor(pkg: String, fallback: Int, sampleFrom: Rect?): Int {
        val known = barColors[pkg]
        // A full cover lies over the very tab the colour is read from: the reading would be
        // of the cover itself.
        val fullCoverUp = covers.keys.any { it.endsWith("feed_full") }
        if (sampleFrom != null && Build.VERSION.SDK_INT >= 30 && !sampling && !fullCoverUp && !shadeMode && entryView == null) {
            val now = SystemClock.uptimeMillis()
            val fails = (sampleFails[pkg] ?: 0).coerceAtMost(9)
            val wait = if (known != null) 10 * 60_000L else (1_500L shl fails).coerceAtMost(10 * 60_000L)
            if (now - (lastSampleAt[pkg] ?: 0L) > wait) {
                lastSampleAt[pkg] = now
                sample(pkg, Rect(sampleFrom))
            }
        }
        return known ?: fallback
    }

    @androidx.annotation.RequiresApi(30)
    private fun sample(pkg: String, r: Rect) {
        sampling = true
        // The screenshot arrives a moment later. If the screen has moved on by then (a story
        // opening is black), the colour read would be of something else.
        val screenThen = lastSignature
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    sampling = false
                    val buffer = try { result.hardwareBuffer } catch (_: Throwable) { null } ?: return
                    try {
                        val hard = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                        val soft = hard?.copy(Bitmap.Config.ARGB_8888, false)
                        if (soft == null) {
                            Diag.log("colour sample: no bitmap (format=${buffer.format} ${buffer.width}x${buffer.height} wrapped=${hard != null})")
                            sampleFails[pkg] = (sampleFails[pkg] ?: 0) + 1
                        }
                        if (soft != null) {
                            // Points on the side edges of the tab: away from its icon in the
                            // middle and from the divider lines along its top and bottom.
                            val points = listOf(
                                r.left + 4 to r.centerY(), r.right - 4 to r.centerY(),
                                r.left + 4 to r.top + r.height() / 3, r.right - 4 to r.top + r.height() / 3,
                                r.left + 4 to r.bottom - r.height() / 3,
                            ).filter { (x, y) -> x in 0 until soft.width && y in 0 until soft.height }
                                .map { (x, y) -> soft.getPixel(x, y) or 0xFF000000.toInt() }
                            val best = points.groupingBy { it }.eachCount().maxByOrNull { it.value }
                            val stillThere = lastSignature == screenThen && currentPkg == pkg && !shadeMode && entryView == null && covers.keys.none { it.endsWith("feed_full") }
                            // Trust it only if nearly every point agrees and the screen is the
                            // one that was asked about.
                            val color = if (best != null && best.value >= 4 && stillThere) best.key else null
                            if (color == null && best != null) {
                                Diag.log("colour sample discarded (agree=${best.value}/${points.size} sameScreen=$stillThere)")
                            }
                            if (color == null) {
                                Diag.log("colour sample: no points inside ${soft.width}x${soft.height} for $r")
                                sampleFails[pkg] = (sampleFails[pkg] ?: 0) + 1
                            } else {
                                sampleFails[pkg] = 0
                            }
                            if (color != null && barColors[pkg] != color) {
                                barColors[pkg] = color
                                Diag.log("bar colour $pkg = #%06X".format(color and 0xFFFFFF))
                                scheduleCheck()
                            }
                            soft.recycle()
                        }
                        hard?.recycle()
                    } catch (e: Throwable) {
                        Diag.log("colour sample failed: $e")
                    } finally {
                        try { buffer.close() } catch (_: Throwable) {}
                    }
                }

                override fun onFailure(errorCode: Int) {
                    sampling = false
                    sampleFails[pkg] = (sampleFails[pkg] ?: 0) + 1
                    Diag.log("screenshot for colour failed: $errorCode")
                }
            })
        } catch (e: Throwable) {
            sampling = false
            Diag.log("screenshot for colour failed: $e")
        }
    }

    // ------------------------------------------------------------------ covers

    /**
     * A cover is a small opaque window drawn exactly over a button of the real app, in the
     * colour of its bar. The button looks gone and taps on it land on the cover.
     */
    private class Cover(val view: View, val rect: Rect)

    private val covers = HashMap<String, Cover>()
    private val wm by lazy { getSystemService(Context.WINDOW_SERVICE) as WindowManager }
    private var watching = false
    private var watchTicks = 0
    private var nullTicks = 0
    private val watchdog = object : Runnable {
        override fun run() {
            try {
                if (covers.isNotEmpty() || currentPkg != null) {
                    // One cheap question, which app is in front. It keeps a cover from going
                    // stale and notices a watched app being left for an app we get no events from.
                    val pkg = try { rootInActiveWindow?.packageName?.toString() } catch (_: Throwable) { null }
                    if (pkg == null) {
                        if (++nullTicks >= 3 && !holdingOptimistic()) leave()
                    } else {
                        nullTicks = 0
                        if (pkg != IG && pkg != YT && pkg != FB) {
                            // The shade in front is not "the app was left": check() looks at
                            // what is beneath it, and only leaves if that is not a watched app.
                            // (Leaving here took the covers down before the shade was dealt with.)
                            if (pkg == SYSTEM_UI) checkNow()
                            else if (!holdingOptimistic()) leave(pkg)
                        } else if (shadeMode || pkg != currentPkg || ++watchTicks % 4 == 0) {
                            // The full look at the screen is driven by the app's own events;
                            // this is only a safety net.
                            scheduleCheck()
                        }
                    }
                }
            } catch (e: Throwable) {
                Diag.log("watchdog failed: $e")
            }
            if (covers.isEmpty() && currentPkg == null) {
                watching = false
            } else {
                handler.postDelayed(this, if (covers.isEmpty()) WATCHDOG_IDLE_MS else WATCHDOG_MS)
            }
        }
    }

    private fun startWatchdog() {
        if (!watching) {
            watching = true
            handler.postDelayed(watchdog, WATCHDOG_MS)
        }
    }

    private fun coverParams(r: Rect, seeThrough: Boolean = false) = WindowManager.LayoutParams(
        r.width(), r.height(),
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        if (seeThrough) PixelFormat.TRANSLUCENT else PixelFormat.OPAQUE,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = r.left
        y = r.top
        if (Build.VERSION.SDK_INT >= 30) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
        } else if (Build.VERSION.SDK_INT >= 28) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun setCovers(wanted: Map<String, Rect>, color: Int) {
        // Covers are drawn above the notification shade, so with the shade down they would
        // hide it. The screen beneath is made safe by moving the app instead.
        if (shadeMode) return
        if (smallMode && wanted.isNotEmpty()) {
            closeSmall(currentPkg ?: return)
            return
        }
        liveWanted = wanted
        liveColor = color
        val shownFor = currentPkg
        if (shownFor != null && wanted.isNotEmpty()) {
            lastShown[shownFor] = Triple(HashMap(wanted), color, SystemClock.uptimeMillis())
            if (!holdingOptimistic()) saveTemplate(shownFor, wanted, color)
        }
        for ((key, r) in wanted) {
            val existing = covers[key]
            // A shield is see-through: the reel under it plays, but cannot be swiped or tapped.
            val shield = key.endsWith(":reel_shield")
            try {
                if (existing == null) {
                    val v = buildCover(key)
                    if (!shield) paintCover(v, color)
                    wm.addView(v, coverParams(r, shield))
                    covers[key] = Cover(v, Rect(r))
                    addedCover = true
                    Diag.log("cover + $key [${r.left},${r.top} ${r.right},${r.bottom}]")
                } else {
                    if (!shield) paintCover(existing.view, color)
                    if (existing.rect != r && !holdingOptimistic()) {
                        wm.updateViewLayout(existing.view, coverParams(r, shield))
                        existing.rect.set(r)
                    }
                }
            } catch (e: Exception) {
                Diag.log("cover $key failed: $e")
            }
        }
        // Old covers come down only after the new ones are up, so swapping one cover for
        // another never shows what is underneath.
        val it = covers.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.key !in wanted) {
                try { wm.removeViewImmediate(e.value.view) } catch (_: Exception) {}
                it.remove()
            }
        }
        if (covers.isNotEmpty()) startWatchdog()
        if (addedCover) {
            addedCover = false
            raiseEntry() // a window added later sits on top: put the opening pause back above it
        }
    }

    private var addedCover = false
    private var shieldBackAt = 0L

    // ------------------------------------------------------------------ the opening pause
    //
    // For the first seconds after one of the apps comes to the front, the whole screen is
    // covered. Everything this service does comes a moment after the app draws: reading the
    // screen, putting covers up, leaving the Home page, closing the shade. That moment was
    // enough to pull the shade or start a scroll. Under the pause the same work goes on, and
    // when it lifts the app is already where it is allowed to be. Asked for by the owner.

    private var entryView: TextView? = null
    private var entryPkg: String? = null
    private var entryUntil = 0L
    private var entryStarted = 0L
    /**
     * Apps that get the full pause the next time they are in front, however soon that is:
     * they were left for the home screen, the app switcher or another app, or their pause was
     * cut short. (Going to the app switcher and straight back used to skip the pause, and gave
     * a moment of Reels each time.)
     */
    private val pauseDue = HashSet<String>()
    private var awayUntil = 0L

    /**
     * For a while after an app was left: is it back? Its own events say so too, but a moment
     * later, and not at all while the pull-down panel is the window in use.
     */
    private val awayLook = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            if (currentPkg != null || now > awayUntil) return
            if (now >= holdOffUntil) {
                try {
                    val front = rootInActiveWindow?.packageName?.toString()
                    if (front == IG || front == YT || front == FB || (front == SYSTEM_UI && appUnderShade() != null)) {
                        checkNow()
                        if (NightBlock.isNight()) return // the night rule keeps its own watch
                    }
                } catch (e: Throwable) {
                    Diag.log("look after leaving failed: $e")
                }
            }
            if (currentPkg == null) handler.postDelayed(this, AWAY_LOOK_MS)
        }
    }

    private val systemLook = Runnable { scheduleCheck() }
    private var entryFromTap = false
    private val lastFront = HashMap<String, Long>()

    private val entryTick = object : Runnable {
        override fun run() {
            try {
                val v = entryView ?: return
                val now = SystemClock.uptimeMillis()
                if (now >= entryUntil) {
                    // Look first, lift after: whatever that look puts right happens unseen. If
                    // it had to act (still on a screen that is not allowed), stay a bit longer.
                    if (!entryShade && now - entryStarted < ENTRY_MAX_MS) {
                        checkNow()
                        if (entryView == null) return // dealt with (night, a small window)
                        if (now - lastActionAt < 900) entryUntil = maxOf(entryUntil, now + 700)
                    }
                    if (now >= entryUntil) {
                        dropEntry()
                        scheduleCheck(urgent = true)
                    } else {
                        handler.removeCallbacks(this)
                        handler.postDelayed(this, 250)
                    }
                    return
                }
                fitEntry()
                if (entryShade) {
                    // Sent home: the cover has done its job, and must not sit over the home screen.
                    val front = try { rootInActiveWindow?.packageName?.toString() } catch (_: Throwable) { null }
                    if (front != null && front != SYSTEM_UI && front != entryPkg) {
                        cutEntry()
                        return
                    }
                    v.text = entryText(now)
                    handler.postDelayed(this, 120)
                    return
                }
                // The app was not opened after all, or was left again: nothing to pause for.
                if (now - entryStarted > (if (entryFromTap) 3_200 else 1_500)) {
                    val front = try { rootInActiveWindow?.packageName?.toString() } catch (_: Throwable) { null }
                    if ((front != null && front != entryPkg && front != SYSTEM_UI) || keyguardUp()) {
                        cutEntry()
                        return
                    }
                }
                v.text = entryText(now)
                handler.postDelayed(this, 250)
            } catch (e: Throwable) {
                Diag.log("opening pause failed: $e")
                dropEntry()
            }
        }
    }

    private fun entryText(now: Long): String {
        if (entryShade) return "BackLife\n\nThe pull-down panel is off in this app"
        val left = ((entryUntil - now + 999) / 1000).coerceIn(1, ENTRY_MS / 1000)
        return "BackLife\n\nOpening in $left"
    }

    /** The pull-down panel showed over an app (see checkUnderShade): the screen is covered whole. */
    private var entryShade = false

    private fun holdForShade(pkg: String) {
        val now = SystemClock.uptimeMillis()
        if (entryView == null) {
            entryPkg = pkg
            entryStarted = now
            entryFromTap = false
            entryShade = true
            entryUntil = now + SHADE_HOLD_MS
            addEntryView()
            handler.removeCallbacks(entryTick)
            handler.postDelayed(entryTick, 250)
            Diag.log("pull-down panel over $pkg: screen covered")
        } else {
            // Already covered (the opening pause, or an earlier sighting): it lasts at least
            // until the panel has been gone for SHADE_HOLD_MS, and is dropped with it when the
            // home screen comes (the opening pause, which waited for the app, would not be).
            entryShade = true
            entryUntil = maxOf(entryUntil, now + SHADE_HOLD_MS)
        }
    }

    /** The pause ends before its time, because the app is not in front: it is still owed. */
    private fun cutEntry() {
        entryPkg?.let { pauseDue.add(it) }
        dropEntry()
    }

    /** [restart]: the app was left and is back, so a cover still up counts from the start. */
    private fun showEntry(pkg: String, fromTap: Boolean = false, restart: Boolean = false) {
        if (entryView != null && entryPkg == pkg) {
            if (!restart) return // already counting for this app
            val now = SystemClock.uptimeMillis()
            entryShade = false
            entryFromTap = fromTap
            entryStarted = now
            entryUntil = now + ENTRY_MS
            entryView?.text = entryText(now)
            handler.removeCallbacks(entryTick)
            handler.postDelayed(entryTick, 250)
            Diag.log("opening pause: $pkg is back, counting from the start")
            return
        }
        dropEntry()
        entryShade = false
        entryFromTap = fromTap
        val now = SystemClock.uptimeMillis()
        entryPkg = pkg
        entryStarted = now
        entryUntil = now + ENTRY_MS
        addEntryView()
        handler.removeCallbacks(entryTick)
        handler.postDelayed(entryTick, 250)
        Diag.log("opening pause: $pkg covered for ${ENTRY_MS / 1000} s")
    }

    /** The whole screen the way it is turned now, but for a strip at the very bottom: the gesture for the home screen starts there. */
    private fun entryArea(): Rect {
        val dm = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager)
            .getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(dm)
        return Rect(0, 0, dm.widthPixels, dm.heightPixels - (24 * dm.density).toInt())
    }

    private val entryRect = Rect()

    /** An app that opens sideways (a full-screen video) turns the screen under the cover. */
    private fun fitEntry() {
        val v = entryView ?: return
        try {
            val want = entryArea()
            if (want == entryRect) return
            wm.updateViewLayout(v, coverParams(want))
            entryRect.set(want)
        } catch (e: Throwable) {
            Diag.log("opening pause could not be refitted: $e")
        }
    }

    private fun addEntryView() {
        try {
            val full = entryArea()
            val dark = night()
            val v = TextView(this).apply {
                gravity = Gravity.CENTER
                textSize = 15f
                setLineSpacing(0f, 1.2f)
                setTextColor(if (dark) 0xFF8E9297.toInt() else 0xFF65676B.toInt())
                setBackgroundColor(if (dark) 0xFF0C0F14.toInt() else 0xFFFFFFFF.toInt())
                text = entryText(SystemClock.uptimeMillis())
                isClickable = true // swallows touches
            }
            wm.addView(v, coverParams(full))
            entryRect.set(full)
            val old = entryView
            entryView = v
            if (old != null) handler.postDelayed({ try { wm.removeViewImmediate(old) } catch (_: Throwable) {} }, 120)
        } catch (e: Throwable) {
            Diag.log("opening pause could not be shown: $e")
        }
    }

    /** Covers put up since sit above the pause; a fresh copy of it goes back on top. */
    private fun raiseEntry() {
        if (entryView != null && SystemClock.uptimeMillis() < entryUntil) addEntryView()
    }

    private fun dropEntry() {
        handler.removeCallbacks(entryTick)
        val v = entryView
        entryView = null
        entryPkg = null
        entryShade = false
        entryUntil = 0L
        if (v != null) try { wm.removeViewImmediate(v) } catch (_: Throwable) {}
    }

    /** What a big cover shows. */
    private class CoverSpec(
        val icon: Int,
        val title: String,
        val subtitle: String,
        val button: String? = null,
        /** One quiet line at the top instead of the full layout: for covers that can be short. */
        val compact: Boolean = false,
    )

    /**
     * Small covers are plain patches. Big ones are laid out like an empty page of the app:
     * an icon in a soft circle, a title, one quiet line, and for Instagram Home a button.
     */
    private fun buildCover(key: String): View {
        if (key.endsWith(":reel_shield")) {
            val d = resources.displayMetrics.density
            fun pill(label: String) = TextView(this@BlockerService).apply {
                text = label
                textSize = 14f
                setTextColor(0xFFFFFFFF.toInt())
                setPadding((16 * d).toInt(), (9 * d).toInt(), (16 * d).toInt(), (9 * d).toInt())
                background = GradientDrawable().apply {
                    cornerRadius = 18 * d
                    setColor(0xB3000000.toInt())
                }
            }
            val wrap = android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
            return android.widget.FrameLayout(this).apply {
                setBackgroundColor(0x00000000)
                isClickable = true // swallows every touch, so the reel cannot be swiped on to others
                // The cover also swallows the edge swipe this phone uses for Back, which left no
                // way out (seen on the device). So it carries its own Back button.
                addView(
                    pill("\u2039  Back").apply {
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setOnClickListener {
                            try {
                                val t = SystemClock.uptimeMillis()
                                if (t - shieldBackAt > 700) { // a double tap is still one Back
                                    shieldBackAt = t
                                    if (key.startsWith("fb:")) {
                                        // That was the reel that was sent. The next one is not.
                                        fbSentReel = false
                                        fbSeenThisVisit = true
                                        fbKind = null
                                        lastActionAt = t + 400 // and no second Back while this one closes it
                                    }
                                    Diag.log("sent reel: Back pressed -> " + back())
                                }
                            } catch (e: Throwable) {
                                Diag.log("back failed: $e")
                            }
                        }
                    },
                    android.widget.FrameLayout.LayoutParams(wrap, wrap, Gravity.TOP or Gravity.START).apply {
                        topMargin = (10 * d).toInt()
                        leftMargin = (12 * d).toInt()
                    },
                )
                addView(
                    pill("Sent to you").apply { textSize = 12f },
                    android.widget.FrameLayout.LayoutParams(wrap, wrap, Gravity.TOP or Gravity.END).apply {
                        topMargin = (12 * d).toInt()
                        rightMargin = (12 * d).toInt()
                    },
                )
            }
        }
        if (key == "ig:feed_tab") {
            return ImageView(this).apply {
                setImageDrawable(ContextCompat.getDrawable(this@BlockerService, R.drawable.ic_cover_heart)?.mutate())
                scaleType = ImageView.ScaleType.CENTER
                contentDescription = "Notifications"
                setOnClickListener {
                    try { instagramHeart() } catch (e: Throwable) { Diag.log("heart failed: $e") }
                }
            }
        }
        val spec = COVER_SPECS[key] ?: return View(this)
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val wrap = LinearLayout.LayoutParams.WRAP_CONTENT
        if (spec.compact) {
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
                setPadding(dp(24), dp(18), dp(24), 0)
                addView(TextView(this@BlockerService).apply {
                    tag = "label"
                    text = spec.title
                    gravity = Gravity.CENTER
                    textSize = 13f
                })
            }
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), 0, dp(32), dp(24))
        }
        if (spec.icon != 0) {
            box.addView(
                ImageView(this).apply {
                    tag = "icon"
                    setImageDrawable(ContextCompat.getDrawable(this@BlockerService, spec.icon)?.mutate())
                    setPadding(dp(22), dp(22), dp(22), dp(22))
                },
                LinearLayout.LayoutParams(dp(80), dp(80)),
            )
        }
        box.addView(
            TextView(this).apply {
                tag = "title"
                text = spec.title
                gravity = Gravity.CENTER
                textSize = 19f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            },
            LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = if (spec.icon != 0) dp(20) else 0 },
        )
        if (spec.subtitle.isNotEmpty()) {
            box.addView(
                TextView(this).apply {
                    tag = "label"
                    text = spec.subtitle
                    gravity = Gravity.CENTER
                    textSize = 14f
                    setLineSpacing(0f, 1.25f)
                },
                LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(6) },
            )
        }
        if (spec.button != null) {
            val button = TextView(this).apply {
                tag = "button"
                text = spec.button
                textSize = 15f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(0xFFFFFFFF.toInt())
                setPadding(dp(18), dp(11), dp(22), dp(11))
                val forYouTube = key.startsWith("yt:")
                if (forYouTube) {
                    setPadding(dp(22), dp(11), dp(22), dp(11))
                } else {
                    compoundDrawablePadding = dp(8)
                    val heart = ContextCompat.getDrawable(this@BlockerService, R.drawable.ic_cover_heart)?.mutate()
                    heart?.setTint(0xFFFFFFFF.toInt())
                    heart?.setBounds(0, 0, dp(20), dp(20))
                    setCompoundDrawablesRelative(heart, null, null, null)
                }
                background = GradientDrawable().apply {
                    cornerRadius = (if (forYouTube) 18 else 10) * d
                    // Instagram's own button blue; a quiet grey on YouTube.
                    setColor(if (forYouTube) 0xFF3F3F3F.toInt() else 0xFF0095F6.toInt())
                }
                setOnClickListener {
                    try {
                        if (forYouTube) youtubeReplay() else openInstagramNotifications(true)
                    } catch (e: Throwable) {
                        Diag.log("cover button failed: $e")
                    }
                }
            }
            box.addView(button, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(24) })
        }
        return box
    }

    /**
     * Paints a cover in the app's own colour and tints its contents from that colour, so in
     * light and dark themes alike it reads as a page of the app rather than a block over it.
     */
    private fun paintCover(v: View, color: Int) {
        if (v.tag == color) return
        v.tag = color
        v.setBackgroundColor(color)
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        val light = (r * 299 + g * 587 + b * 114) / 1000 > 140
        if (v is ImageView) { // the heart in the tab bar: drawn like the app's own tab icons
            v.drawable?.setTint(if (light) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
            return
        }
        if (v !is LinearLayout) return
        for (i in 0 until v.childCount) {
            val child = v.getChildAt(i)
            when (child.tag) {
                "icon" -> (child as? ImageView)?.let {
                    it.drawable?.setTint(if (light) 0xFF65676B.toInt() else 0xFFB0B3B8.toInt())
                    it.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (light) 0x0F000000 else 0x1AFFFFFF)
                    }
                }
                "title" -> (child as? TextView)?.setTextColor(if (light) 0xFF1C1E21.toInt() else 0xFFF2F3F5.toInt())
                "label" -> (child as? TextView)?.setTextColor(if (light) 0xFF65676B.toInt() else 0xFF8E9297.toInt())
            }
        }
    }

    // ---- saved home-screen covers, kept across restarts of this service

    private val templateCache = HashMap<String, String>()

    /** Remember what an app's home screen needs covered, once it is seen at full size. */
    private fun saveTemplate(pkg: String, wanted: Map<String, Rect>, color: Int) {
        val w = resources.displayMetrics.widthPixels
        // For YouTube only the tab patches: the cover over a video's suggestions belongs to
        // the watch page and must not be put up when the app opens.
        val wanted = if (pkg == YT) wanted.filterKeys { it.startsWith("yt:tab") } else wanted
        val isHome = when (pkg) {
            YT -> wanted.values.any { it.left == 0 }
            else -> wanted.entries.any { it.key.endsWith("feed_content") && it.value.left == 0 && it.value.right == w }
        }
        if (!isHome) return
        val text = wanted.entries.joinToString(";") { (k, r) -> "$k=${r.left},${r.top},${r.right},${r.bottom}" } + "|" + color
        if (templateCache[pkg] == text) return
        templateCache[pkg] = text
        try { Prefs.sp.edit().putString("tpl:$pkg", text).apply() } catch (_: Exception) {}
    }

    private fun loadTemplate(pkg: String): Pair<Map<String, Rect>, Int>? = try {
        val text = templateCache[pkg] ?: Prefs.sp.getString("tpl:$pkg", null)?.also { templateCache[pkg] = it }
        if (text == null) null else {
            val (body, color) = text.split("|")
            val map = HashMap<String, Rect>()
            for (part in body.split(";")) {
                val (k, v) = part.split("=")
                val n = v.split(",").map { it.toInt() }
                map[k] = Rect(n[0], n[1], n[2], n[3])
            }
            if (map.isEmpty()) null else map to color.toInt()
        }
    } catch (_: Exception) {
        null
    }

    private fun clearCovers() {
        if (covers.isEmpty()) return
        for (c in covers.values) {
            try { wm.removeViewImmediate(c.view) } catch (_: Exception) {}
        }
        covers.clear()
        Diag.log("covers cleared")
    }

    /** Screen bounds of a button, or null when it is not a sane, visible bar button. */
    private fun coverRect(n: AccessibilityNodeInfo?): Rect? {
        if (n == null || !n.isVisibleToUser) return null
        val r = Rect()
        n.getBoundsInScreen(r)
        val screenH = resources.displayMetrics.heightPixels
        if (r.width() <= 0 || r.height() <= 0 || r.height() > screenH / 4) return null
        return r
    }

    private fun night(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private var smallSince = 0L
    private var smallSeenAt = 0L
    /** The watched app in front has been in a small window long enough to be sure. */
    private var smallMode = false
    private var lastToastAt = 0L

    /**
     * Is this app's window anything other than the whole screen? Seen on the device: a
     * floating window reports its contents unscaled, 1080 wide, starting at the window's
     * left edge, so it sticks out past the right of the screen. A split screen or a properly
     * scaled window is simply smaller. Turned sideways the screen is still "full", so the
     * comparison goes by the shape of the window itself.
     */
    private fun smallWindow(root: AccessibilityNodeInfo): Boolean {
        val r = Rect()
        root.getBoundsInScreen(r)
        return isSmallRect(r)
    }

    private fun isSmallRect(r: Rect): Boolean {
        if (r.width() <= 0 || r.height() <= 0) return false
        val a: Int
        val b: Int
        if (Build.VERSION.SDK_INT >= 30) {
            val m = wm.maximumWindowMetrics.bounds
            a = m.width(); b = m.height()
        } else {
            val p = android.graphics.Point()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealSize(p)
            a = p.x; b = p.y
        }
        if (a <= 0 || b <= 0) return false
        val upright = r.width() <= r.height()
        val fullW = if (upright) minOf(a, b) else maxOf(a, b)
        val fullH = if (upright) maxOf(a, b) else minOf(a, b)
        val slack = (12 * resources.displayMetrics.density).toInt()
        return r.width().toLong() * r.height() * 100 < fullW.toLong() * fullH * 80 ||
            r.left < -slack || r.top < -slack || r.right > fullW + slack || r.bottom > fullH + slack
    }

    // ------------------------------------------------------------------ the notification shade
    //
    // Pulling the notification shade or quick settings down makes it the window in use, while
    // the app underneath stays on screen, dimmed but still playing. Every rule in this class
    // looks at the window in use, so for as long as the shade was down the app went unchecked,
    // and its covers (which sit above the shade and would hide it) were taken away. Seen on
    // the device: open the app, pull the shade half way, and the Home feed and its reels are
    // there to watch.
    //
    // So while the shade is in front, the watched app beneath it is found in the list of
    // windows and the same rules are applied to it, without covers. A screen that has to be
    // left is left by tapping, or by Home when only Back would be needed (Back folds the shade).

    private var shadeMode = false
    private var shadeMisses = 0
    private var shadeLookAt = 0L
    private var guardView: View? = null

    /**
     * An invisible strip over the status bar that swallows touches. The shade is pulled by a
     * swipe that starts on the status bar; covers sit above the status bar, so a touch that
     * lands on this strip never reaches it and the shade does not start to open at all.
     * Closing it after it opens (below) remains as the second line.
     * Only upright: sideways, a full-screen video has its own controls along the top.
     */
    private fun showShadeGuard() {
        if (guardView != null) return
        try {
            val dm = resources.displayMetrics
            val h = statusBarHeight() + (4 * dm.density).toInt()
            val v = View(this).apply {
                setBackgroundColor(0x00000000)
                isClickable = true
            }
            wm.addView(v, coverParams(Rect(0, 0, minOf(dm.widthPixels, dm.heightPixels), h), seeThrough = true))
            guardView = v
            Diag.log("shade guard: strip over the status bar is up (height $h)")
        } catch (e: Throwable) {
            Diag.log("shade guard failed: $e")
        }
    }

    private fun dropShadeGuard() {
        val v = guardView ?: return
        guardView = null
        try { wm.removeViewImmediate(v) } catch (_: Throwable) {}
    }

    /** One pending look at the shade at a time: every look asks for the next one. */
    private val shadeLook = Runnable { try { checkNow() } catch (e: Throwable) { Diag.log("shade look failed: $e") } }

    private fun shadeAgain(delay: Long) {
        handler.removeCallbacks(shadeLook)
        handler.postDelayed(shadeLook, delay)
    }

    private var shadeTries = 0
    private var shadeTryAt = 0L
    private var shadeTitle = ""

    /**
     * Is the phone showing the lock screen, or off? Then there is nothing to look at. Also true
     * for a moment after it was (the system's windows are still settling after an unlock).
     */
    private fun keyguardUp(): Boolean = try {
        val now = SystemClock.uptimeMillis()
        val km = getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
        val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        val up = km.isKeyguardLocked || !pm.isInteractive
        if (up) keyguardAt = now
        up || now - keyguardAt < 800
    } catch (_: Throwable) {
        true
    }

    private var keyguardAt = 0L
    private var otherAt = 0L
    private var otherUntil = 0L

    /**
     * Is the system window in use something other than the pull-down panel: the power menu,
     * the volume panel, a screenshot, a fingerprint prompt, a floating bubble? Those are left
     * alone (no cover, no Home). Decided by the window's own title, once per sighting; the
     * title is in the log ("shade over ...") so a panel mistaken for one of these shows.
     */
    private fun otherSystemWindow(now: Long): Boolean {
        if (shadeMode) return false // already decided: it is the panel
        if (now < otherUntil) return true
        if (now - otherAt < 150) return false
        otherAt = now
        val title = try { windows?.firstOrNull { it.isActive }?.title?.toString() } catch (_: Throwable) { null } ?: return false
        val t = title.lowercase()
        val other = listOf("global", "power", "volume", "screenshot", "screen shot", "biometric", "fingerprint", "bubble", "pip",
            "keyguard", "lockscreen", "assist", "toast", "recents").any { it in t }
        if (other) {
            otherUntil = now + 800
            if (title != lastOtherTitle) {
                lastOtherTitle = title
                Diag.log("system window \"$title\" is in use over the app: left alone")
            }
        }
        return other
    }

    private var lastOtherTitle = ""

    /** The watched app on screen under the shade, with its window's root, or null. */
    private fun appUnderShade(): Pair<String, AccessibilityNodeInfo>? {
        if (keyguardUp()) return null
        val list = try { windows } catch (_: Throwable) { null } ?: return null
        var top: AccessibilityWindowInfo? = null
        for (w in list) {
            try {
                if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val r = Rect()
                w.getBoundsInScreen(r)
                if (isSmallRect(r)) continue // floating windows have their own rule
                if (top == null || w.layer > top.layer) top = w
            } catch (_: Throwable) {
            }
        }
        val root = try { top?.root } catch (_: Throwable) { null } ?: return null
        val p = root.packageName?.toString()
        return if (p == IG || p == YT || p == FB) p to root else null
    }

    private fun checkUnderShade(pkg: String, app: AccessibilityNodeInfo) {
        val now = SystemClock.uptimeMillis()
        if (!shadeMode) {
            shadeMode = true
            shadeTries = 0
            shadeTitle = try { windows?.firstOrNull { it.isActive }?.title?.toString() } catch (_: Throwable) { null } ?: ""
            Diag.log("shade over $pkg (window \"$shadeTitle\"): screen covered, app to be sent home")
        }
        currentPkg = pkg
        startWatchdog()
        // A system window that Home does not dismiss: after fifteen tries the cover is let go
        // (it may be something that needs answering), and Home is pressed only now and then.
        // Not never: giving up altogether left the app open beneath for as long as one liked.
        if (shadeTries > 15) {
            if (now - shadeTryAt > 3_000) {
                shadeTryAt = now
                performGlobalAction(GLOBAL_ACTION_HOME)
            }
            shadeAgain(500)
            return
        }
        // Cover first, then deal with it. The cover does not depend on anything being read.
        holdForShade(pkg)
        // The panel is not allowed over these apps, by day or at night. What went wrong before:
        // every attempt to let the panel stay (covers under it, covers around it), or to fold
        // it and stay in the app, left the checking in a state where the app beneath was not
        // looked at and not covered, for many seconds (seen on the owner's recording: Reels
        // and Shorts played and scrolled). Home folds every panel AND leaves the app, so there
        // is nothing left to look at. The owner said that is fine: "I just close the app, then
        // use it easily".
        val gap = if (shadeTries < 8) SHADE_TRY_MS else 700L
        if (now - shadeTryAt >= gap) {
            shadeTryAt = now
            shadeTries++
            if (shadeTries == 1 && !NightBlock.isNight() && Build.VERSION.SDK_INT >= 31) {
                // One polite try first, which on some phones folds the panel and keeps the
                // owner in the app. The next look, a fraction of a second later, is Home.
                val ok = performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
                Diag.log("shade: asked it to fold ($ok)")
            } else {
                // The opening's grace periods would make the home screen's arrival look like part
                // of the opening ("ignored") and keep the app's covers on it: end them.
                graceUntil = 0L
                optimisticUntil = 0L
                val ok = performGlobalAction(GLOBAL_ACTION_HOME)
                if (shadeTries <= 3 || shadeTries % 8 == 0) Diag.log("shade: attempt $shadeTries -> home ($ok)")
                toastOnce(if (NightBlock.isNight()) "Closed until ${NightBlock.ENDS}" else "BackLife: no pull-down panel inside this app")
            }
        }
        shadeAgain(SHADE_TRY_MS + 15)
    }

    // ---- a watched app floating while something else is in front
    //
    // The service reads only the window in use, so a floating YouTube that is not being
    // touched went unseen and kept playing with its suggestions showing. The list of windows
    // on screen does include it. It cannot be closed from here (Back goes to the window in
    // use), so it is covered and its sound paused. The cover lets touches through: touching
    // the window puts it in use, and the small-window rule then closes it.

    private var floatView: TextView? = null
    private val floatRect = Rect()
    private var floatPkg: String? = null
    private var floatSince = 0L
    private var floatSeenAt = 0L
    private var floatScanAt = 0L
    private var floatTicking = false
    private var floatPauses = 0
    private var floatPip = false
    private var pipLogged = false
    private var lastPauseAt = 0L

    private val floatTick = object : Runnable {
        override fun run() {
            floatTicking = false
            try {
                scanFloat(try { rootInActiveWindow?.packageName?.toString() } catch (_: Throwable) { null })
            } catch (e: Throwable) {
                Diag.log("float tick failed: $e")
                dropFloat()
            }
        }
    }

    /** A watched app other than the one in [front] showing in a small window. */
    private fun findFloat(front: String?): Pair<String, Rect>? {
        val list = try { windows } catch (_: Throwable) { null } ?: return null
        for (w in list) {
            try {
                if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION || w.isActive) continue
                val r = Rect()
                w.getBoundsInScreen(r)
                if (!isSmallRect(r)) continue
                // Picture-in-picture counts too. It was let through at first ("one video,
                // nothing to pick from"), and turned out to be where a video that had been
                // closed for its topic went on playing, over the home screen.
                val pip = w.isInPictureInPictureMode
                var p = w.root?.packageName?.toString()
                if (p == null && pip) {
                    // A picture-in-picture window may not let itself be read; go by its name.
                    val title = w.title?.toString()?.lowercase() ?: ""
                    p = when {
                        "youtube" in title -> YT
                        "instagram" in title -> IG
                        "facebook" in title -> FB
                        else -> null
                    }
                    if (!pipLogged) {
                        pipLogged = true
                        Diag.log("pip window: unreadable, title=\"$title\" [${r.left},${r.top} ${r.right},${r.bottom}]")
                    }
                }
                if (p == null || p == front) continue // (front: a pop-up of the app in use, not a floating app)
                if (p == IG || p == YT || p == FB || p in OTHER_CLIENTS || NightBlock.isNight() && p in browserApps ||
                    AdultLock.isOn() && p in bypassApps
                ) {
                    floatPip = pip
                    return p to r
                }
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun scanFloat(front: String?) {
        val now = SystemClock.uptimeMillis()
        floatScanAt = now
        val found = if (now < holdOffUntil || now < graceUntil) null else findFloat(front)
        if (found == null) {
            if (floatView != null || floatSince != 0L) dropFloat()
            return
        }
        // An app on its way out is a small window for a moment too. Only one that stays counts.
        if (floatSince == 0L || found.first != floatPkg || now - floatSeenAt > 2_000) {
            floatSince = now
            floatPkg = found.first
            floatPauses = 0
        }
        floatSeenAt = now
        if (front == SYSTEM_UI) {
            // The notification shade is down. A cover would sit on top of the notifications.
            hideFloat()
        } else if (now - floatSince >= FLOAT_MS) {
            showFloat(found.first, found.second)
            // A picture-in-picture window has its own play button and never becomes the
            // window in use, so it is paused for as long as it keeps starting again.
            pauseMedia(always = floatPip)
        }
        if (!floatTicking) {
            floatTicking = true
            handler.postDelayed(floatTick, FLOAT_SCAN_MS)
        }
    }

    private fun showFloat(pkg: String, r: Rect) {
        val dm = resources.displayMetrics
        // May be reported at full size and only shifted (see smallWindow): keep to the screen.
        val box = Rect(r)
        val screen = if (Build.VERSION.SDK_INT >= 30) Rect(wm.maximumWindowMetrics.bounds) else Rect(0, 0, dm.widthPixels, dm.heightPixels)
        if (!box.intersect(screen) || box.width() < 50 || box.height() < 50) return
        val params = coverParams(box).apply { flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE }
        try {
            val v = floatView
            if (v == null) {
                val made = TextView(this).apply {
                    text = "Not available in a small window.\nTouch it to close."
                    gravity = Gravity.CENTER
                    textSize = 14f
                    setTextColor(0xFFB0B3B8.toInt())
                    setBackgroundColor(0xFF0F0F0F.toInt())
                    val pad = (16 * dm.density).toInt()
                    setPadding(pad, pad, pad, pad)
                }
                wm.addView(made, params)
                floatView = made
                floatRect.set(box)
                Diag.log("float: $pkg window [${r.left},${r.top} ${r.right},${r.bottom}] covered")
            } else if (floatRect != box) {
                wm.updateViewLayout(v, params)
                floatRect.set(box)
            }
        } catch (e: Throwable) {
            Diag.log("float cover failed: $e")
        }
    }

    private fun hideFloat() {
        val v = floatView ?: return
        floatView = null
        try { wm.removeViewImmediate(v) } catch (_: Throwable) {}
        Diag.log("float: cover removed")
    }

    private fun dropFloat() {
        floatSince = 0L
        floatPkg = null
        floatPauses = 0
        hideFloat()
    }

    private fun pressPause() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
        } catch (e: Throwable) {
            Diag.log("pause failed: $e")
        }
    }

    /** Asks whatever is playing to pause, the way a headset button would. */
    private fun pauseMedia(always: Boolean = false) {
        // Twice at most for one floating window: the pause goes to whatever is playing, and
        // that must not keep stopping someone's music while a silent window sits there.
        val now = SystemClock.uptimeMillis()
        if (!always && floatPauses >= 2) return
        if (now - lastPauseAt < (if (always) 2_000 else 5_000)) return
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (!am.isMusicActive) return
            lastPauseAt = now
            floatPauses++
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
            Diag.log("float: asked the player to pause")
        } catch (e: Throwable) {
            Diag.log("pause failed: $e")
        }
    }

    /**
     * In a small window: this screen has something that would be covered at full size, and
     * covers cannot be placed, so the app is closed instead, one Back at a time.
     */
    private fun closeSmall(pkg: String) {
        if (covers.isNotEmpty()) clearCovers()
        liveWanted = emptyMap()
        act(pkg, "small-window") {
            toastOnce("BackLife: not available in a small window")
            back()
        }
    }

    private fun toastOnce(text: String) {
        val now = SystemClock.uptimeMillis()
        if (now - lastToastAt < 4_000) return
        lastToastAt = now
        try { Toast.makeText(this, text, Toast.LENGTH_SHORT).show() } catch (_: Throwable) {}
    }

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else (24 * resources.displayMetrics.density).toInt()
    }

    /**
     * The area between a screen's top bar and the bottom tab bar. [anchor] is something in the
     * top bar (the bar itself, or the search box); without one a standard bar height is assumed.
     */
    private fun contentRect(anchor: AccessibilityNodeInfo?, tabBarTop: Int?): Rect? {
        tabBarTop ?: return null
        val dm = resources.displayMetrics
        val standardTop = statusBarHeight() + (56 * dm.density).toInt()
        var top = standardTop
        if (anchor != null) {
            val r = Rect()
            anchor.getBoundsInScreen(r)
            // Only trust an anchor that really sits in the top part of the screen.
            if (r.bottom > 0 && r.bottom < dm.heightPixels * 3 / 10) top = r.bottom + (6 * dm.density).toInt()
        }
        if (tabBarTop - top < 100) return null
        return Rect(0, top, dm.widthPixels, tabBarTop)
    }

    /** A back arrow in the top bar: this is a page opened on top of a tab, not the tab itself. */
    private fun hasBack(root: AccessibilityNodeInfo): Boolean {
        if (byId(root, IG, "action_bar_button_back") != null) return true
        val limit = resources.displayMetrics.heightPixels / 5
        return try {
            root.findAccessibilityNodeInfosByText("Back")?.any { n ->
                if (!n.isVisibleToUser || !n.contentDescription?.toString().equals("Back", ignoreCase = true)) {
                    false
                } else {
                    val r = Rect()
                    n.getBoundsInScreen(r)
                    r.top < limit
                }
            } == true
        } catch (_: Exception) {
            false
        }
    }

    /** A text input in the top quarter of the screen (the search box). */
    private fun editNearTop(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val limit = resources.displayMetrics.heightPixels / 4
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var seen = 0
        val r = Rect()
        while (queue.isNotEmpty() && seen < 300) {
            val n = queue.removeFirst()
            seen++
            if (n.isVisibleToUser && n.className?.toString()?.endsWith("EditText") == true) {
                n.getBoundsInScreen(r)
                if (r.top < limit) return n
            }
            for (i in 0 until n.childCount) {
                val c = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
                queue.add(c)
            }
        }
        return null
    }

    private fun hasRealText(n: AccessibilityNodeInfo): Boolean =
        !n.text.isNullOrEmpty() && !n.isShowingHintText

    // ------------------------------------------------------------------ Instagram

    private fun checkInstagram(root: AccessibilityNodeInfo) {
        val feed = byId(root, IG, "feed_tab")
        val clips = byId(root, IG, "clips_tab")
        val search = byId(root, IG, "search_tab")
        val direct = byId(root, IG, "direct_tab")
        val profile = byId(root, IG, "profile_tab")

        val sel = when {
            feed != null && selected(feed) -> "feed"
            clips != null && selected(clips) -> "clips"
            search != null && selected(search) -> "search"
            direct != null && selected(direct) -> "direct"
            profile != null && selected(profile) -> "profile"
            else -> "none"
        }
        // The full-screen reel player. Its pager id is unmistakable; the looser ids also occur
        // inside feeds, so they only count where there is no feed (a chat, or no tab bar).
        val viewer = byId(root, IG, "clips_viewer_view_pager")
            ?: if (sel == "none" || sel == "direct") REEL_PLAYER_IDS.firstNotNullOfOrNull { byId(root, IG, it) } else null
        if (holdingOptimistic() && viewer == null && listOf(feed, clips, search, direct, profile).all { it == null } &&
            byId(root, IG, "row_thread_composer_edittext") == null
        ) {
            return // reopening: not drawn yet (an open chat is recognised by its message box)
        }
        // A reel opened straight from a chat is one a friend sent: it may play, under a shield
        // that swallows touches, so it cannot be swiped on to the endless ones after it.
        val nowChat = SystemClock.uptimeMillis()
        if (byId(root, IG, "row_thread_composer_edittext") != null) igChatAt = nowChat
        val sentReel = viewer != null && (igSentReel || nowChat - igChatAt < 3_000)
        if (sentReel != igSentReel) {
            Diag.log(if (sentReel) "ig: reel opened from a chat -> allowed, shielded" else "ig: sent reel closed")
            igShieldAt = nowChat
            igSentScrolled = false
        }
        igSentReel = sentReel
        if (sentReel && igSentScrolled) {
            igSentScrolled = false
            igSentReel = false
            igChatAt = 0L
            act(IG, "ig:sent-reel(scrolled on)") { back() }
            return
        }
        if (sentReel && !smallMode) {
            note("ig sent reel")
            val r = Rect()
            root.getBoundsInScreen(r)
            r.top = maxOf(r.top, statusBarHeight())
            r.bottom -= (20 * resources.displayMetrics.density).toInt() // the home gesture starts down there
            setCovers(mapOf("ig:reel_shield" to r), 0)
            return
        }
        // The Saved page is a wall of saved reels and videos: closed.
        if (instagramSaved(root)) {
            act(IG, "ig:saved") {
                toastOnce("BackLife: Saved is off")
                back()
            }
            // The answer just used is about to be out of date: not a second Back on it.
            igSavedSeen = false
            igSavedScanAt = SystemClock.uptimeMillis()
            return
        }
        // Any screen with the tab bar has at least the Reels button to hide.
        if (smallMode && viewer == null && listOf(feed, clips, search, direct, profile).any { it != null }) {
            note("ig small window, tab bar showing")
            closeSmall(IG)
            return
        }
        val wanted = HashMap<String, Rect>()
        // The Reels button is hidden. Home and Search stay: Home leads to notifications,
        // Search to finding people.
        coverRect(clips)?.let { wanted["ig:clips_tab"] = it }
        // So is the Home button. In its place sits a heart that opens notifications, which
        // otherwise live on the Home page.
        coverRect(feed)?.let { wanted["ig:feed_tab"] = it }

        // On Home the whole feed is covered, top bar included (it scrolls away and lets the
        // feed peek through); the cover carries its own Notifications button instead. On Search
        // the Explore grid is covered below the search bar. A page pushed on top of a tab
        // (notifications, a profile, a post) has a back arrow and is left alone. When unsure,
        // cover: hiding too much beats showing a feed.
        var detail = ""
        if (viewer == null && (sel == "feed" || sel == "search")) {
            val tabBarTop = listOf(feed, clips, search, direct, profile).mapNotNull { coverRect(it)?.top }.minOrNull()
            if (sel == "feed") {
                val marker = FEED_IDS.firstOrNull { byId(root, IG, it) != null }
                val back = marker == null && hasBack(root)
                // The notifications page is up: the heart's trip through Home is over, so
                // coming back to Home from here is acted on at once.
                if (back && igReturnTo != null) igHopUntil = 0L
                detail = " feedMarker=${marker ?: "-"} back=$back"
                if (!back && tabBarTop != null) {
                    val top = statusBarHeight()
                    if (tabBarTop - top > 100) {
                        wanted["ig:feed_content"] = Rect(0, top, resources.displayMetrics.widthPixels, tabBarTop)
                    }
                }
            } else {
                val back = hasBack(root)
                val edit = byId(root, IG, "action_bar_search_edit_text") ?: editNearTop(root)
                val searching = edit != null && (edit.isFocused || hasRealText(edit))
                detail = " edit=${if (edit == null) "none" else if (edit.isFocused) "focused" else if (hasRealText(edit)) "text" else "empty"} back=$back"
                if (!searching && !back) {
                    contentRect(edit, tabBarTop)?.let { wanted["ig:explore_content"] = it }
                }
            }
        }

        note(
            "ig tabs=" + listOf("feed" to feed, "clips" to clips, "search" to search, "direct" to direct, "profile" to profile)
                .joinToString(",") { (n, v) -> if (v == null) "-$n" else n } + " sel=$sel viewer=${viewer != null}$detail",
        )
        val keptTab = listOf("direct" to direct, "profile" to profile, "search" to search)
            .firstOrNull { (name, node) -> node != null && name != sel }?.second
        setCovers(wanted, colorFor(IG, if (night()) 0xFF0C0F14.toInt() else 0xFFFFFFFF.toInt(), coverRect(keptTab)))

        if (sel == "clips") {
            act(IG, "ig:clips->messages") { goToInstagramMessages(root, direct) }
            return
        }

        // No Home page. Instagram opens on it, so it is left at once for Messages; the feed
        // stays covered meanwhile. Its button is hidden, so the only other way onto it is
        // Back from another tab, and then one more Back is what was meant: leave the app.
        // Not while the heart is fetching notifications, which are reached through Home.
        val nowIg = SystemClock.uptimeMillis()
        if (sel == "search" || sel == "direct" || sel == "profile") {
            igOtherTabAt = nowIg
            igLastTab = sel
            // Another tab was chosen straight from notifications: nothing to return to.
            if (igReturnTo != null && nowIg - igHeartAt > 1_500) igReturnTo = null
        }
        if (sel == "feed" && viewer == null && "ig:feed_content" in wanted && nowIg > igHopUntil) {
            val returnTo = igReturnTo
            if (returnTo != null) {
                // Back from notifications, which were reached through Home by the heart: to
                // the tab the heart was tapped on, not out of the app and not always Messages.
                val tab = when (returnTo) {
                    "search" -> search
                    "profile" -> profile
                    else -> direct
                }
                act(IG, "ig:home(after notifications)->$returnTo") {
                    igReturnTo = null // only once it is acted on (a look skipped by the cooldown tries again)
                    if (tab != null && click(tab)) "tapped $returnTo" else goToInstagramMessages(root, direct)
                }
            } else if (nowIg - igOtherTabAt < TAB_BACK_MS) {
                act(IG, "ig:home(back)->leave") { back() }
            } else {
                act(IG, "ig:home->messages") { goToInstagramMessages(root, direct) }
            }
            return
        }

        // No reels at all: the full-screen reel player closes wherever it was opened from,
        // including reels sent in a chat.
        if (viewer != null) {
            act(IG, "ig:reel-player") { back() }
            return
        }

        // Screens without the tab bar: the story viewer closes too. (Instagram's own name for
        // stories in its view ids is "reel".) Anything else unknown is logged once.
        if (sel == "none") {
            val story = IG_STORY_IDS.firstOrNull { byId(root, IG, it) != null }
            if (story != null) {
                act(IG, "ig:story-viewer($story)") { back() }
                return
            }
            val now = SystemClock.uptimeMillis()
            if (now - igReadAt > 2_500 && byId(root, IG, "row_thread_composer_edittext") == null) {
                igReadAt = now
                dumpOnce(IG, readScreen(root, 200))
            }
        }
    }

    private var igReadAt = 0L
    /** When a tab other than Home was last seen selected. */
    private var igOtherTabAt = 0L
    /** While the heart is fetching notifications, Home may be passed through. */
    private var igHopUntil = 0L
    /** The tab last seen selected, and the one to go back to after a look at notifications. */
    private var igLastTab: String? = null
    private var igReturnTo: String? = null
    private var igHeartAt = 0L
    /** When the cover over a sent reel went up, and whether the reel list has moved since. */
    private var igShieldAt = 0L
    private var igSentScrolled = false
    /** When an open chat was last on screen. */
    private var igChatAt = 0L
    private var igSentReel = false
    private var igSavedScanAt = 0L
    private var igSavedSeen = false

    /** Is this the Saved page? Its title bar reads "Saved" and it has a back arrow. */
    private fun instagramSaved(root: AccessibilityNodeInfo): Boolean {
        val title = byId(root, IG, "action_bar_title")
        if (title != null) {
            val t = (title.text ?: title.contentDescription)?.toString()?.trim()
            return title.isVisibleToUser && t.equals("Saved", ignoreCase = true)
        }
        // No title with that id: look for the word itself, as a heading at the very top.
        val now = SystemClock.uptimeMillis()
        if (now - igSavedScanAt < 900) return igSavedSeen
        igSavedScanAt = now
        val limit = statusBarHeight() + (56 * resources.displayMetrics.density).toInt()
        val r = Rect()
        igSavedSeen = try {
            root.findAccessibilityNodeInfosByText("Saved")?.any { n ->
                if (!n.isVisibleToUser || !n.text?.toString()?.trim().equals("Saved", ignoreCase = true)) {
                    false
                } else {
                    n.getBoundsInScreen(r)
                    r.centerY() < limit
                }
            } == true && hasBack(root)
        } catch (_: Exception) {
            false
        }
        return igSavedSeen
    }

    /** The heart that stands where the Home button was: through Home to notifications. */
    private fun instagramHeart() {
        val root = try { rootInActiveWindow } catch (_: Exception) { null }
        if (root?.packageName?.toString() != IG) return
        igHopUntil = SystemClock.uptimeMillis() + 8_000
        // Where to come back to afterwards. And forget when another tab was last seen: Home
        // straight after a tab otherwise reads as "Back was pressed, leave the app", which
        // is what threw a quick look at notifications out of Instagram.
        igReturnTo = igLastTab ?: "direct"
        igHeartAt = SystemClock.uptimeMillis()
        igOtherTabAt = 0L
        val home = byId(root, IG, "feed_tab")
        Diag.log("ig heart: " + (if (home != null && click(home)) "to Home, then notifications" else "Home button not found"))
        handler.postDelayed({
            try { openInstagramNotifications(true) } catch (e: Throwable) { Diag.log("notifications failed: $e") }
        }, 450)
    }

    /**
     * The Notifications button on the Home cover. Instagram's own heart button sits in a top
     * bar that is covered (and often scrolled away), so it is pressed on the user's behalf.
     * It never leaves Instagram: if the heart can't be found, it says so.
     */
    private fun openInstagramNotifications(firstTry: Boolean) {
        val root = try { rootInActiveWindow } catch (_: Exception) { null }
        if (root?.packageName?.toString() != IG) return
        if (firstTry) {
            igHopUntil = maxOf(igHopUntil, SystemClock.uptimeMillis() + 8_000)
            if (igReturnTo == null) {
                igReturnTo = igLastTab ?: "direct"
                igHeartAt = SystemClock.uptimeMillis()
            }
            igOtherTabAt = 0L
        }

        // 0. Instagram's heart button by its id (seen on a real device: "notification").
        val known = try { root.findAccessibilityNodeInfosByViewId("$IG:id/notification")?.firstOrNull() } catch (_: Exception) { null }
        if (known != null && click(known)) {
            Diag.log("ig notifications: tapped #notification")
            return
        }

        // 1. A button that names itself.
        val limit = resources.displayMetrics.heightPixels / 4
        val r = Rect()
        for (word in listOf("Notifications", "Activity")) {
            val nodes = try { root.findAccessibilityNodeInfosByText(word) } catch (_: Exception) { null } ?: continue
            for (n in nodes) {
                val label = (n.contentDescription ?: n.text)?.toString()?.trim() ?: continue
                if (!label.startsWith(word, ignoreCase = true)) continue
                n.getBoundsInScreen(r)
                if (r.top >= limit) continue // the heart lives in the top bar
                if (click(n)) {
                    Diag.log("ig notifications: tapped ${describe(n)}")
                    return
                }
            }
        }

        // 2. Tapping Home while on Home scrolls the feed to the top and brings the bar back.
        //    Only then is it certain that what sits in the top strip is the bar.
        if (firstTry) {
            byId(root, IG, "feed_tab")?.let { click(it) }
            handler.postDelayed({
                try { openInstagramNotifications(false) } catch (e: Throwable) { Diag.log("notifications failed: $e") }
            }, 900)
            return
        }

        // 3. By position: the buttons of the top bar. The heart is the one whose name hints
        //    at it, otherwise the right-most.
        val buttons = topBarButtons(root)
        Diag.log("ig top bar buttons: " + (buttons.joinToString(" | ") { describe(it) }.ifEmpty { "none" }))
        val heart = buttons.firstOrNull { b ->
            val l = (label(b) + " " + (b.viewIdResourceName ?: "")).lowercase()
            HEART_HINTS.any { it in l }
        } ?: buttons.maxByOrNull { b -> b.getBoundsInScreen(r); r.right }
        if (heart != null && click(heart)) {
            Diag.log("ig notifications: tapped by position ${describe(heart)}")
            return
        }
        Diag.log("ig notifications: no button found")
        Toast.makeText(this, "BackLife: couldn't find Instagram's notifications button", Toast.LENGTH_LONG).show()
    }

    /** Clickable things in the strip right under the status bar. */
    private fun topBarButtons(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val dm = resources.displayMetrics
        val stripTop = statusBarHeight() - (8 * dm.density).toInt()
        val stripBottom = statusBarHeight() + (76 * dm.density).toInt()
        val out = ArrayList<AccessibilityNodeInfo>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        val r = Rect()
        var seen = 0
        while (queue.isNotEmpty() && seen < 3000) {
            val n = queue.removeFirst()
            seen++
            n.getBoundsInScreen(r)
            if (r.top > stripBottom) continue // everything in here is below the bar
            val inStrip = r.top >= stripTop && r.bottom <= stripBottom && r.height() >= (20 * dm.density).toInt()
            if (inStrip && n.isClickable && n.isVisibleToUser && r.width() < dm.widthPixels / 2) {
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

    private fun describe(n: AccessibilityNodeInfo): String {
        val r = Rect()
        n.getBoundsInScreen(r)
        return "#${n.viewIdResourceName?.substringAfter(":id/") ?: "-"} \"${label(n).take(32)}\" [${r.left},${r.top} ${r.right},${r.bottom}]"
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

    // ------------------------------------------------------------------ YouTube

    private fun checkYouTube(root: AccessibilityNodeInfo) {
        val shortsId = SHORTS_IDS.firstOrNull { byId(root, YT, it) != null }
        val bar = byId(root, YT, "pivot_bar")
        var tabs = if (bar != null) tabsOf(bar) else emptyList()
        if (tabs.size < 3) {
            // Fallback when the bar id changed: look for the tab labels themselves.
            val now = SystemClock.uptimeMillis()
            // Rarely while it finds nothing (a video page), but at every look once it does:
            // between two scans the covers would come down.
            if (ytTabsByLabel || now - lastFallbackScanAt > 5_000) {
                lastFallbackScanAt = now
                tabs = tabsByLabel(root)
                ytTabsByLabel = tabs.size >= 3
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

        if (holdingOptimistic() && you == null && shortsId == null) return // reopening: not drawn yet

        // The bottom bar or a video page: both need covers.
        if (smallMode && shortsId == null && (tabs.size >= 3 || byId(root, YT, "watch_list") != null)) {
            closeSmall(YT)
            return
        }

        // Hide every bottom-bar button except You.
        val wanted = HashMap<String, Rect>()
        if (you != null) {
            tabs.forEachIndexed { i, t ->
                if (i != youIndex) coverRect(t)?.let { wanted["yt:tab$i"] = it }
            }
        }
        // Under a playing video: everything below the player is covered, so the suggested
        // videos can neither be seen nor scrolled into view.
        val listRect = youtubeSuggestions(root)
        val onWatchPage = listRect?.let { wanted["yt:below_player"] = it; true } ?: (ytWatchList != null)
        // A finished video fills the player with more videos to tap. Cover the player; the
        // cover has its own Replay button.
        youtubeEnded(root, listRect)?.let { wanted["yt:ended"] = it }
        // Sideways full screen has screens this service has not seen yet (the row of videos
        // that swiping up brings in). Write a few of them to the log so rules can be made.
        val rootRect = Rect()
        root.getBoundsInScreen(rootRect)
        if (rootRect.width() > rootRect.height() && ytDumpReads < 30 && (dumpCount[YT] ?: 0) < 8 && !isSmallRect(rootRect)) {
            val t = SystemClock.uptimeMillis()
            if (t - ytDumpAt > 2_500) {
                ytDumpAt = t
                ytDumpReads++ // each read walks YouTube's screen, so only so many per run
                dumpOnce(YT, readScreen(root, 220), 8)
            }
        }
        setCovers(wanted, colorFor(YT, if (night()) 0xFF0F0F0F.toInt() else 0xFFFFFFFF.toInt(), coverRect(you)))
        if (onWatchPage) youtubeAutoplayOff(root)

        // The small player: a video backed out of keeps playing in a corner while the app
        // shows something else. Nothing checks its topic there, and it is where a video
        // closed for its topic lived on. It is closed, or failing that paused.
        if (!onWatchPage && shortsId == null && tabs.size >= 3 && youtubeMiniPlayer(root)) return

        // Banned topics, by the words in the video's title and channel, or in the search.
        val topic = if (shortsId == null) youtubeTopic(root, onWatchPage) else null
        if (topic != null) {
            act(YT, "yt:topic($topic)") {
                toastOnce("BackLife: $topic videos are off")
                if (onWatchPage) {
                    pressPause()
                    ytCloseMiniUntil = SystemClock.uptimeMillis() + 4_000
                }
                back()
            }
            ytTopic = null
            ytTopicAt = SystemClock.uptimeMillis()
            return
        }

        // Liked videos is a queue that plays on by itself, liked Shorts included: closed.
        if (shortsId == null && (onWatchPage || selIndex == youIndex || you == null) && youtubeLiked(root, onWatchPage)) {
            act(YT, if (onWatchPage) "yt:liked-playing" else "yt:liked-list") {
                toastOnce("BackLife: Liked videos is off")
                if (onWatchPage) {
                    pressPause()
                    ytCloseMiniUntil = SystemClock.uptimeMillis() + 4_000
                }
                back()
            }
            // What was just read is about to change; do not act on it a second time.
            ytLikedSeen = false
            ytLikedScanAt = SystemClock.uptimeMillis()
            return
        }
        // After backing out of a liked video it lives on as the small player: close that too.
        if (SystemClock.uptimeMillis() < ytCloseMiniUntil && !onWatchPage) {
            byId(root, YT, "floaty_close_button")?.let {
                ytCloseMiniUntil = 0L
                Diag.log("yt: small player " + (if (click(it)) "closed" else "close button did not respond"))
            }
        }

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

    /** The bar at the bottom was last found by its labels, not by its id. */
    private var ytTabsByLabel = false

    // The page a video plays on.
    private var ytDirty = true
    private var ytWatchList: AccessibilityNodeInfo? = null

    /**
     * The whole area under a playing video, as a rectangle to cover, or null when no video
     * page is showing. That area is one list (id "watch_list", confirmed on a device) holding
     * the title, buttons and comments first and the suggested videos after them.
     *
     * An earlier version covered only from the first suggestion down and moved with it. That
     * was always a moment behind a fast scroll, long enough to tap a suggestion. A cover over
     * the whole list has nothing to chase: there is nothing left to scroll.
     */
    private fun youtubeSuggestions(root: AccessibilityNodeInfo): Rect? {
        val list = byId(root, YT, "watch_list")
        ytWatchList = list
        if (list == null) return null
        val area = Rect()
        list.getBoundsInScreen(area)
        return area.takeIf { it.height() > 100 && it.width() > 100 }
    }

    private var ytAutoplayAt = 0L
    private var ytAutoplayTries = 0
    private var ytDumpAt = 0L
    private var ytMiniAt = 0L

    /**
     * Looks for the small player on a page that has the bottom bar (so not the video page
     * and not full screen) and closes it. It is known by the player's own play/pause button,
     * "Pause video" / "Play video"; its close button is the "Close..." button on the same
     * row. If that is not found, a playing one is paused through its own button.
     * Returns true when it acted.
     */
    private fun youtubeMiniPlayer(root: AccessibilityNodeInfo): Boolean {
        val now = SystemClock.uptimeMillis()
        if (now - ytMiniAt < 700) return false
        ytMiniAt = now
        fun labelled(word: String): List<AccessibilityNodeInfo> = try {
            root.findAccessibilityNodeInfosByText(word)?.filter { it.isVisibleToUser && it.text.isNullOrEmpty() } ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        fun desc(n: AccessibilityNodeInfo) = n.contentDescription?.toString()?.trim()?.lowercase() ?: ""
        val pause = labelled("Pause video").firstOrNull { desc(it) == "pause video" }
        val play = if (pause == null) labelled("Play video").firstOrNull { desc(it) == "play video" } else null
        val button = pause ?: play ?: return false
        val at = Rect()
        button.getBoundsInScreen(at)
        val r = Rect()
        val close = labelled("Close").firstOrNull { n ->
            val d = desc(n)
            n.getBoundsInScreen(r)
            // on the player's own row, to the right of its play button
            (d == "close" || d.startsWith("close mini") || d.startsWith("close player") || d.startsWith("dismiss")) &&
                kotlin.math.abs(r.centerY() - at.centerY()) < at.height() * 2 && r.left >= at.right
        } ?: labelled("Dismiss").firstOrNull { n ->
            n.getBoundsInScreen(r)
            kotlin.math.abs(r.centerY() - at.centerY()) < at.height() * 2 && r.left >= at.right
        }
        if (close == null && pause == null) return false // paused and no way found to close it: leave it
        act(YT, "yt:small-player") {
            when {
                close != null && click(close) -> "closed"
                pause != null && click(pause) -> "paused (no close button found)"
                else -> {
                    pressPause()
                    "asked the player to pause"
                }
            }
        }
        if (close == null && (dumpCount[YT] ?: 0) < 8) dumpOnce(YT, readScreen(root, 220), 8) // to learn its buttons' names
        return true
    }

    private var ytTopicAt = 0L
    private var ytTopic: String? = null

    /**
     * Which banned topic, if any, this screen is about. On a video page it reads the top of
     * the list under the player: its first two entries hold the title and the channel (the
     * suggestions further down are other videos and must not count). Elsewhere it reads the
     * search that was made.
     */
    private fun youtubeTopic(root: AccessibilityNodeInfo, playing: Boolean): String? {
        val now = SystemClock.uptimeMillis()
        val since = now - ytTopicAt
        if (!(since > 4_000 || ytDirty && since > 900)) return ytTopic
        ytTopicAt = now
        ytDirty = false
        val sb = StringBuilder()
        if (playing) {
            val list = ytWatchList
            var seen = 0
            fun walk(n: AccessibilityNodeInfo, depth: Int) {
                if (seen++ > 70 || depth > 9) return
                (n.text ?: n.contentDescription)?.let { if (it.length in 2..300) sb.append(it).append(" | ") }
                for (i in 0 until n.childCount) {
                    val c = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
                    walk(c, depth + 1)
                }
            }
            if (list != null) {
                for (i in 0 until minOf(list.childCount, 2)) {
                    val c = try { list.getChild(i) } catch (_: Exception) { null } ?: continue
                    walk(c, 0)
                }
            }
        } else {
            // The title over a video playing full screen, where there is no list beneath it.
            for (id in listOf("search_query", "search_edit_text", "player_video_title_view")) {
                val n = byId(root, YT, id) ?: continue
                if (n.isFocused) continue // still being typed
                (n.text ?: n.contentDescription)?.let { sb.append(it).append(" | ") }
            }
        }
        val found = if (sb.isEmpty()) null else Topics.banned(sb.toString())
        if (found != null && found != ytTopic) Diag.log("yt topic=$found in \"${sb.toString().take(120)}\"")
        ytTopic = found
        return found
    }

    private var ytLikedScanAt = 0L
    private var ytLikedSeen = false
    private var ytCloseMiniUntil = 0L

    /**
     * The Liked videos list (its heading with the "Play all" / "Shuffle" buttons under it),
     * or a video playing from it (the bar under the player names the list). The You page
     * also shows the words, on the card that leads there; that is not it.
     */
    private fun youtubeLiked(root: AccessibilityNodeInfo, playing: Boolean): Boolean {
        val now = SystemClock.uptimeMillis()
        if (now - ytLikedScanAt < 800) return ytLikedSeen
        ytLikedScanAt = now
        fun shows(word: String, exact: Boolean) = try {
            root.findAccessibilityNodeInfosByText(word)?.any { n ->
                val t = (n.text ?: n.contentDescription)?.toString()?.trim() ?: ""
                n.isVisibleToUser && (if (exact) t.equals(word, ignoreCase = true) else t.startsWith(word, ignoreCase = true))
            } == true
        } catch (_: Exception) {
            false
        }
        ytLikedSeen = shows("Liked videos", exact = false) && (playing || shows("Shuffle", exact = true) || shows("Play all", exact = true))
        return ytLikedSeen
    }
    private var ytDumpReads = 0
    private var ytReplay: AccessibilityNodeInfo? = null
    private var ytReplayScanAt = 0L

    /**
     * When the video is over, the middle button of the player turns into "Replay video" and
     * the player fills with suggestions. Returns the player's area to cover then, else null.
     */
    private fun youtubeEnded(root: AccessibilityNodeInfo, list: Rect?): Rect? {
        fun isReplay(n: AccessibilityNodeInfo) =
            n.isVisibleToUser && n.contentDescription?.toString()?.trim()?.startsWith("Replay", ignoreCase = true) == true
        val r = Rect()
        root.getBoundsInScreen(r)
        val sideways = r.width() > r.height()
        if (list == null && !sideways) { // no player on this screen
            ytReplay = null
            return null
        }
        val button = byId(root, YT, "player_control_play_pause_replay_button")
        var replay = button?.takeIf { isReplay(it) }
        if (button == null) {
            // The id may differ between versions: look for the label itself, but not often.
            val now = SystemClock.uptimeMillis()
            if (now - ytReplayScanAt > 1_200) {
                ytReplayScanAt = now
                replay = try {
                    root.findAccessibilityNodeInfosByText("Replay video")
                        ?.firstOrNull { isReplay(it) && it.isClickable && it.text.isNullOrEmpty() }
                } catch (_: Exception) {
                    null
                }
            } else if (ytReplay != null) {
                replay = ytReplay?.takeIf { try { it.refresh() && isReplay(it) } catch (_: Exception) { false } }
            }
        }
        ytReplay = replay
        if (replay == null) return null
        val top = statusBarHeight()
        return when {
            sideways -> r // full screen, sideways: the player is the screen
            list != null && list.top - top > 100 -> Rect(r.left, top, r.right, list.top)
            else -> null
        }
    }

    private fun youtubeReplay() {
        val n = ytReplay
        Diag.log("yt: replay pressed -> " + (if (n != null && click(n)) "ok" else "button not found"))
        handler.postDelayed({ scheduleCheck(urgent = true) }, 200)
    }

    /** Keeps "autoplay next video" off: when the player shows its switch as on, press it. */
    private fun youtubeAutoplayOff(root: AccessibilityNodeInfo) {
        val now = SystemClock.uptimeMillis()
        if (now - ytAutoplayAt < 1_500) return
        ytAutoplayAt = now
        val on = try {
            root.findAccessibilityNodeInfosByText("Autoplay is on")?.firstOrNull { it.isVisibleToUser }
        } catch (_: Exception) {
            null
        }
        if (on == null) {
            ytAutoplayTries = 0
            return
        }
        if (ytAutoplayTries >= 3) return // pressing it is not turning it off; stop poking
        ytAutoplayTries++
        Diag.log("yt: autoplay was on -> " + (if (click(on)) "switched off" else "could not press the switch"))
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
        val r = Rect()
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

    private fun back(): String {
        // With the shade down, Back only folds it away and the screen beneath stays as it is.
        if (shadeMode) return if (performGlobalAction(GLOBAL_ACTION_HOME)) "went home (the shade is down)" else "home failed"
        return if (performGlobalAction(GLOBAL_ACTION_BACK)) "pressed back" else "back failed"
    }

    /** Log a screen summary, but only when it changes. */
    private fun note(signature: String) {
        if (signature != lastSignature) {
            lastSignature = signature
            stableChecks = 0
            Diag.log(signature)
        } else {
            stableChecks++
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
        handler.postDelayed({ try { capture() } catch (e: Throwable) { Diag.log("capture failed: $e") } }, ms)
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
        const val FB = "com.facebook.katana"

        /**
         * The same feeds in another app: the small versions of Facebook and Instagram, other
         * players for YouTube, and TikTok. No rules exist for their screens, so installing one
         * was a way round everything here. They are closed.
         */
        private val OTHER_CLIENTS = setOf(
            "com.facebook.lite", "com.instagram.lite",
            "com.google.android.apps.youtube.mango", "app.revanced.android.youtube", "app.rvx.android.youtube",
            "com.vanced.android.youtube", "org.schabi.newpipe", "com.github.libretube", "free.rm.skytube.oss",
            "com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.ss.android.ugc.aweme",
            "com.zhiliaoapp.musically.go", "com.ss.android.ugc.tiktok.lite",
        )

        private val FB_TAB = Regex("^(.+?), tab \\d+ of \\d+", RegexOption.IGNORE_CASE)
        private val FB_HIDDEN_TABS = setOf("reels", "video", "videos", "watch", "marketplace")

        private const val CHECK_DELAY_MS = 180L
        private const val URGENT_DELAY_MS = 100L
        private const val STABLE_DELAY_MS = 400L
        private const val WATCHDOG_MS = 250L
        private const val WATCHDOG_IDLE_MS = 600L
        private const val HEALTH_MS = 3 * 60_000L
        private const val APP_LABEL = "BackLife Feed"
        private val URL_BAR_IDS = listOf(
            "url_bar", "mozac_browser_toolbar_url_view", "url_field", "location_bar_edit_text",
            "omnibarTextInput", "url", "search_box_text", "address_bar_text",
        )
        private const val OPTIMISTIC_MS = 900L
        private const val HOLD_OFF_MS = 450L
        private const val COOLDOWN_MS = 600L
        private const val LOOP_WINDOW_MS = 8_000L
        private const val LOOP_LIMIT = 7

        /** Instagram's story viewer. */
        private val IG_STORY_IDS = listOf("reel_viewer_root", "reel_viewer_media_layout", "reel_viewer_front_layer")
        private const val OPEN_GRACE_MS = 1_200L
        /** How long the whole screen is covered when one of the apps is opened. */
        private const val ENTRY_MS = 5_000L
        /** And at the very most, when the app is still being moved off a screen that is off. */
        private const val ENTRY_MAX_MS = 9_000L
        /** Back in front sooner than this after being covered over: not a fresh opening. */
        private const val ENTRY_AWAY_MS = 2_500L
        /** After an app was left: how often, and for how long, to look whether it is back. */
        private const val AWAY_LOOK_MS = 150L
        private const val AWAY_WATCH_MS = 15_000L
        /** After the pull-down panel was last seen over an app, the screen stays covered this long. */
        private const val SHADE_HOLD_MS = 1_500L
        /** Between the first request to fold the panel and Home, and between further Homes. */
        private const val SHADE_TRY_MS = 120L
        private const val SMALL_WINDOW_MS = 900L
        private const val SLOW_DELAY_MS = 500L
        /** Home seen this soon after another tab: it was reached by Back, not by opening the app. */
        private const val TAB_BACK_MS = 2_500L
        private const val SYSTEM_UI = "com.android.systemui"
        private const val FLOAT_MS = 1_200L
        private const val FLOAT_SCAN_MS = 600L
        private const val PRE_OPEN_MS = 2_500L
        /** What the home screen calls each watched app's icon. */
        private val HOME_LABELS = mapOf("facebook" to FB, "instagram" to IG, "youtube" to YT)
        private val REEL_PLAYER_IDS = listOf("clips_video_container", "clips_viewer_container", "clips_swipe_refresh_container")
        private val HEART_HINTS = listOf("notif", "activity", "news", "heart", "like")
        private val FB_HEADER_WORDS = listOf("Search", "Messaging", "Messenger", "Create")

        /** Views that only exist on Instagram's home feed. */
        private val FEED_IDS = listOf(
            "reels_tray_container", "title_logo", "row_feed_photo_profile_name",
            "row_feed_button_like", "row_feed_profile_header", "main_feed_action_bar",
        )
        private val COVER_SPECS = mapOf(
            "ig:feed_content" to CoverSpec(R.drawable.ic_cover_heart, "Feed is off", "Nothing to scroll here.", "Notifications"),
            "ig:explore_content" to CoverSpec(R.drawable.ic_cover_search, "Explore is off", "Use the search bar above to find people."),
            "fb:feed_content" to CoverSpec(R.drawable.ic_cover_search, "Feed is off", "Search is at the top."),
            "yt:below_player" to CoverSpec(R.drawable.ic_cover_search, "Just this video", "Suggested videos are off. Search for the next one."),
            "fb:feed_full" to CoverSpec(R.drawable.ic_cover_search, "Feed is off", "Taking you back to the top."),
            "yt:ended" to CoverSpec(0, "Video finished", "", "Replay"),
        )

        private val SHORTS_IDS = listOf("reel_recycler", "reel_player_page_container", "reel_watch_fragment_root")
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
