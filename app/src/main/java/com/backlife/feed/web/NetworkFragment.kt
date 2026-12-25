package com.backlife.feed.web

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.URLUtil
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.webkit.ScriptHandler
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.backlife.feed.MainActivity
import com.backlife.feed.Network
import com.backlife.feed.R
import com.backlife.feed.blocker.NightBlock
import com.backlife.feed.databinding.FragmentNetworkBinding
import com.backlife.feed.filters.FilterScript
import com.backlife.feed.prefs.Prefs
import com.backlife.feed.usage.Usage
import java.io.File
import java.time.LocalDate

/** One tab: a WebView for a single network with the filter script injected. */
class NetworkFragment : Fragment() {

    private var _b: FragmentNetworkBinding? = null
    private val b get() = _b!!

    lateinit var network: Network
        private set

    private var webView: WebView? = null
    private var loadedOnce = false
    private var lastScript: String? = null
    private var startScript: ScriptHandler? = null
    private var desktopScript: ScriptHandler? = null

    // ---- file upload
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var cameraUri: Uri? = null
    private val fileChooser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val cb = fileCallback ?: return@registerForActivityResult
        fileCallback = null
        val result: Array<Uri>? = if (res.resultCode == Activity.RESULT_OK) {
            val data = res.data
            when {
                data?.clipData != null -> {
                    val cd = data.clipData!!
                    Array(cd.itemCount) { cd.getItemAt(it).uri }
                }
                data?.data != null -> arrayOf(data.data!!)
                cameraUri != null -> arrayOf(cameraUri!!)
                else -> null
            }
        } else null
        cameraUri = null
        cb.onReceiveValue(result)
    }

    // ---- in-page camera / microphone
    private var pendingPermission: PermissionRequest? = null
    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val req = pendingPermission ?: return@registerForActivityResult
        pendingPermission = null
        val allowed = req.resources.filter { res ->
            androidPermissionsFor(res).all { grants[it] == true || hasPermission(it) }
        }
        if (allowed.isEmpty()) req.deny() else req.grant(allowed.toTypedArray())
    }

    // ---- usage ticking
    private val handler = Handler(Looper.getMainLooper())
    private var ticking = false
    private val tick = object : Runnable {
        override fun run() {
            if (!ticking) return
            if (!isOverLimitShown()) Usage.add(network, 1)
            checkLimit()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        network = Network.byId(requireArguments().getString(ARG)) ?: Network.INSTAGRAM
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentNetworkBinding.inflate(inflater, container, false)
        createWebView()
        return b.root
    }

    override fun onDestroyView() {
        destroyWebView()
        _b = null
        super.onDestroyView()
    }

    // ------------------------------------------------------------------ WebView setup

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView() {
        val ctx = requireContext()
        val wv = WebView(ctx)
        webView = wv
        wv.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        b.webContainer.addView(wv)

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = network.desktop
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            // Login flows (Facebook, Google) sometimes open popups; route them into this view.
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            userAgentString = if (network.desktop) UserAgent.desktop(this) else UserAgent.mobile(this)
        }
        applyDarkMode(wv)

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, true)
        }

        wv.webViewClient = FeedWebViewClient(this)
        wv.webChromeClient = FeedChromeClient(this)
        wv.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            try {
                val req = DownloadManager.Request(Uri.parse(url))
                req.setMimeType(mimeType)
                req.addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url))
                req.addRequestHeader("User-Agent", userAgent)
                val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
                req.setTitle(name)
                req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                (ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
            } catch (_: Exception) {
            }
        }

        // Register the filter engine before the first load so it runs at document start.
        val script = FilterScript.build(network)
        registerStartScript(wv, script)
        lastScript = script

        loadedOnce = true
        wv.loadUrl(network.homeUrl)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        webView?.let { applyDarkMode(it) }
    }

    private fun destroyWebView() {
        startScript = null
        desktopScript = null
        lastScript = null
        webView?.let {
            b.webContainer.removeView(it)
            it.stopLoading()
            it.webChromeClient = null
            it.destroy()
        }
        webView = null
    }

    /** Called after a renderer crash: rebuild the view in place. */
    fun recreateWebView() {
        if (_b == null) return
        destroyWebView()
        createWebView()
    }

    @Suppress("DEPRECATION")
    private fun applyDarkMode(wv: WebView) {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(wv.settings, night)
        } else if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            WebSettingsCompat.setForceDark(wv.settings, if (night) WebSettingsCompat.FORCE_DARK_ON else WebSettingsCompat.FORCE_DARK_OFF)
        }
    }

    // ------------------------------------------------------------------ filter injection

    /** Inject (or update) the filter engine. Safe to call often; the page-side engine is idempotent. */
    fun inject() {
        val wv = webView ?: return
        val script = FilterScript.build(network)
        if (script != lastScript) registerStartScript(wv, script)
        lastScript = script
        wv.evaluateJavascript(script, null)
    }

    /** Re-inject only when settings changed since the last injection. */
    fun refreshIfChanged() {
        val wv = webView ?: return
        val script = FilterScript.build(network)
        if (script != lastScript) {
            registerStartScript(wv, script)
            lastScript = script
            wv.evaluateJavascript(script, null)
        }
    }

    /**
     * Run the engine before any page script, on every navigation, so blocked content never
     * flashes. Falls back silently on old WebViews; evaluateJavascript still covers them.
     */
    private fun registerStartScript(wv: WebView, script: String) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        try {
            startScript?.remove()
            startScript = WebViewCompat.addDocumentStartJavaScript(wv, script, setOf("*"))
            if (network.desktop && desktopScript == null) {
                desktopScript = WebViewCompat.addDocumentStartJavaScript(wv, DESKTOP_FIT, setOf("*"))
            }
        } catch (_: Exception) {
            startScript = null
        }
    }

    /** Opens a URL that a page tried to open in a new window (popup) inside this tab. */
    fun openInThisTab(url: String) {
        val wv = webView ?: return
        val host = Uri.parse(url).host
        if (network.allowsHost(host)) wv.loadUrl(url) else {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) {}
        }
    }

    // ------------------------------------------------------------------ navigation helpers

    fun goBack(): Boolean {
        val wv = webView ?: return false
        if (wv.canGoBack()) { wv.goBack(); return true }
        return false
    }

    fun goHomeOrReload() {
        val wv = webView ?: return
        val atHome = wv.url?.let { Uri.parse(it).path.let { p -> p.isNullOrEmpty() || p == "/" || p == Uri.parse(network.homeUrl).path } } ?: true
        if (atHome) wv.reload() else wv.loadUrl(network.homeUrl)
    }

    fun setProgress(p: Int) {
        val pb = _b?.progress ?: return
        if (p in 1..99) { pb.visibility = View.VISIBLE; pb.progress = p } else pb.visibility = View.GONE
    }

    // ------------------------------------------------------------------ lifecycle / usage

    override fun onResume() {
        super.onResume()
        if (!isHidden) webView?.onResume()
        refreshIfChanged()
        checkLimit()
        if (!isHidden) startTicking()
    }

    override fun onPause() {
        stopTicking()
        CookieManager.getInstance().flush()
        webView?.onPause()
        super.onPause()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (hidden) {
            stopTicking()
            webView?.onPause()
        } else {
            webView?.onResume()
            refreshIfChanged()
            checkLimit()
            startTicking()
        }
    }

    private fun startTicking() {
        if (ticking) return
        ticking = true
        handler.postDelayed(tick, 1000)
    }

    private fun stopTicking() {
        ticking = false
        handler.removeCallbacks(tick)
    }

    private fun isOverLimitShown(): Boolean = _b?.limitOverlay?.visibility == View.VISIBLE

    private fun checkLimit() {
        val bb = _b ?: return
        val night = NightBlock.isNight()
        val over = Usage.overLimit(network)
        if (night || over) {
            // A video in full screen lies over the notice; and coming back to the app starts
            // the page again, so it is paused every time, not only when the notice appears.
            if (!isHidden) (activity as? MainActivity)?.exitFullscreen()
            webView?.onPause()
            if (!isOverLimitShown()) {
                if (night) {
                    bb.limitTitle.text = getString(R.string.night_title)
                    bb.limitBody.text = getString(R.string.night_body, NightBlock.ENDS)
                } else {
                    Usage.markExceeded(LocalDate.now())
                    bb.limitTitle.text = getString(R.string.limit_title, network.label)
                    bb.limitBody.text = getString(R.string.limit_body, Prefs.limitMinutes(network))
                }
                bb.limitOverlay.visibility = View.VISIBLE
            }
        } else if (isOverLimitShown()) {
            bb.limitOverlay.visibility = View.GONE
            if (!isHidden) webView?.onResume()
        }
    }

    // ------------------------------------------------------------------ file chooser + permissions

    fun openFileChooser(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
        fileCallback?.onReceiveValue(null)
        fileCallback = callback
        cameraUri = null
        val ctx = requireContext()

        val content = try { params.createIntent() } catch (_: Exception) { Intent(Intent.ACTION_GET_CONTENT).apply { type = "*/*" } }
        content.addCategory(Intent.CATEGORY_OPENABLE)
        if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
            content.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }

        val extras = ArrayList<Intent>()
        if (hasPermission(Manifest.permission.CAMERA)) {
            try {
                val dir = File(ctx.cacheDir, "camera").apply { mkdirs() }
                val f = File(dir, "IMG_${System.currentTimeMillis()}.jpg")
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
                cameraUri = uri
                val cam = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
                cam.putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri)
                cam.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                extras.add(cam)
            } catch (_: Exception) {
                cameraUri = null
            }
        }

        val chooser = Intent.createChooser(content, null)
        if (extras.isNotEmpty()) chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, extras.toTypedArray())
        return try {
            fileChooser.launch(chooser)
            true
        } catch (_: Exception) {
            fileCallback = null
            false
        }
    }

    fun handlePermissionRequest(request: PermissionRequest) {
        val needed = request.resources.flatMap { androidPermissionsFor(it) }.distinct()
        if (needed.isEmpty()) { request.deny(); return }
        val missing = needed.filter { !hasPermission(it) }
        if (missing.isEmpty()) {
            request.grant(request.resources)
        } else {
            pendingPermission?.deny()
            pendingPermission = request
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun androidPermissionsFor(resource: String): List<String> = when (resource) {
        PermissionRequest.RESOURCE_VIDEO_CAPTURE -> listOf(Manifest.permission.CAMERA)
        PermissionRequest.RESOURCE_AUDIO_CAPTURE -> listOf(Manifest.permission.RECORD_AUDIO)
        else -> emptyList()
    }

    private fun hasPermission(p: String) =
        ContextCompat.checkSelfPermission(requireContext(), p) == PackageManager.PERMISSION_GRANTED

    // ------------------------------------------------------------------ fullscreen

    fun showCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
        (activity as? MainActivity)?.enterFullscreen(view) { callback.onCustomViewHidden() }
    }

    fun hideCustomView() {
        (activity as? MainActivity)?.exitFullscreen()
    }

    companion object {
        private const val ARG = "network"

        /**
         * Desktop sites have no viewport meta tag, so the WebView lays them out ~980px wide and
         * shrinks them. Adding one makes the page use the phone's real width, which on
         * messenger.com gives a usable single-column layout.
         */
        private val DESKTOP_FIT = """
            (function () {
              function add() {
                if (!document.head) return false;
                var m = document.querySelector('meta[name="viewport"]');
                if (!m) { m = document.createElement('meta'); m.name = 'viewport'; document.head.appendChild(m); }
                m.content = 'width=device-width, initial-scale=1, maximum-scale=3';
                return true;
              }
              if (!add()) new MutationObserver(function (_, o) { if (add()) o.disconnect(); }).observe(document.documentElement, { childList: true, subtree: true });
            })();
        """.trimIndent()
        fun newInstance(n: Network) = NetworkFragment().apply {
            arguments = Bundle().apply { putString(ARG, n.id) }
        }
    }
}
