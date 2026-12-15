package com.example.profilebrowser

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class ReadyUpdate(val versionCode: Int, val apk: File)

/** Finds, downloads and opens new versions published as GitHub releases. */
class Updater(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    private val folder = File(context.cacheDir, "updates")

    /** Returns a downloaded update, or null when this is the newest version. Runs off the main thread. */
    fun fetch(): ReadyUpdate? {
        val address = "https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest"
        val release = open(address).use404AsNull { connection ->
            json.decodeFromString<Release>(connection.inputStream.use { it.readBytes() }.decodeToString())
        } ?: return null

        val asset = release.updateFor(BuildConfig.VERSION_CODE)
        if (asset == null) {
            folder.deleteRecursively() // clears the file left over from the last update
            return null
        }
        val version = checkNotNull(release.versionCode)
        val apk = File(folder, "update-$version.apk")
        if (!apk.exists() || apk.length() != asset.size) download(asset, apk)
        if (!isOurs(apk, version)) {
            apk.delete()
            throw IOException("The downloaded file isn't a valid update")
        }
        return ReadyUpdate(version, apk)
    }

    /** Opens Android's installer, which also checks that the signing key matches this app. */
    fun install(update: ReadyUpdate) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", update.apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private fun download(asset: ReleaseAsset, target: File) {
        folder.deleteRecursively()
        folder.mkdirs()
        val partial = File(folder, "partial")
        val connection = open(asset.url)
        try {
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            connection.inputStream.use { input -> partial.outputStream().use { input.copyTo(it) } }
        } finally {
            connection.disconnect()
        }
        if (partial.length() != asset.size || !partial.renameTo(target)) {
            throw IOException("The download was incomplete")
        }
    }

    private fun isOurs(apk: File, version: Int): Boolean {
        val info = context.packageManager.getPackageArchiveInfo(apk.path, 0) ?: return false
        return info.packageName == context.packageName && info.longVersionCode == version.toLong()
    }

    private fun open(address: String): HttpURLConnection =
        (URL(address).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "ProfileBrowser")
        }

    /** GitHub answers 404 when nothing has been released yet. */
    private fun <T> HttpURLConnection.use404AsNull(read: (HttpURLConnection) -> T): T? = try {
        when (responseCode) {
            200 -> read(this)
            404 -> null
            else -> throw IOException("HTTP $responseCode")
        }
    } finally {
        disconnect()
    }
}
