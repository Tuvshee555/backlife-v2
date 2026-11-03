package com.backlife.feed

/** A social network tab. Each one is a WebView pointed at the network's website. */
enum class Network(
    val id: String,
    val label: String,
    val homeUrl: String,
    /** Hosts allowed to load inside the tab; anything else opens in the system browser. */
    val hosts: List<String>,
    /**
     * Pretend to be a desktop browser. Needed for Messenger: the mobile site refuses to show
     * messages and tells you to install the app, the desktop site works fine.
     */
    val desktop: Boolean = false,
) {
    INSTAGRAM(
        "instagram", "Instagram", "https://www.instagram.com/direct/inbox/",
        listOf("instagram.com", "cdninstagram.com", "facebook.com", "fbcdn.net", "fbsbx.com"),
    ),
    YOUTUBE(
        "youtube", "YouTube", "https://m.youtube.com/feed/you",
        listOf(
            "youtube.com", "youtu.be", "youtube-nocookie.com", "google.com", "googlevideo.com",
            "ggpht.com", "ytimg.com", "googleusercontent.com", "gstatic.com", "googleapis.com",
        ),
    ),
    FACEBOOK(
        "facebook", "Facebook", "https://m.facebook.com/",
        listOf("facebook.com", "fb.com", "fbcdn.net", "fbsbx.com", "messenger.com", "fb.watch"),
    ),
    MESSENGER(
        "messenger", "Messages", "https://www.messenger.com/",
        listOf("messenger.com", "facebook.com", "fb.com", "fbcdn.net", "fbsbx.com"),
        desktop = true,
    );

    fun allowsHost(host: String?): Boolean {
        if (host.isNullOrEmpty()) return false
        val h = host.lowercase()
        return hosts.any { h == it || h.endsWith(".$it") }
    }

    companion object {
        fun byId(id: String?): Network? = entries.firstOrNull { it.id == id }
    }
}
