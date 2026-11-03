package com.backlife.feed.web

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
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
        val scheme = url.scheme?.lowercase()
        if (scheme == "http" || scheme == "https") {
            if (f.network.allowsHost(url.host)) return false
            // Anything off-network opens in the real browser so the tab stays focused.
            openExternal(url)
            return true
        }
        if (scheme == "intent") {
            // intent:// links (e.g. "open in app" banners): ignore, stay on the web version.
            return true
        }
        // mailto:, tel:, etc.
        openExternal(url)
        return true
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
