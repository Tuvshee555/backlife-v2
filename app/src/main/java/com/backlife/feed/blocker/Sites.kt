package com.backlife.feed.blocker

/**
 * The websites of the watched apps. In a browser they are the whole feed with nothing
 * covering it, so browsers are not allowed to show them at any hour.
 *
 * Let through: signing in (other sites use "Continue with Facebook/Google", and Google's own
 * sign-in passes through accounts.youtube.com), and the link forwarders the apps send
 * outside links through.
 */
object Sites {
    private val DOMAINS = listOf("youtube.com", "youtu.be", "instagram.com", "facebook.com", "fb.com", "fb.watch", "tiktok.com")
    private val PASS_HOSTS = setOf("accounts.youtube.com", "l.facebook.com", "lm.facebook.com", "l.instagram.com")
    /** First words of a path that are let through, as whole words: "/login.php" yes, "/loginov" no. */
    private val PASS_WORDS = setOf(
        "login", "oauth", "dialog", "recover", "checkpoint", "accounts", "redirect", "privacy", "help", "legal",
        "signin", "two_factor", "challenge",
    )
    private val SCHEME = Regex("^[a-z][a-z0-9+.-]*://")
    private val VERSION = Regex("v\\d+(\\.\\d+)?")

    // Image and video search: pages of pictures, where a filtered search still shows plenty.
    private val MEDIA_SEARCH = listOf(
        Regex("(^|\\.)google\\.[a-z.]+/.*[?&](tbm=(isch|vid)|udm=(2|7|39))(&|#|$)"),
        Regex("(^|\\.)google\\.[a-z.]+/(imghp|videohp)"),
        Regex("(^|\\.)bing\\.com/(images|videos)"),
        Regex("(^|\\.)duckduckgo\\.com/.*[?&]iax?=(images|videos)"),
        Regex("(^|\\.)yandex\\.[a-z.]+/(images|video)"),
        Regex("(^|\\.)(images|video)\\.search\\.yahoo\\.com"),
        Regex("(^|\\.)search\\.brave\\.com/(images|videos)"),
        Regex("(^|\\.)(ecosia\\.org|ya\\.ru)/(images|video)"),
        Regex("(^|\\.)(startpage|qwant)\\.com/.*[?&](cat|t)=(images|videos?)"),
    )

    // Pages fetched by another server, which the DNS filter never gets to see: Google's
    // translated copies of sites, and the best-known web proxy.
    private val RELAYS = Regex("^[^/?]*\\.translate\\.goog([/:?]|$)|^([^/?]*\\.)?croxyproxy\\.|[?&]__cpo=")

    /** Is [address] somebody else's copy of a page? */
    fun relayed(address: String): Boolean = RELAYS.containsMatchIn(address.trim().lowercase().replaceFirst(SCHEME, ""))

    /** Words being searched, not an address. (After the "?" of an address a space is possible.) */
    private fun isWords(a: String) = a.isEmpty() || a.substringBefore('?').any { it.isWhitespace() }

    /** Is [address] the pictures or videos tab of a search engine? */
    fun mediaSearch(address: String): Boolean {
        val a = address.trim().lowercase().replaceFirst(SCHEME, "")
        if (isWords(a)) return false
        return MEDIA_SEARCH.any { it.containsMatchIn(a) }
    }

    /** [address] is what a browser's address bar shows: with or without https://, maybe only the host. */
    fun blocked(address: String): Boolean {
        var a = address.trim().lowercase()
        if (isWords(a)) return false
        a = a.replaceFirst(SCHEME, "") // only a leading "https://", not one inside the address
        val host = a.takeWhile { it != '/' && it != '?' && it != '#' && it != ':' }.removeSuffix(".")
        if (host in PASS_HOSTS) return false
        if (DOMAINS.none { host == it || host.endsWith(".$it") }) return false
        val rest = a.substring(minOf(a.length, a.indexOf(host) + host.length))
        // The first part of the path decides: "/login.php", "/accounts/login". Facebook puts a
        // version in front of its sign-in dialog ("/v19.0/dialog/oauth"), which is skipped.
        val parts = rest.substringBefore('?').substringBefore('#').split('/').filter { it.isNotEmpty() }
        val first = (if (parts.isNotEmpty() && VERSION.matches(parts[0])) parts.getOrNull(1) else parts.getOrNull(0)) ?: return true
        return !(first == "l.php" || first.substringBefore('.') in PASS_WORDS)
    }
}
