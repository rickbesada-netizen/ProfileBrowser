package com.example.profilebrowser

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.app.DownloadManager
import android.app.Activity
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.view.ViewGroup
import android.webkit.HttpAuthHandler
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.URLUtil
import androidx.core.content.ContextCompat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.Profile
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import org.json.JSONTokener
import java.util.UUID

data class FingerprintDiagnostic(val label: String, val value: String)

data class SiteCookie(val name: String)

/** One independent page inside an open browser profile. */
class BrowserTab internal constructor(val id: String, val webView: WebView) {
    var url by mutableStateOf("")
        internal set
    var progress by mutableIntStateOf(100)
        internal set
    var canGoBack by mutableStateOf(false)
        internal set
    var canGoForward by mutableStateOf(false)
        internal set
}

/** One open profile: its tabs share this profile's cookies, storage, proxy and privacy settings. */
@SuppressLint("SetJavaScriptEnabled")
class BrowserSession(
    private val activity: Activity,
    val profile: BrowserProfile,
    private val pickFiles: (WebChromeClient.FileChooserParams, ValueCallback<Array<Uri>>) -> Boolean,
    private val onMessage: (String) -> Unit,
    private val onCrashed: () -> Unit,
    private val resolveProfileForUrl: (String) -> BrowserProfile? = { null },
    private val onRouteToProfile: (BrowserProfile) -> Unit = {},
) {
    class AuthRequest(val host: String, val realm: String, val handler: HttpAuthHandler)

    private lateinit var webProfile: Profile
    private val downloadEngine = ProfileDownloadEngine(activity, profile)
    val downloads get() = downloadEngine.items
    fun pauseDownload(id: String) = downloadEngine.pause(id)
    fun resumeDownload(id: String) = downloadEngine.resume(id)
    fun cancelDownload(id: String) = downloadEngine.cancel(id)
    var tabs by mutableStateOf<List<BrowserTab>>(emptyList())
        private set
    var activeTabId by mutableStateOf("")
        private set
    private val activeTab: BrowserTab get() = tabs.first { it.id == activeTabId }
    val webView: WebView get() = activeTab.webView
    val url: String get() = activeTab.url
    val currentOrigin: String? get() = SitePermissionRule.normaliseOrigin(url)

    /** Lists cookie names visible to the active profile for the current website. Values stay hidden. */
    fun currentSiteCookies(): List<SiteCookie> {
        val target = url.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }
            ?: return emptyList()
        val header = webProfile.cookieManager.getCookie(target) ?: return emptyList()
        return header.split(';')
            .mapNotNull { part ->
                val name = part.substringBefore('=').trim()
                if (name.isNotEmpty() && COOKIE_NAME_PATTERN.matches(name)) SiteCookie(name) else null
            }
            .distinctBy { it.name }
            .sortedBy { it.name.lowercase() }
    }

    /**
     * Best-effort deletion for a cookie at the current URL's default path.
     * WebView does not expose cookie path/domain/HttpOnly metadata, so path-specific and
     * HttpOnly cookies may require clearing the whole site's data instead.
     */
    fun removeCurrentSiteCookie(name: String, onComplete: (Boolean) -> Unit) {
        if (!COOKIE_NAME_PATTERN.matches(name)) {
            onComplete(false)
            return
        }
        val target = url.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }
        if (target == null) {
            onComplete(false)
            return
        }
        webProfile.cookieManager.setCookie(target, "$name=; Max-Age=0; Path=/") { success ->
            webProfile.cookieManager.flush()
            onComplete(success)
        }
    }

    private companion object {
        val COOKIE_NAME_PATTERN = Regex("""^[!#$%&'*+.^_`|~0-9A-Za-z-]+$""")
    }
    var sitePermissionRules by mutableStateOf(profile.sitePermissions)
        private set
    val progress: Int get() = activeTab.progress
    val canGoBack: Boolean get() = activeTab.canGoBack
    val canGoForward: Boolean get() = activeTab.canGoForward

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
    var fingerprintDiagnostics by mutableStateOf<List<FingerprintDiagnostic>>(emptyList())
        private set
    private var pendingWebPermission: android.webkit.PermissionRequest? = null
    private var pendingWebResources: Array<String> = emptyArray()
    private var pendingGeo: Pair<String, android.webkit.GeolocationPermissions.Callback>? = null

    /** Reads the fingerprint signals exposed to the currently loaded page. This is diagnostic only. */
    fun runFingerprintDiagnostics() {
        val script = """
            (function () {
              const n = navigator;
              let webgl = "Unavailable", webglVendor = "Unavailable", webglCaps = "Unavailable";
              try {
                const canvas = document.createElement("canvas");
                const gl = canvas.getContext("webgl") || canvas.getContext("experimental-webgl");
                const ext = gl && gl.getExtension("WEBGL_debug_renderer_info");
                webgl = ext ? gl.getParameter(ext.UNMASKED_RENDERER_WEBGL) : (gl ? "Renderer hidden" : "Unavailable");
                webglVendor = ext ? gl.getParameter(ext.UNMASKED_VENDOR_WEBGL) : "Not exposed";
                webglCaps = gl ? String(gl.getParameter(gl.MAX_TEXTURE_SIZE)) : "Unavailable";
              } catch (e) { webgl = "Unavailable"; }
              let canvasSignal = "Unavailable";
              try {
                const c = document.createElement("canvas"), x = c.getContext("2d");
                c.width = 120; c.height = 32;
                x.textBaseline = "top"; x.font = "14px Arial";
                x.fillStyle = "#f60"; x.fillRect(2, 2, 40, 20);
                x.fillStyle = "#069"; x.fillText("Profile Browser 🔎", 4, 4);
                const pixels = x.getImageData(0, 0, 120, 32).data;
                let hash = 2166136261;
                for (let i = 0; i < pixels.length; i += 7) hash = Math.imul(hash ^ pixels[i], 16777619);
                canvasSignal = (hash >>> 0).toString(16);
              } catch (e) { canvasSignal = "Blocked"; }
              const hints = n.userAgentData
                ? n.userAgentData.platform + " · " + n.userAgentData.brands.map(function (b) { return b.brand + " " + b.version; }).join(", ")
                : "Not exposed by WebView";
              const ua = n.userAgent || "";
              const platform = n.platform || "";
              let uaPlatformCheck = "No obvious mismatch";
              if (/Android/i.test(ua) && !/Android|Linux/i.test(platform)) uaPlatformCheck = "Potential mismatch: Android UA vs " + platform;
              if (/Windows/i.test(ua) && !/Win/i.test(platform)) uaPlatformCheck = "Potential mismatch: Windows UA vs " + platform;
              if (/iPhone|iPad|iPod/i.test(ua) && !/iPhone|iPad|iPod|Mac/i.test(platform)) uaPlatformCheck = "Potential mismatch: Apple mobile UA vs " + platform;
              const languageCheck = n.languages && n.languages.length && n.languages[0] !== n.language
                ? "Potential mismatch: language differs from first language entry"
                : "Consistent";
              const storage = function (key) { try { return String(!!window[key]); } catch (e) { return "Blocked"; } };
              const connection = n.connection || n.mozConnection || n.webkitConnection;
              return JSON.stringify({
                userAgent: n.userAgent || "Unavailable",
                platform: n.platform || "Unavailable",
                clientHints: hints,
                language: n.language || "Unavailable",
                languages: (n.languages || []).join(", ") || "Unavailable",
                timezone: Intl.DateTimeFormat().resolvedOptions().timeZone || "Unavailable",
                timezoneOffset: String(new Date().getTimezoneOffset()),
                screen: window.screen ? window.screen.width + " × " + window.screen.height : "Unavailable",
                availableScreen: window.screen ? window.screen.availWidth + " × " + window.screen.availHeight : "Unavailable",
                colorDepth: window.screen ? String(window.screen.colorDepth) : "Unavailable",
                viewport: window.innerWidth + " × " + window.innerHeight,
                pixelRatio: String(window.devicePixelRatio || "Unavailable"),
                cores: String(n.hardwareConcurrency || "Unavailable"),
                memory: String(n.deviceMemory || "Not exposed"),
                touch: String(n.maxTouchPoints || 0),
                cookies: String(n.cookieEnabled),
                doNotTrack: String(n.doNotTrack || window.doNotTrack || "Not set"),
                plugins: String(n.plugins ? n.plugins.length : "Not exposed"),
                connection: connection ? [connection.effectiveType, connection.downlink, connection.rtt].join(" / ") : "Not exposed",
                localStorage: storage("localStorage"),
                sessionStorage: storage("sessionStorage"),
                indexedDB: storage("indexedDB"),
                canvas: canvasSignal,
                audioApi: String(!!(window.OfflineAudioContext || window.webkitOfflineAudioContext)),
                webgl: webgl,
                webglVendor: webglVendor,
                webglMaxTexture: webglCaps,
                orientation: screen.orientation ? (screen.orientation.type + " · " + screen.orientation.angle) : "Not exposed",
                colorScheme: window.matchMedia("(prefers-color-scheme: dark)").matches ? "dark" : "light",
                uaPlatformConsistency: uaPlatformCheck,
                languageConsistency: languageCheck
              });
            })()
        """.trimIndent()
        webView.evaluateJavascript(script) { raw ->
            val encoded = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull()
            val values = runCatching { JSONObject(encoded ?: "{}") }.getOrNull()
            if (values == null) {
                onMessage("Couldn't read fingerprint diagnostics from this page")
            } else {
                fingerprintDiagnostics = listOf(
                    FingerprintDiagnostic("User-Agent", values.optString("userAgent", "Unavailable")),
                    FingerprintDiagnostic("Platform", values.optString("platform", "Unavailable")),
                    FingerprintDiagnostic("Client Hints", values.optString("clientHints", "Unavailable")),
                    FingerprintDiagnostic("Language", values.optString("language", "Unavailable")),
                    FingerprintDiagnostic("Timezone", values.optString("timezone", "Unavailable")),
                    FingerprintDiagnostic("Screen", values.optString("screen", "Unavailable")),
                    FingerprintDiagnostic("Pixel ratio", values.optString("pixelRatio", "Unavailable")),
                    FingerprintDiagnostic("CPU cores", values.optString("cores", "Unavailable")),
                    FingerprintDiagnostic("Device memory", values.optString("memory", "Unavailable")),
                    FingerprintDiagnostic("Touch points", values.optString("touch", "Unavailable")),
                    FingerprintDiagnostic("WebGL renderer", values.optString("webgl", "Unavailable")),
                    FingerprintDiagnostic("WebGL vendor", values.optString("webglVendor", "Unavailable")),
                    FingerprintDiagnostic("WebGL max texture", values.optString("webglMaxTexture", "Unavailable")),
                    FingerprintDiagnostic("Canvas signal", values.optString("canvas", "Unavailable")),
                    FingerprintDiagnostic("Audio API", values.optString("audioApi", "Unavailable")),
                    FingerprintDiagnostic("Languages", values.optString("languages", "Unavailable")),
                    FingerprintDiagnostic("Timezone offset", values.optString("timezoneOffset", "Unavailable")),
                    FingerprintDiagnostic("Available screen", values.optString("availableScreen", "Unavailable")),
                    FingerprintDiagnostic("Screen colour depth", values.optString("colorDepth", "Unavailable")),
                    FingerprintDiagnostic("Viewport", values.optString("viewport", "Unavailable")),
                    FingerprintDiagnostic("Cookies enabled", values.optString("cookies", "Unavailable")),
                    FingerprintDiagnostic("Do Not Track", values.optString("doNotTrack", "Unavailable")),
                    FingerprintDiagnostic("Plugins", values.optString("plugins", "Unavailable")),
                    FingerprintDiagnostic("Network connection", values.optString("connection", "Unavailable")),
                    FingerprintDiagnostic("Local storage", values.optString("localStorage", "Unavailable")),
                    FingerprintDiagnostic("Session storage", values.optString("sessionStorage", "Unavailable")),
                    FingerprintDiagnostic("IndexedDB", values.optString("indexedDB", "Unavailable")),
                    FingerprintDiagnostic("Orientation", values.optString("orientation", "Unavailable")),
                    FingerprintDiagnostic("Colour scheme", values.optString("colorScheme", "Unavailable")),
                    FingerprintDiagnostic("UA / platform consistency", values.optString("uaPlatformConsistency", "Unavailable")),
                    FingerprintDiagnostic("Language consistency", values.optString("languageConsistency", "Unavailable")),
                )
            }
        }
    }

    init {
        val first = createTab()
        tabs = listOf(first)
        activeTabId = first.id
        if (profile.startUrl.isNotBlank()) load(profile.startUrl)
    }

    private fun createTab(): BrowserTab {
        val view = WebView(activity)
        val attachedProfile = WebProfiles.attach(view, profile.storageId)
        if (!::webProfile.isInitialized) webProfile = attachedProfile
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
        }
        webProfile.cookieManager.setAcceptThirdPartyCookies(view, !blockThirdPartyCookies)
        WebProfiles.applyDevice(view, profile.device, profile.fingerprint)
        val tab = BrowserTab(UUID.randomUUID().toString(), view)
        view.webViewClient = Client(tab)
        view.webChromeClient = Chrome(tab)
        view.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            startDownload(url, userAgent, contentDisposition, mimeType)
        }
        return tab
    }

    fun load(input: String) {
        val target = UrlInput.toUrl(input)
        val routed = resolveProfileForUrl(target)
        if (routed != null) onRouteToProfile(routed) else webView.loadUrl(target)
    }

    fun newTab(input: String = "") {
        val tab = createTab()
        tabs = tabs + tab
        activeTabId = tab.id
        if (input.isNotBlank()) load(input)
    }

    fun selectTab(id: String) {
        if (tabs.any { it.id == id } && id != activeTabId) {
            cancelAuth()
            activeTabId = id
        }
    }

    /** Replaces the current tab set with a saved collection, retaining this profile's WebView storage. */
    fun restoreTabs(saved: SavedBrowserSession) {
        val safeTabs = saved.tabs
            .filter { it.url.isBlank() || it.url.startsWith("https://", true) || it.url.startsWith("http://", true) }
            .take(30)
            .ifEmpty { listOf(SavedBrowserTab("New tab", "")) }
        cancelAuth()
        tabs.forEach { tab ->
            tab.webView.stopLoading()
            (tab.webView.parent as? ViewGroup)?.removeView(tab.webView)
            tab.webView.destroy()
        }
        val restored = safeTabs.map { savedTab ->
            createTab().also { tab ->
                if (savedTab.url.isNotBlank()) tab.webView.loadUrl(savedTab.url)
            }
        }
        tabs = restored
        activeTabId = restored[saved.activeTabIndex.coerceIn(0, restored.lastIndex)].id
    }


    fun closeActiveTab(onLastTab: () -> Unit) {
        if (tabs.size <= 1) {
            onLastTab()
            return
        }
        cancelAuth()
        val closingId = activeTabId
        val closing = activeTab
        closing.webView.stopLoading()
        (closing.webView.parent as? ViewGroup)?.removeView(closing.webView)
        closing.webView.destroy()
        tabs = tabs.filterNot { it.id == closingId }
        activeTabId = tabs.last().id
    }

    /** Enqueue a download using the profile's own proxy and cookies. */
    private fun startDownload(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
    ) {
        val uri = runCatching { Uri.parse(url) }.getOrNull()
        if (uri == null || uri.scheme !in listOf("http", "https")) {
            onMessage("This download link type isn't supported")
            return
        }
        if (!profile.permissions.downloads) {
            onMessage("Downloads are disabled for this profile")
            return
        }
        val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            .replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_")
            .take(120)
            .ifBlank { "download" }
        downloadEngine.enqueue(
            url = url,
            fileName = fileName,
            mimeType = mimeType,
            userAgent = userAgent,
            cookie = webProfile.cookieManager.getCookie(url),
        )
        onMessage("Download added to the profile download manager")
    }

    /**
     * Clears website data only for this profile. The compatibility API also removes network
     * cache and cookies; the fallback clears the same categories separately.
     */
    fun clearBrowsingData(onComplete: () -> Unit) {
        tabs.forEach { tab ->
            tab.webView.stopLoading()
            tab.webView.clearHistory()
            tab.webView.clearFormData()
        }
        val finish = Runnable {
            tabs.forEach { it.webView.loadUrl("about:blank") }
            webProfile.cookieManager.flush()
            onComplete()
            onMessage("Cleared cookies, site storage, cache and history for ${profile.name}")
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
            WebStorageCompat.deleteBrowsingData(webProfile.webStorage, finish)
        } else {
            tabs.forEach { it.webView.clearCache(true) }
            webProfile.cookieManager.removeAllCookies {
                webProfile.webStorage.deleteAllData()
                finish.run()
            }
        }
    }

    /** Apply privacy controls immediately to this active profile. */
    fun updateSitePermissionRules(rules: List<SitePermissionRule>) {
        sitePermissionRules = rules.distinctBy { SitePermissionRule.normaliseOrigin(it.origin) ?: it.origin }
    }

    private fun siteAllows(origin: String, capability: String): Boolean {
        val normalized = SitePermissionRule.normaliseOrigin(origin) ?: return false
        val rule = sitePermissionRules.firstOrNull {
            SitePermissionRule.normaliseOrigin(it.origin) == normalized
        } ?: return false
        val profileAllows = when (capability) {
            "camera" -> profile.permissions.camera
            "microphone" -> profile.permissions.microphone
            "location" -> profile.permissions.location
            else -> false
        }
        return profileAllows && rule.allows(capability)
    }

    fun updatePrivacySettings(trackers: Boolean, thirdPartyCookies: Boolean) {
        blockTrackers = trackers
        blockThirdPartyCookies = thirdPartyCookies
        tabs.forEach { tab ->
            webProfile.cookieManager.setAcceptThirdPartyCookies(tab.webView, !thirdPartyCookies)
        }
    }

    fun onRuntimePermissionsResult(requestCode: Int, grantResults: IntArray) {
        if (requestCode == WEB_PERMISSION_REQUEST) {
            val webRequest = pendingWebPermission
            if (webRequest != null) {
                val granted = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
                if (granted) webRequest.grant(pendingWebResources) else webRequest.deny()
                pendingWebPermission = null
                pendingWebResources = emptyArray()
            }
        } else if (requestCode == GEO_PERMISSION_REQUEST) {
            val geo = pendingGeo
            if (geo != null) {
                val granted = grantResults.any { it == PackageManager.PERMISSION_GRANTED }
                geo.second.invoke(geo.first, granted, false)
                pendingGeo = null
            }
        }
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
        tabs.forEach { it.webView.onPause() }
        webProfile.cookieManager.flush()
    }

    fun resume() {
        tabs.forEach { it.webView.onResume() }
    }

    fun detach() {
        (webView.parent as? ViewGroup)?.removeView(webView)
    }

    fun close() {
        cancelAuth()
        if (profile.incognito) {
            downloadEngine.eraseTemporaryDownloads()
            // WebView cannot delete a profile that was used in this process. Clear its
            // cookies, storage and cache now, then queue profile deletion for the next cold start.
            clearBrowsingData { destroySession() }
        } else {
            destroySession()
        }
    }

    private fun destroySession() {
        webProfile.cookieManager.flush()
        tabs.forEach { tab ->
            (tab.webView.parent as? ViewGroup)?.removeView(tab.webView)
            tab.webView.stopLoading()
            tab.webView.destroy()
        }
        tabs = emptyList()
        activeTabId = ""
    }

    private inner class Client(private val tab: BrowserTab) : WebViewClient() {
        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? {
            val requestedUrl = request.url.toString()
            if (blockTrackers && TrackerProtection.shouldBlock(requestedUrl, profile.customBlockedDomains, profile.customAllowedDomains)) {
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
            if (request.isForMainFrame && UrlInput.isWeb(target)) {
                val routed = resolveProfileForUrl(target)
                if (routed != null) {
                    onRouteToProfile(routed)
                    return true
                }
            }
            if (UrlInput.isWeb(target) || target == "about:blank") return false
            // intent:, market: and similar links would leave this profile, so they are blocked.
            if (request.isForMainFrame) onMessage("Blocked a link to another app")
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            tab.url = url
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            tab.url = url
            tab.canGoBack = view.canGoBack()
            tab.canGoForward = view.canGoForward()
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

    private inner class Chrome(private val tab: BrowserTab) : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            tab.progress = newProgress
            tab.canGoBack = view.canGoBack()
            tab.canGoForward = view.canGoForward()
        }

        override fun onShowFileChooser(
            view: WebView,
            callback: ValueCallback<Array<Uri>>,
            params: FileChooserParams,
        ): Boolean = pickFiles(params, callback)

        override fun onPermissionRequest(request: android.webkit.PermissionRequest) {
            val required = mutableListOf<String>()
            var allowed = true
            request.resources.forEach { resource ->
                when (resource) {
                    android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE -> {
                        if (profile.permissions.camera && siteAllows(request.origin.toString(), "camera")) required += Manifest.permission.CAMERA else allowed = false
                    }
                    android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE -> {
                        if (profile.permissions.microphone && siteAllows(request.origin.toString(), "microphone")) required += Manifest.permission.RECORD_AUDIO else allowed = false
                    }
                    else -> allowed = false
                }
            }
            if (!allowed || request.resources.isEmpty()) {
                request.deny()
                onMessage("This profile blocks one or more requested website permissions")
                return
            }
            val missing = required.distinct().filter {
                ContextCompat.checkSelfPermission(activity, it) != PackageManager.PERMISSION_GRANTED
            }
            if (missing.isEmpty()) {
                request.grant(request.resources)
            } else {
                pendingWebPermission?.deny()
                pendingWebPermission = request
                pendingWebResources = request.resources
                activity.requestPermissions(missing.toTypedArray(), WEB_PERMISSION_REQUEST)
            }
        }

        override fun onGeolocationPermissionsShowPrompt(
            origin: String,
            callback: android.webkit.GeolocationPermissions.Callback,
        ) {
            if (!profile.permissions.location || !siteAllows(origin, "location")) {
                callback.invoke(origin, false, false)
                onMessage("Location is blocked for this profile")
                return
            }
            if (ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                callback.invoke(origin, true, false)
            } else {
                pendingGeo = origin to callback
                activity.requestPermissions(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                    GEO_PERMISSION_REQUEST,
                )
            }
        }
    }

    companion object {
        const val WEB_PERMISSION_REQUEST = 731
        const val GEO_PERMISSION_REQUEST = 732
    }
}
