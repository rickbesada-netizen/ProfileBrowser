package com.example.profilebrowser

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The parts of GitHub's "latest release" answer that the app uses. Tags look like v12. */
@Serializable
data class Release(
    @SerialName("tag_name") val tag: String,
    val assets: List<ReleaseAsset> = emptyList(),
) {
    val versionCode: Int? get() = tag.removePrefix("v").toIntOrNull()

    /** The APK to download, or null when [installed] is already up to date. */
    fun updateFor(installed: Int): ReleaseAsset? {
        val version = versionCode ?: return null
        if (version <= installed) return null
        return assets.find { it.name == "ProfileBrowser.apk" && it.url.startsWith("https://") }
    }
}

@Serializable
data class ReleaseAsset(
    val name: String,
    @SerialName("browser_download_url") val url: String,
    val size: Long,
)
