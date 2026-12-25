package com.backlife.feed.blocker

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.provider.Settings
import com.backlife.feed.prefs.Prefs
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

/**
 * The adult-content lock.
 *
 * Layer 1, the whole phone: Android's Private DNS is pointed at a family filter, so adult
 * sites do not resolve in any browser or app, and Google/Bing run with safe search forced.
 * The app writes that setting itself (needs WRITE_SECURE_SETTINGS, granted once over adb)
 * and writes it back whenever it is changed.
 *
 * Layer 2, browsers: [BlockerService] reads the address bar and leaves pages and searches
 * with explicit terms, which also covers a browser using its own DNS.
 *
 * Layer 3, the lock: while it is on, the screens that could remove it (this app's info page,
 * its uninstall dialog, the Private DNS setting, its accessibility switch) are closed as soon
 * as they open. It comes off only through [requestUnlock] and a seven-day wait, checked
 * against the time on the internet, not the phone's clock.
 */
object AdultLock {
    /** Family filters reachable as Private DNS. The first is used; the others are fallbacks. */
    val PROVIDERS = listOf(
        "family.adguard-dns.com", // adult sites, safe search on Google/Bing, moderate YouTube
        "family.cloudflare-dns.com",
        "family-filter-dns.cleanbrowsing.org",
    )
    private const val FIRST_AGAIN_MS = 60L * 60 * 1000
    const val WAIT_MS = 7L * 24 * 60 * 60 * 1000

    private const val ON = "al_on"
    private const val PROVIDER = "al_provider"
    private const val UNLOCK_AT = "al_unlock_at"
    private const val PREV_MODE = "al_prev_mode"
    private const val PREV_SPEC = "al_prev_spec"

    private const val DNS_MODE = "private_dns_mode"
    private const val DNS_SPEC = "private_dns_specifier"

    fun isOn(): Boolean = try { Prefs.sp.getBoolean(ON, false) } catch (_: Exception) { false }
    fun canEnforce(ctx: Context): Boolean = Heal.canRepair(ctx)
    fun provider(): String = PROVIDERS[(try { Prefs.sp.getInt(PROVIDER, 0) } catch (_: Exception) { 0 }).mod(PROVIDERS.size)]
    fun unlockAt(): Long = try { Prefs.sp.getLong(UNLOCK_AT, 0L) } catch (_: Exception) { 0L }

    fun enable(ctx: Context): Boolean {
        if (!canEnforce(ctx)) return false
        if (isOn()) { apply(ctx); return true } // or the filter itself would be noted as "what was there before"
        val cr = ctx.contentResolver
        Prefs.sp.edit()
            .putString(PREV_MODE, Settings.Global.getString(cr, DNS_MODE))
            .putString(PREV_SPEC, Settings.Global.getString(cr, DNS_SPEC))
            .putBoolean(ON, true)
            .putLong(UNLOCK_AT, 0L)
            .apply()
        Diag.log("adult lock: turned on")
        apply(ctx)
        refreshService()
        return true
    }

    /** Make sure the phone's DNS is the family filter. Cheap; safe to call often. */
    fun apply(ctx: Context) {
        if (!isOn() || !canEnforce(ctx)) return
        try {
            val cr = ctx.contentResolver
            val want = provider()
            val mode = Settings.Global.getString(cr, DNS_MODE)
            val spec = Settings.Global.getString(cr, DNS_SPEC)
            if (mode != "hostname" || spec != want) {
                Settings.Global.putString(cr, DNS_SPEC, want)
                Settings.Global.putString(cr, DNS_MODE, "hostname")
                Diag.log("adult lock: DNS was mode=$mode host=$spec, set back to $want")
            }
        } catch (e: Exception) {
            Diag.log("adult lock: could not set DNS: $e")
        }
    }

