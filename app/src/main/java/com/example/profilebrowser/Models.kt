package com.example.profilebrowser

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class ProxyType(val label: String, val scheme: String) {
    HTTP("HTTP", "http"),
    HTTPS("HTTPS", "https"),
    SOCKS5("SOCKS5", "socks"),
}

@Serializable
data class ProxySettings(
    val type: ProxyType = ProxyType.HTTP,
    val host: String,
    val port: Int,
    val username: String = "",
    val password: String = "",
) {
    /** The rule format that ProxyConfig.Builder.addProxyRule expects. */
    fun toRule(): String {
        val safeHost = if (':' in host && !host.startsWith("[")) "[$host]" else host
        return "${type.scheme}://$safeHost:$port"
    }

    /** Returns a message for the user, or null when the settings are usable. */
    fun validationError(): String? = when {
        host.isBlank() -> "Enter a proxy host"
        host.any { it.isWhitespace() || it in "/@?#" } -> "Enter the host only, without http:// or a path"
        host.count { it == ':' } == 1 -> "Put the port in its own field"
        port !in 1..65535 -> "Port must be between 1 and 65535"
        type == ProxyType.SOCKS5 && (username.isNotEmpty() || password.isNotEmpty()) ->
            "WebView can't sign in to a SOCKS5 proxy. Use HTTP, or allow your IP address at the proxy"
        else -> null
    }
}

/**
 * Optional, best-effort JavaScript-visible fingerprint overrides. Blank/zero means use WebView's
 * native value. These are compatibility/testing controls, not browser-engine isolation.
 */
@Serializable
data class FingerprintConfig(
    val customUserAgent: String = "",
    val languageTag: String = "",
    val timeZoneId: String = "",
    val hardwareConcurrency: Int = 0,
    val deviceMemoryGb: Int = 0,
) {
    fun validationError(): String? = when {
        customUserAgent.any { it == '\r' || it == '\n' } -> "User-Agent cannot contain line breaks"
        languageTag.isNotBlank() && !languageTag.matches(Regex("[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8})*")) -> "Enter a valid language tag, such as en-AU"
        timeZoneId.isNotBlank() && runCatching { java.time.ZoneId.of(timeZoneId) }.isFailure -> "Enter a valid time zone, such as Australia/Melbourne"
        hardwareConcurrency !in 0..128 -> "Hardware concurrency must be between 1 and 128, or blank"
        deviceMemoryGb !in 0..64 -> "Device memory must be between 1 and 64 GB, or blank"
        else -> null
    }
}

@Serializable
data class FingerprintValue(val label: String, val value: String)

/** Per-profile website permission defaults. Sensitive capabilities are denied until enabled. */
@Serializable
data class ProfilePermissions(
    val camera: Boolean = false,
    val microphone: Boolean = false,
    val location: Boolean = false,
    val notifications: Boolean = false,
    val clipboard: Boolean = false,
    val downloads: Boolean = true,
)

@Serializable
data class SitePermissionRule(
    /** Exact web origin, including a non-default port where present. */
    val origin: String,
    val camera: Boolean = false,
    val microphone: Boolean = false,
    val location: Boolean = false,
) {
    fun allows(capability: String): Boolean = when (capability) {
        "camera" -> camera
        "microphone" -> microphone
        "location" -> location
        else -> false
    }

    companion object {
        fun normaliseOrigin(raw: String): String? = runCatching {
            val uri = java.net.URI(raw)
            val scheme = uri.scheme?.lowercase() ?: return null
            val host = uri.host?.lowercase()?.trimEnd('.') ?: return null
            if (scheme !in setOf("http", "https")) return null
            val port = uri.port
            val suffix = if (port >= 0 && !((scheme == "http" && port == 80) || (scheme == "https" && port == 443))) ":$port" else ""
            "$scheme://$host$suffix"
        }.getOrNull()
    }
}

@Serializable
data class Bookmark(val title: String, val url: String)

/** A saved set of tabs for one profile. Website cookies and login state stay in WebView storage. */
@Serializable
data class SavedBrowserTab(val title: String, val url: String)

@Serializable
data class SavedBrowserSession(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val tabs: List<SavedBrowserTab>,
    val activeTabIndex: Int = 0,
    val savedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class HistoryEntry(val url: String, val visitedAt: Long)

@Serializable
data class BrowserProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    /** User-defined organisation label; profiles remain isolated regardless of group. */
    val profileGroup: String = "General",
    val startUrl: String = "",
    val proxy: ProxySettings? = null,
    val device: DevicePreset = DevicePreset.THIS_PHONE,
    val fingerprint: FingerprintConfig = FingerprintConfig(),
    /** Name of the WebView profile holding this profile's cookies, storage and cache. */
    val storageId: String = newStorageId(),
    /** Block known advertising and analytics hosts for this profile. */
    val blockTrackers: Boolean = true,
    /** Reject third-party cookies in this profile's WebView. */
    val blockThirdPartyCookies: Boolean = true,
    /** Bookmarks belong to this profile and are kept with its encrypted settings. */
    val bookmarks: List<Bookmark> = emptyList(),
    /** Recent visits are kept separately for each profile. */
    val history: List<HistoryEntry> = emptyList(),
    /** Saved tab collections are private to this profile and included in encrypted backups. */
    val savedSessions: List<SavedBrowserSession> = emptyList(),
    /** Lifetime tracker-block count and observed hosts, stored separately for each profile. */
    val blockedTrackerRequests: Long = 0,
    val blockedTrackerHosts: List<String> = emptyList(),
    /** Last JavaScript-visible fingerprint snapshot captured for this profile. */
    val fingerprintSnapshot: List<FingerprintValue> = emptyList(),
    val fingerprintSnapshotAt: Long = 0,
    /** Temporary profiles are deleted, including their WebView storage, when closed. */
    val incognito: Boolean = false,
    /** Website capability policy, independent for each profile. */
    val permissions: ProfilePermissions = ProfilePermissions(),
    /** Per-origin allow rules. A capability is denied unless explicitly allowed here and globally. */
    val sitePermissions: List<SitePermissionRule> = emptyList(),
    /** Domains that should open in this profile; subdomains are included. */
    val assignedDomains: List<String> = emptyList(),
    /** User-managed tracker rules; allow rules take precedence over block rules. */
    val customBlockedDomains: List<String> = emptyList(),
    val customAllowedDomains: List<String> = emptyList(),
)

