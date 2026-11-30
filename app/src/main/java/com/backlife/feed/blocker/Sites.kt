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
    private val DOMAINS = listOf("youtube.com", "youtu.be", "instagram.com", "facebook.com", "fb.com", "fb.watch")
    private val PASS_HOSTS = setOf("accounts.youtube.com", "l.facebook.com", "lm.facebook.com", "l.instagram.com")
    private val PASS_PATHS = listOf(
        "/login", "/oauth", "/dialog/", "/recover", "/checkpoint", "/accounts/", "/redirect", "/l.php",
        "/privacy", "/help", "/legal", "/signin", "/two_factor", "/challenge",
    )

    /** [address] is what a browser's address bar shows: with or without https://, maybe only the host. */
    fun blocked(address: String): Boolean {
        var a = address.trim().lowercase()
        if (a.isEmpty() || a.any { it.isWhitespace() }) return false // words being searched, not an address
        a = a.substringAfter("://")
        val host = a.takeWhile { it != '/' && it != '?' && it != '#' && it != ':' }.removeSuffix(".")
        if (host in PASS_HOSTS) return false
        if (DOMAINS.none { host == it || host.endsWith(".$it") }) return false
        val rest = a.substring(minOf(a.length, a.indexOf(host) + host.length))
        val path = rest.substringBefore('?').substringBefore('#')
        return PASS_PATHS.none { it in path }
    }
}
