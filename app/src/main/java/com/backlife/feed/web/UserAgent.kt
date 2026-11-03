package com.backlife.feed.web

import android.webkit.WebSettings

/**
 * Clean Chrome user-agents. The stock WebView UA carries "; wv", the device model and
 * "Version/4.0", which Facebook and Google treat as an embedded browser and then degrade or
 * block login. A plain Chrome UA with the WebView's real Chrome version behaves normally.
 */
object UserAgent {
    private val CHROME_VERSION = Regex("Chrome/(\\d+)")

    private fun chromeMajor(settings: WebSettings): String =
        CHROME_VERSION.find(settings.userAgentString)?.groupValues?.get(1) ?: "130"

    fun mobile(settings: WebSettings): String {
        val v = chromeMajor(settings)
        return "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$v.0.0.0 Mobile Safari/537.36"
    }

    fun desktop(settings: WebSettings): String {
        val v = chromeMajor(settings)
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$v.0.0.0 Safari/537.36"
    }
}
