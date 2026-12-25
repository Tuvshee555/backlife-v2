package com.backlife.feed.web

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
import android.view.View
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

class FeedWebViewClient(private val f: NetworkFragment) : WebViewClient() {

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url
        return when (url.scheme?.lowercase()) {
            "http", "https" -> {
                if (f.network.allowsHost(url.host)) {
                    false
                } else {
                    // Off-network links open in the real browser so the tab stays focused.
                    openExternal(url)
                    true
                }
            }
            // Only these may leave the app. Everything else (intent://, youtube://, fb://,
            // vnd.youtube:, market://...) is the site trying to push you into the native app.
            "mailto", "tel", "sms", "geo" -> { openExternal(url); true }
            else -> true
        }
    }

    private fun openExternal(url: Uri) {
        try {
            f.startActivity(Intent(Intent.ACTION_VIEW, url))
        } catch (_: Exception) {
        }
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        f.setProgress(5)
        f.inject()
    }

    override fun onPageCommitVisible(view: WebView, url: String?) {
        f.inject()
    }

    override fun onPageFinished(view: WebView, url: String?) {
        f.setProgress(100)
        f.inject()
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
        // SPA navigations land here; the engine is idempotent so this is cheap.
        f.inject()
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        f.recreateWebView()
        return true
    }
}

class FeedChromeClient(private val f: NetworkFragment) : WebChromeClient() {

    override fun onProgressChanged(view: WebView, newProgress: Int) {
        f.setProgress(newProgress)
    }

    /** window.open / target=_blank: capture the URL and load it in the tab instead of a popup. */
    override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
        val temp = WebView(view.context)
        temp.settings.javaScriptEnabled = true
        temp.settings.userAgentString = view.settings.userAgentString
        temp.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                f.openInThisTab(request.url.toString())
                v.destroy()
                return true
            }

            // Unhandled, this would end the whole app, the blocker with it.
            override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                v.destroy()
                return true
            }
        }
        (resultMsg.obj as WebView.WebViewTransport).webView = temp
        resultMsg.sendToTarget()
        return true
    }

    override fun onShowFileChooser(
        webView: WebView,
        filePathCallback: ValueCallback<Array<Uri>>,
        fileChooserParams: FileChooserParams,
    ): Boolean = f.openFileChooser(filePathCallback, fileChooserParams)

    override fun onPermissionRequest(request: PermissionRequest) {
        f.handlePermissionRequest(request)
    }

    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
        f.showCustomView(view, callback)
    }

    override fun onHideCustomView() {
        f.hideCustomView()
    }
}
