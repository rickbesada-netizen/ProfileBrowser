package com.example.profilebrowser

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.HttpAuthHandler
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.Profile

/** One open profile: its WebView plus the state that the toolbar shows. */
@SuppressLint("SetJavaScriptEnabled")
class BrowserSession(
    activity: Activity,
    val profile: BrowserProfile,
    private val pickFiles: (WebChromeClient.FileChooserParams, ValueCallback<Array<Uri>>) -> Boolean,
    private val onMessage: (String) -> Unit,
    private val onCrashed: () -> Unit,
) {
    class AuthRequest(val host: String, val realm: String, val handler: HttpAuthHandler)

    val webView = WebView(activity)
    private val webProfile: Profile

    var url by mutableStateOf("")
        private set
    var progress by mutableIntStateOf(100)
        private set
    var canGoBack by mutableStateOf(false)
        private set
    var canGoForward by mutableStateOf(false)
        private set
    var authRequest by mutableStateOf<AuthRequest?>(null)
        private set
    var blockTrackers by mutableStateOf(profile.blockTrackers)
        private set
    var blockThirdPartyCookies by mutableStateOf(profile.blockThirdPartyCookies)
        private set
    var blockedRequestCount by mutableIntStateOf(0)
        private set
    var blockedHosts by mutableStateOf<List<String>>(emptyList())
        private set

    init {
        webProfile = WebProfiles.attach(webView, profile.storageId)
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            // Refuse insecure HTTP subresources inside otherwise secure HTTPS pages.
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            // Use Android WebView's built-in Safe Browsing checks for known dangerous sites.
            safeBrowsingEnabled = true
        }
        // Third-party cookies are disabled by default and can be changed per profile.
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, !blockThirdPartyCookies)
        WebProfiles.applyDevice(webView, profile.device, profile.fingerprint)
        webView.webViewClient = Client()
        webView.webChromeClient = Chrome()
        webView.setDownloadListener { _, _, _, _, _ ->
            onMessage("Downloads aren't supported yet")
        }
        load(profile.startUrl)
    }

    fun load(input: String) = webView.loadUrl(UrlInput.toUrl(input))

    /** Apply privacy controls immediately to this active profile. */
    fun updatePrivacySettings(trackers: Boolean, thirdPartyCookies: Boolean) {
        blockTrackers = trackers
        blockThirdPartyCookies = thirdPartyCookies
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, !thirdPartyCookies)
    }

    fun answerAuth(username: String, password: String) {
        authRequest?.handler?.proceed(username, password)
        authRequest = null
    }

    fun cancelAuth() {
        authRequest?.handler?.cancel()
        authRequest = null
    }

    fun pause() {
        webView.onPause()
        webProfile.cookieManager.flush()
    }

    fun resume() = webView.onResume()

    fun detach() {
        (webView.parent as? ViewGroup)?.removeView(webView)
    }

    fun close() {
        cancelAuth()
        webProfile.cookieManager.flush()
        detach()
        webView.stopLoading()
        webView.destroy()
    }

    private inner class Client : WebViewClient() {
        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? {
            val requestedUrl = request.url.toString()
            if (blockTrackers && TrackerProtection.shouldBlock(requestedUrl)) {
                blockedRequestCount += 1
                val host = TrackerProtection.host(requestedUrl)
                if (host != null && host !in blockedHosts) {
                    blockedHosts = (blockedHosts + host).takeLast(12)
                }
                return TrackerProtection.blockedResponse()
            }
            return super.shouldInterceptRequest(view, request)
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val target = request.url.toString()
            if (UrlInput.isWeb(target) || target == "about:blank") return false
            // intent:, market: and similar links would leave this profile, so they are blocked.
            if (request.isForMainFrame) onMessage("Blocked a link to another app")
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            this@BrowserSession.url = url
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            this@BrowserSession.url = url
            canGoBack = view.canGoBack()
            canGoForward = view.canGoForward()
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError,
        ) {
            if (request.isForMainFrame) onMessage("Couldn't load the page: ${error.description}")
        }

        override fun onReceivedHttpAuthRequest(
            view: WebView,
            handler: HttpAuthHandler,
            host: String,
            realm: String,
        ) {
            val proxy = profile.proxy
            val fromProxy = proxy != null && proxy.username.isNotEmpty() &&
                host.trim('[', ']').equals(proxy.host.trim('[', ']'), ignoreCase = true)
            // useHttpAuthUsernamePassword() is false once the saved details were rejected.
            if (fromProxy && handler.useHttpAuthUsernamePassword()) {
                handler.proceed(proxy.username, proxy.password)
            } else {
                cancelAuth()
                authRequest = AuthRequest(host, realm, handler)
            }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            onCrashed()
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            progress = newProgress
            canGoBack = view.canGoBack()
            canGoForward = view.canGoForward()
        }

        override fun onShowFileChooser(
            view: WebView,
            callback: ValueCallback<Array<Uri>>,
            params: FileChooserParams,
        ): Boolean = pickFiles(params, callback)
    }
}
