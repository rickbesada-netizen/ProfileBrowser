package com.example.profilebrowser

import android.content.Context
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class ProfileDownload(
    val id: String,
    val url: String,
    val fileName: String,
    val filePath: String,
    val mimeType: String?,
    val userAgent: String?,
    downloaded: Long = 0,
    total: Long = -1,
    initialStatus: String = "Queued",
) {
    var downloadedBytes by mutableStateOf(downloaded)
    var totalBytes by mutableStateOf(total)
    var status by mutableStateOf(initialStatus)
    var error by mutableStateOf<String?>(null)
    val progress: Int
        get() = if (totalBytes > 0) ((downloadedBytes * 100) / totalBytes).toInt().coerceIn(0, 100) else 0
}

/**
 * Per-profile resumable downloader. It uses an explicit Java proxy connection when configured;
 * it never retries a failed proxied request over the direct network.
 */
class ProfileDownloadEngine(context: Context, private val profile: BrowserProfile) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val requests = mutableMapOf<String, DownloadRequest>()
    private val preferences = appContext.getSharedPreferences("profile_download_history", Context.MODE_PRIVATE)
    val items = mutableStateListOf<ProfileDownload>()

    @Serializable
    private data class Saved(
        val id: String,
        val url: String,
        val fileName: String,
        val filePath: String,
        val mimeType: String? = null,
        val userAgent: String? = null,
        val downloaded: Long = 0,
        val total: Long = -1,
        val status: String = "Interrupted",
    )

    private data class DownloadRequest(
        val url: String,
        val fileName: String,
        val mimeType: String?,
        val userAgent: String?,
        val cookie: String?,
    )

    init {
        val saved = runCatching {
            Json.decodeFromString<List<Saved>>(preferences.getString(profile.id, "[]").orEmpty())
        }.getOrDefault(emptyList())
        saved.forEach { record ->
            val status = if (record.status == "Downloading" || record.status == "Queued") "Interrupted" else record.status
            items += ProfileDownload(
                record.id, record.url, record.fileName, record.filePath,
                record.mimeType, record.userAgent, record.downloaded, record.total, status,
            )
        }
    }

    fun enqueue(url: String, fileName: String, mimeType: String?, userAgent: String?, cookie: String?) {
        val directory = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(appContext.filesDir, "downloads")
        val profileDirectory = File(directory, profile.id)
        if (!profileDirectory.exists()) profileDirectory.mkdirs()
        val safeName = fileName.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_").take(120).ifBlank { "download" }
        val item = ProfileDownload(
            UUID.randomUUID().toString(), url, safeName,
            File(profileDirectory, safeName).absolutePath, mimeType, userAgent,
        )
        items.add(0, item)
        requests[item.id] = DownloadRequest(url, safeName, mimeType, userAgent, cookie)
        persist()
        run(item)
    }

    fun pause(id: String) {
        val item = items.firstOrNull { it.id == id } ?: return
        if (item.status != "Downloading") return
        item.status = "Pausing"
        jobs[id]?.cancel(CancellationException("Paused by user"))
    }

    fun resume(id: String) {
        val item = items.firstOrNull { it.id == id } ?: return
        if (item.status !in setOf("Paused", "Interrupted", "Failed")) return
        if (!File(item.filePath).exists()) File(item.filePath).parentFile?.mkdirs()
        val request = requests[id] ?: DownloadRequest(item.url, item.fileName, item.mimeType, item.userAgent, null)
        requests[id] = request
        item.status = "Queued"
        item.error = null
        run(item)
    }

    fun cancel(id: String) {
        val item = items.firstOrNull { it.id == id } ?: return
        jobs[id]?.cancel(CancellationException("Cancelled by user"))
        File(item.filePath).delete()
        item.status = "Cancelled"
        item.downloadedBytes = 0
        persist()
    }

    private fun run(item: ProfileDownload) {
        val request = requests[item.id] ?: return
        jobs[item.id] = scope.launch {
            item.status = "Downloading"
            item.error = null
            persist()
            try {
                transfer(item, request)
                item.status = "Completed"
            } catch (cancelled: CancellationException) {
                item.status = if (cancelled.message == "Paused by user") "Paused" else "Cancelled"
                if (item.status == "Cancelled") File(item.filePath).delete()
            } catch (failure: Exception) {
                item.status = "Failed"
                item.error = failure.message ?: "Download failed"
            } finally {
                jobs.remove(item.id)
                persist()
            }
        }
    }

    private suspend fun transfer(item: ProfileDownload, request: DownloadRequest) {
        val proxy = profile.proxy?.let { settings ->
            if (settings.type == ProxyType.HTTPS) {
                throw IllegalStateException("HTTPS proxy downloads aren't supported by Android's connection API. Use an HTTP proxy.")
            }
            if (settings.type == ProxyType.SOCKS5 && (settings.username.isNotBlank() || settings.password.isNotBlank())) {
                throw IllegalStateException("Authenticated SOCKS5 downloads aren't supported. Use an HTTP proxy.")
            }
            Proxy(
                if (settings.type == ProxyType.SOCKS5) Proxy.Type.SOCKS else Proxy.Type.HTTP,
                InetSocketAddress(settings.host, settings.port),
            )
        } ?: Proxy.NO_PROXY

        val file = File(item.filePath)
        file.parentFile?.mkdirs()
        var offset = file.takeIf { it.exists() }?.length() ?: 0L
        val connection = (if (proxy == Proxy.NO_PROXY) URL(request.url).openConnection()
            else URL(request.url).openConnection(proxy)) as java.net.HttpURLConnection
        try {
            connection.connectTimeout = 20_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("Accept-Encoding", "identity")
            request.userAgent?.takeIf { it.isNotBlank() }?.let { connection.setRequestProperty("User-Agent", it) }
            request.cookie?.takeIf { it.isNotBlank() }?.let { connection.setRequestProperty("Cookie", it) }
            request.mimeType?.takeIf { it.isNotBlank() }?.let { connection.setRequestProperty("Accept", it) }
            profile.proxy?.takeIf { it.type != ProxyType.SOCKS5 && it.username.isNotBlank() }?.let {
                val token = Base64.getEncoder().encodeToString("${it.username}:${it.password}".toByteArray())
                connection.setRequestProperty("Proxy-Authorization", "Basic $token")
            }
            if (offset > 0) connection.setRequestProperty("Range", "bytes=$offset-")
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("Server returned HTTP $code")
            val append = offset > 0 && code == 206
            if (!append) {
                offset = 0
                item.downloadedBytes = 0
                file.delete()
            }
            val length = connection.getHeaderFieldLong("Content-Length", -1L)
            item.totalBytes = if (length >= 0) offset + length else -1
            connection.inputStream.buffered().use { input ->
                FileOutputStream(file, append).buffered().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        item.downloadedBytes += count
                    }
                    output.flush()
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun persist() {
        val records = items.map {
            Saved(
                it.id, it.url, it.fileName, it.filePath, it.mimeType, it.userAgent,
                it.downloadedBytes, it.totalBytes, it.status,
            )
        }
        preferences.edit().putString(profile.id, Json.encodeToString(records)).apply()
    }

    fun eraseTemporaryDownloads() {
        jobs.values.forEach { it.cancel(CancellationException("Temporary profile closed")) }
        items.forEach { File(it.filePath).delete() }
        items.clear()
        preferences.edit().remove(profile.id).apply()
        scope.cancel()
    }

    fun dispose() {
        // Regular-profile downloads deliberately continue if the browser tab is closed.
    }
}