fun BrowserProfile.recordTrackerBlocks(requestCount: Int, hosts: List<String>): BrowserProfile {
    val safeCount = requestCount.coerceAtLeast(0)
    val mergedHosts = (blockedTrackerHosts + hosts.map { it.lowercase().trim().trimEnd('.') })
        .filter { it.isNotBlank() }
        .distinct()
        .takeLast(20)
    return copy(
        blockedTrackerRequests = blockedTrackerRequests + safeCount,
        blockedTrackerHosts = mergedHosts,
    )
}

fun newStorageId(): String = "p_" + UUID.randomUUID().toString().replace("-", "")

/** Everything that is saved to disk. All changes are pure functions, so they are easy to test. */
@Serializable
data class AppData(
    val profiles: List<BrowserProfile> = emptyList(),
    val lockEnabled: Boolean = false,
    /** WebView data waiting to be erased. See [WebProfiles.purge]. */
    val pendingErase: Set<String> = emptySet(),
) {
    fun upsert(profile: BrowserProfile): AppData {
        val index = profiles.indexOfFirst { it.id == profile.id }
        return if (index < 0) {
            copy(profiles = profiles + profile)
        } else {
            copy(profiles = profiles.toMutableList().also { it[index] = profile })
        }
    }

    /** Duplicates configuration but never shares browsing storage or private browsing history. */
    fun duplicate(id: String): AppData {
        val source = profiles.find { it.id == id } ?: return this
        val baseName = "${source.name} copy"
        val existing = profiles.map { it.name.lowercase() }.toSet()
        var name = baseName
        var suffix = 2
        while (name.lowercase() in existing) {
            name = "$baseName $suffix"
            suffix++
        }
        val copy = source.copy(
            id = UUID.randomUUID().toString(),
            name = name,
            storageId = newStorageId(),
            bookmarks = emptyList(),
            history = emptyList(),
            savedSessions = emptyList(),
            assignedDomains = emptyList(),
            blockedTrackerRequests = 0,
            blockedTrackerHosts = emptyList(),
            fingerprintSnapshot = emptyList(),
            fingerprintSnapshotAt = 0,
        )
        return upsert(copy)
    }

    fun remove(id: String): AppData {
        val target = profiles.find { it.id == id } ?: return this
        return copy(profiles = profiles - target, pendingErase = pendingErase + target.storageId)
    }

    /** Gives a profile brand-new storage and queues the old storage for erasure. */
    fun reset(id: String): AppData {
        val target = profiles.find { it.id == id } ?: return this
        return upsert(target.copy(storageId = newStorageId()))
            .copy(pendingErase = pendingErase + target.storageId)
    }

    fun erased(storageIds: Set<String>): AppData = copy(pendingErase = pendingErase - storageIds)

    /** A process restart is also a close event for temporary profiles. */
    fun removeTemporaryProfiles(): AppData {
        val temporary = profiles.filter { it.incognito }
        return copy(
            profiles = profiles.filterNot { it.incognito },
            pendingErase = pendingErase + temporary.map { it.storageId },
        )
    }
}


/** Normalises domain assignments and resolves profile routing without sharing profile storage. */
object DomainRouting {
    fun normaliseDomain(raw: String): String? = runCatching {
        val input = raw.trim().lowercase(java.util.Locale.ROOT)
        if (input.isBlank()) return null
        val uri = java.net.URI(if ("://" in input) input else "https://$input")
        val host = uri.host?.lowercase(java.util.Locale.ROOT)?.trimEnd('.') ?: return null
        if (host.length > 253 || host.split('.').any { it.isBlank() || it.length > 63 } ||
            host.any { !(it.isLetterOrDigit() || it == '.' || it == '-') } ||
            host.startsWith('.') || host.endsWith('.') || host.contains("..")
        ) return null
        host
    }.getOrNull()

    fun parseAssignments(raw: String): List<String>? {
        if (raw.isBlank()) return emptyList()
        val parts = raw.split(',', '\\n').map { it.trim() }.filter { it.isNotEmpty() }
        val normalised = parts.map { normaliseDomain(it) ?: return null }
        return normalised.distinct()
    }

    fun matches(host: String?, domain: String): Boolean {
        val safeHost = host?.lowercase(java.util.Locale.ROOT)?.trimEnd('.') ?: return false
        val safeDomain = normaliseDomain(domain) ?: return false
        return safeHost == safeDomain || safeHost.endsWith(".$safeDomain")
    }

    fun profileForUrl(profiles: List<BrowserProfile>, url: String, currentProfileId: String): BrowserProfile? {
        val host = runCatching { java.net.URI(url).host }.getOrNull() ?: return null
        return profiles.firstOrNull { profile ->
            profile.id != currentProfileId && profile.assignedDomains.any { matches(host, it) }
        }
    }
}
