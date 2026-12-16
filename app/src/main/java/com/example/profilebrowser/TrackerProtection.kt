package com.example.profilebrowser

import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.util.Locale

/**
 * Lightweight built-in tracker blocking for Android WebView.
 *
 * This blocks requests to a conservative list of well-known advertising and analytics
 * endpoints. It does not attempt to alter browser identity or impersonate another device.
 */
object TrackerProtection {
    private val blockedHosts = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "google-analytics.com",
        "analytics.google.com",
        "connect.facebook.net",
        "pixel.facebook.com",
        "ads-twitter.com",
        "analytics.twitter.com",
        "static.ads-twitter.com",
        "hotjar.com",
        "hotjar.io",
        "clarity.ms",
        "bat.bing.com",
        "segment.io",
        "api.segment.io",
        "amplitude.com",
        "cdn.amplitude.com",
        "mixpanel.com",
        "api.mixpanel.com",
        "fullstory.com",
        "snap.licdn.com",
        "px.ads.linkedin.com"
    )

    fun host(url: String): String? = runCatching {
        java.net.URI(url).host?.lowercase(Locale.ROOT)?.trimEnd('.')
    }.getOrNull()

    fun shouldBlock(
        url: String,
        customBlockedDomains: List<String> = emptyList(),
        customAllowedDomains: List<String> = emptyList(),
    ): Boolean {
        val host = host(url) ?: return false
        fun matches(domain: String): Boolean {
            val safe = DomainRouting.normaliseDomain(domain) ?: return false
            return host == safe || host.endsWith(".$safe")
        }
        if (customAllowedDomains.any(::matches)) return false
        if (customBlockedDomains.any(::matches)) return true
        return blockedHosts.any { blocked -> host == blocked || host.endsWith(".$blocked") }
    }

    fun blockedResponse(): WebResourceResponse = WebResourceResponse(
        "text/plain",
        "utf-8",
        204,
        "No Content",
        emptyMap(),
        ByteArrayInputStream(ByteArray(0))
    )
}