    /**
     * With a fixed DNS host, the phone has no internet at all if that host is unreachable.
     * Called every few minutes: when the network is connected but has not worked for a while,
     * move on to the next family filter. It never switches to an unfiltered one. Once the
     * first filter answers again it is used again.
     */
    private var badSince = 0L
    private var triedFirstAt = 0L
    fun healthCheck(ctx: Context) {
        if (!isOn() || !canEnforce(ctx)) return
        try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                badSince = 0L // offline: says nothing about the filter
                return
            }
            val up = SystemClock.elapsedRealtime()
            if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                badSince = 0L
                if (provider() != PROVIDERS[0] && (triedFirstAt == 0L || up - triedFirstAt > FIRST_AGAIN_MS)) {
                    triedFirstAt = up
                    backToFirst(ctx.applicationContext)
                }
                return
            }
            // Not on one bad look: a network takes a moment to come up.
            if (badSince == 0L) { badSince = up; return }
            if (up - badSince < 150_000) return
            badSince = 0L
            triedFirstAt = up
            val next = (Prefs.sp.getInt(PROVIDER, 0) + 1).mod(PROVIDERS.size)
            Prefs.sp.edit().putInt(PROVIDER, next).apply()
            Diag.log("adult lock: network not working with the current filter, switching to ${PROVIDERS[next]}")
            apply(ctx)
        } catch (e: Exception) {
            Diag.log("adult lock: health check failed: $e")
        }
    }

    /** Uses the first filter again if it can be reached from here (853 is Private DNS's port). */
    private fun backToFirst(ctx: Context) {
        Thread {
            try {
                java.net.Socket().use { it.connect(java.net.InetSocketAddress(PROVIDERS[0], 853), 5000) }
                Prefs.sp.edit().putInt(PROVIDER, 0).apply()
                Diag.log("adult lock: ${PROVIDERS[0]} answers again")
                apply(ctx)
            } catch (_: Exception) {
            }
        }.start()
    }

    /** The service listens to more apps while the lock is on. */
    private fun refreshService() {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try { BlockerService.instance?.refreshWatched() } catch (_: Throwable) {}
        }
    }

    // ------------------------------------------------------------------ unlocking

    /**
     * Starts the wait. The deadline is counted from the internet's clock, so setting the
     * phone's date back first gains nothing. Blocking: call from a background thread.
     * Returns null on success, otherwise a sentence for the user.
     */
    fun requestUnlock(): String? {
        if (!isOn()) return "The lock is already off."
        val now = networkTime() ?: return "Couldn't check the time online. Connect to the internet and try again."
        Prefs.sp.edit().putLong(UNLOCK_AT, now + WAIT_MS).apply()
        Diag.log("adult lock: unlock requested")
        return null
    }

    fun cancelUnlock() {
        Prefs.sp.edit().putLong(UNLOCK_AT, 0L).apply()
        Diag.log("adult lock: unlock request cancelled")
    }

    /**
     * Turns the lock off if the wait is over according to the internet's clock. Blocking:
     * call from a background thread. Returns a sentence for the user.
     */
    fun tryUnlock(ctx: Context): String {
        val at = unlockAt()
        if (!isOn()) return "The lock is already off."
        if (at == 0L) return "Ask to unlock first."
        val now = networkTime() ?: return "Couldn't check the time online. Connect to the internet and try again."
        if (now < at) return "Not yet. The wait isn't over."
        val prevMode = Prefs.sp.getString(PREV_MODE, null)
        val prevSpec = Prefs.sp.getString(PREV_SPEC, null)
        Prefs.sp.edit().putBoolean(ON, false).putLong(UNLOCK_AT, 0L).apply()
        try {
            val cr = ctx.contentResolver
            Settings.Global.putString(cr, DNS_MODE, if (prevMode == null || prevMode == "hostname" && prevSpec == null) "opportunistic" else prevMode)
            Settings.Global.putString(cr, DNS_SPEC, prevSpec)
        } catch (_: Exception) {
        }
        Diag.log("adult lock: turned off after the wait")
        refreshService()
        return "The lock is off."
    }

    /** The current time as web servers report it, so changing the phone's clock doesn't help. */
    private fun networkTime(): Long? {
        for (host in listOf("https://www.google.com", "https://www.cloudflare.com", "https://www.microsoft.com")) {
            try {
                val c = URL(host).openConnection() as HttpURLConnection
                c.requestMethod = "HEAD"
                c.connectTimeout = 6000
                c.readTimeout = 6000
                c.instanceFollowRedirects = false
                c.connect()
                val date = c.date
                c.disconnect()
                if (date > 0) return date
            } catch (_: Exception) {
            }
        }
        return null
    }

    /**
     * Looks up a well-known adult site. Blocking: call from a background thread.
     * true = the filter answered (blocked), false = it resolved normally, null = no network.
     */
    fun filterWorks(): Boolean? = try {
        val addrs = InetAddress.getAllByName("pornhub.com")
        addrs.all { a ->
            val ip = a.hostAddress ?: ""
            a.isAnyLocalAddress || a.isLoopbackAddress || ip.startsWith("94.140.14.") || ip.startsWith("94.140.15.") || ip.startsWith("185.228.")
        }
    } catch (_: java.net.UnknownHostException) {
        // Some filters answer "no such site". Tell that apart from having no internet at all.
        try { InetAddress.getAllByName("example.com"); true } catch (_: Exception) { null }
    } catch (_: Exception) {
        null
    }

    // ------------------------------------------------------------------ what counts as explicit

    /**
     * Anywhere in an address or search. Only strings that do not occur inside ordinary words
     * or names: site names carry their dot.
     */
    private val SUBSTRINGS = listOf(
        "porn", "xvideos", "xnxx", "xhamster", "redtube", "youporn", "spankbang", "eporner", "tube8.",
        "youjizz", "brazzers", "onlyfans", "fansly", "chaturbate", "stripchat", "bongacams", "cam4.", "myfreecams",
        "livejasmin", "rule34", "nhentai", "hanime.", "hentai", "e621.", "motherless.", "tnaflix", "beeg.com",
        "thumbzilla", "fapello", "coomer.", "nsfw", "blowjob", "handjob", "cumshot", "creampie",
        "gangbang", "deepthroat", "camgirl", "masturbat", "sexvid", "sextube",
        "doujin", "ahegao", "futanari", "oppai", "gelbooru", "danbooru", "sankaku", "literotica", "camwhores",
        "bukkake", "titjob", "upskirt", "cameltoe", "stepmom", "stepsis", "stepsister", "stepdaughter", "uncensored",
        "softcore", "striptease", "playboy", "missav", "jable.tv", "redgifs", "simpcity.",
    )

    /**
     * These do occur inside ordinary ones: "jerome.gov", "chapter-18", "sussexcampus". In an
     * address a space is written "+", so "iphone+18+pro" is not "18+".
     */
    private val TRICKY = Regex("(^|[^a-z])(r-18([^0-9]|$)|erome\\.)|(?<!sus|es|middle)sexcam(?!p)|(^|[^0-9a-z])18(%2b|\\+($|[\\s&#]))")

    /**
     * Only as whole words, and only in an address or search that has been entered, never one
     * still being typed. Words that are also everyday words or names (cock, dick, cum,
     * stripper, penthouse) are left out; the site filter and safe search cover those.
     */
    private val WORDS = setOf(
        "sex", "sexy", "sexo", "xxx", "nude", "nudes", "nudity", "naked", "boobs", "tits", "pussy", "milf", "anal",
        "fuck", "fucking", "fap", "orgasm", "erotic", "erotica", "fetish", "bdsm", "slut", "whore", "horny",
        "ecchi", "lewd", "topless", "threesome", "jav", "r18", "smut", "incest", "loli", "shota", "harem", "succubus",
        "escort", "escorts", "busty", "booty", "thicc", "onlyfan", "xxxx", "sexual",
    )

    /**
     * Of those, the ones ordinary pages have in their names ("Sex_education", "naked-eye-comet",
     * "harem-pants"): they count in a site's own name and in a search, not in a page's address.
     */
    private val SOFT = setOf("sex", "sexual", "nude", "nudity", "naked", "anal", "harem", "escort", "escorts", "booty")

    /** Russian and Mongolian, from the start of a word. */
    private val CYRILLIC = Regex("(?<![\u0430-\u044f\u0451\u04e9\u04af])(порн|секс(?!т[еа])|сэкс|хентай|эротик|нүцгэн|янхан)")

    /** The names search engines give to the words searched for. */
    private val SEARCH_KEYS = setOf("q", "query", "search_query", "p", "text", "k", "wd", "search", "keyword", "keywords", "s")

    private val SPLIT = Regex("[^a-z0-9]+")

    private fun decode(s: String): String = try { java.net.URLDecoder.decode(s, "UTF-8") } catch (_: IllegalArgumentException) { s }

    fun isExplicit(raw: String): Boolean {
        val low = raw.trim().lowercase()
        val t = decode(low)
        if (SUBSTRINGS.any { it in t } || TRICKY.containsMatchIn(low) || CYRILLIC.containsMatchIn(t.lowercase())) return true
        if (t.split(SPLIT).any { it in WORDS && it !in SOFT }) return true
        val a = low.substringAfter("://")
        val host = a.takeWhile { it != '/' && it != '?' && it != '#' } // or the bare words of a search
        val asked = a.substringAfter('?', "").substringBefore('#').split('&')
            .filter { it.substringBefore('=') in SEARCH_KEYS }
            .joinToString(" ") { decode(it.substringAfter('=')) }
        return "$host $asked".split(SPLIT).any { it in SOFT }
    }

    /** Browsers whose address bar is watched. */
    val BROWSERS = setOf(
        "com.android.chrome", "com.chrome.beta", "com.mi.globalbrowser", "com.android.browser", "org.mozilla.firefox",
        "org.mozilla.focus", "com.microsoft.emmx", "com.opera.browser", "com.opera.mini.native", "com.brave.browser",
        "com.duckduckgo.mobile.android", "com.sec.android.app.sbrowser", "com.vivaldi.browser", "com.kiwibrowser.browser",
        "com.UCMobile.intl", "com.yandex.browser",
    )

    /**
     * Search apps that are not browsers but show the web all the same: watched like browsers,
     * and closed with them at night.
     */
    val SEARCH_APPS = setOf(
        "com.google.android.googlequicksearchbox", "com.google.android.apps.searchlite", "com.microsoft.bing",
        "com.yandex.searchapp", "ru.yandex.searchplugin", "com.yandex.browser.lite", "com.mi.android.globalminusscreen",
    )

    /** Apps that exist to get around filters; closed outright while the lock is on. */
    val BYPASS_APPS = setOf(
        // Tor.
        "org.torproject.torbrowser", "org.torproject.android",
        // Browsers that fetch pages through their own servers or a built-in VPN, which goes
        // around the DNS filter no matter what the phone is set to.
        "com.opera.browser", "com.opera.browser.beta", "com.opera.gx", "com.opera.mini.native",
        "com.opera.mini.native.beta", "com.opera.browser.vpn", "com.UCMobile.intl", "com.uc.browser.en",
        "com.cloudmosa.puffinFree", "com.cloudmosa.puffin", "com.aloha.browser", "com.alohamobile.browser",
        "com.psiphon3", "com.psiphon3.subscription", "org.getlantern.lantern", "com.epicbrowser.epic",
    )

    /** Where the settings that could remove the lock live. */
    val SETTINGS_APPS = setOf(
        "com.android.settings", "com.miui.securitycenter", "com.google.android.packageinstaller",
        "com.android.packageinstaller", "com.miui.packageinstaller", "com.miui.home", "com.mi.android.globallauncher",
        // Xiaomi's other doors to uninstalling: its installer for the global ROM and the cleaner.
        "com.miui.global.packageinstaller", "com.miui.cleanmaster", "com.miui.cleaner",
        // Its app store, which lists apps to uninstall, and the second space.
        "com.xiaomi.mipicks", "com.xiaomi.market", "com.miui.securitycore",
    )
}
