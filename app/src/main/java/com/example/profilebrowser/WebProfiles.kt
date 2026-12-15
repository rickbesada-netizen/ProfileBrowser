package com.example.profilebrowser

import android.webkit.WebView
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import java.util.concurrent.Executor

/** Thin layer over androidx.webkit. Call everything here on the main thread. */
object WebProfiles {
    val isSupported: Boolean
        get() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    /** Must run straight after the WebView is created, before anything is loaded into it. */
    fun attach(webView: WebView, storageId: String): Profile {
        val profile = ProfileStore.getInstance().getOrCreateProfile(storageId)
        WebViewCompat.setProfile(webView, storageId)
        return profile
    }

    /** Must run before the first page is loaded. */
    fun applyDevice(webView: WebView, device: DevicePreset, fingerprint: FingerprintConfig = FingerprintConfig()) {
        val settings = webView.settings
        val userAgent = device.userAgent(settings.userAgentString)
        if (userAgent != null) settings.userAgentString = userAgent
        if (fingerprint.customUserAgent.isNotBlank()) settings.userAgentString = fingerprint.customUserAgent.trim()
        if (device.usesClientHints && fingerprint.customUserAgent.isBlank() &&
            WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)
        ) {
            // Starts from WebView's own values, so the real browser brand is still reported.
            val hints = UserAgentMetadata.Builder(WebSettingsCompat.getUserAgentMetadata(settings))
                .setPlatform(device.platform)
                .setModel(device.model)
                .setMobile(device.mobile)
                .build()
            WebSettingsCompat.setUserAgentMetadata(settings, hints)
        }
        val script = listOfNotNull(device.pageScript(), fingerprint.pageScript()).joinToString("\n")
        if (script.isNotBlank() && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(webView, script, setOf("*"))
        }
    }

    /** JavaScript-visible overrides only; native rendering and device signals remain unchanged. */
    private fun FingerprintConfig.pageScript(): String? {
        if (languageTag.isBlank() && timeZoneId.isBlank() && hardwareConcurrency <= 0 && deviceMemoryGb <= 0) return null
        val lines = mutableListOf<String>()
        if (languageTag.isNotBlank()) {
            val value = JSONObject.quote(languageTag.trim())
            lines += "Object.defineProperty(Navigator.prototype,'language',{get:function(){return $value},configurable:true});"
            lines += "Object.defineProperty(Navigator.prototype,'languages',{get:function(){return [$value]},configurable:true});"
        }
        if (hardwareConcurrency in 1..128) {
            lines += "Object.defineProperty(Navigator.prototype,'hardwareConcurrency',{get:function(){return $hardwareConcurrency},configurable:true});"
        }
        if (deviceMemoryGb in 1..64) {
            lines += "Object.defineProperty(Navigator.prototype,'deviceMemory',{get:function(){return $deviceMemoryGb},configurable:true});"
        }
        if (timeZoneId.isNotBlank()) {
            val value = JSONObject.quote(timeZoneId.trim())
            lines += "var originalResolved=Intl.DateTimeFormat.prototype.resolvedOptions;"
            lines += "Intl.DateTimeFormat.prototype.resolvedOptions=function(){var v=originalResolved.call(this);v.timeZone=$value;return v;};"
        }
        return "(function(){try{${lines.joinToString("")}}catch(e){}})();"
    }

    /**
     * Erases stored data and returns the ids that are gone. WebView refuses to delete a profile
     * that has been used since the process started, so those wait for the next cold start.
     */
    fun purge(storageIds: Set<String>): Set<String> {
        if (storageIds.isEmpty() || !isSupported) return emptySet()
        val store = ProfileStore.getInstance()
        return storageIds.filterTo(mutableSetOf()) { id ->
            try {
                store.deleteProfile(id) // false means it never existed, which is fine too
                true
            } catch (e: IllegalStateException) {
                false
            }
        }
    }

    /**
     * Points all WebView traffic at [proxy], or back to the system network when it is null.
     * The setting covers the whole app, so only one profile may be open at a time. There is no
     * direct fallback: if the proxy is down, pages fail instead of using the real connection.
     */
    fun applyProxy(
        proxy: ProxySettings?,
        executor: Executor,
        onReady: () -> Unit,
        onError: (String) -> Unit,
    ) {
        val supported = WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)
        if (!supported) {
            if (proxy == null) onReady()
            else onError("This device's WebView doesn't support proxies. Update Android System WebView.")
            return
        }
        try {
            if (proxy == null) {
                ProxyController.getInstance().clearProxyOverride(executor) { onReady() }
            } else {
                val config = ProxyConfig.Builder().addProxyRule(proxy.toRule()).build()
                ProxyController.getInstance().setProxyOverride(config, executor) { onReady() }
            }
        } catch (e: IllegalArgumentException) {
            onError("The proxy settings were rejected: ${e.message}")
        }
    }
}
