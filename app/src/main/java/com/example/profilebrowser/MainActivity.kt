package com.example.profilebrowser

import android.content.ActivityNotFoundException
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    private val viewModel: AppViewModel by viewModels()
    private var session by mutableStateOf<BrowserSession?>(null)
    private var openRequest = 0
    private var stoppedAt = 0L

    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingBackup: ByteArray? = null
    private var pendingImportPassword: CharArray? = null
    private val backupSaver =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            val bytes = pendingBackup
            pendingBackup = null
            if (uri != null && bytes != null) {
                runCatching { contentResolver.openOutputStream(uri)?.use { it.write(bytes) } }
                    .onSuccess { viewModel.show("Encrypted profile backup saved") }
                    .onFailure { viewModel.show("Couldn't save backup: ${it.message}") }
            }
        }
    private val backupPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val password = pendingImportPassword
            pendingImportPassword = null
            if (uri != null && password != null) {
                runCatching { contentResolver.openInputStream(uri)?.use { it.readBytes() } }
                    .onSuccess { bytes ->
                        if (bytes == null) {
                            password.fill('\u0000')
                            viewModel.show("Couldn't read that backup file")
                        }
                        else viewModel.importBackup(bytes, password)
                    }
                    .onFailure {
                        password.fill('\u0000')
                        viewModel.show("Couldn't read backup: ${it.message}")
                    }
            } else {
                password?.fill('\u0000')
            }
        }
    private val filePicker =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            fileCallback?.onReceiveValue(
                WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data),
            )
            fileCallback = null
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Lets you inspect pages from desktop Chrome at chrome://inspect. Debug builds only.
        val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        WebView.setWebContentsDebuggingEnabled(debuggable)

        if (Build.VERSION.SDK_INT >= 33) {
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    viewModel.state.collect { state ->
                        setRecentsScreenshotEnabled(state.data?.lockEnabled == false)
                    }
                }
            }
        }

        setContent {
            AppUi(
                viewModel = viewModel,
                session = session,
                profilesSupported = WebProfiles.isSupported,
                onOpen = ::open,
                onClose = ::closeSession,
                onUnlock = {
                    AppLock.prompt(this, onSuccess = viewModel::unlock, onError = viewModel::show)
                },
                onToggleLock = ::toggleLock,
                onExportBackup = { password, includeHistory ->
                    val bytes = viewModel.exportBackup(password, includeHistory)
                    if (bytes != null) {
                        pendingBackup = bytes
                        backupSaver.launch("ProfileBrowser-backup.pbr")
                    }
                },
                onImportBackup = { password ->
                    pendingImportPassword = password
                    backupPicker.launch(arrayOf("*/*"))
                },
            )
        }
    }

    private fun open(profile: BrowserProfile) {
        // The old WebView goes first, so none of its traffic can use the new profile's proxy.
        closeSession()
        val request = ++openRequest
        WebProfiles.applyProxy(
            proxy = profile.proxy,
            executor = ContextCompat.getMainExecutor(this),
            onReady = {
                if (request == openRequest && !isDestroyed) {
                    session = BrowserSession(
                        activity = this,
                        profile = profile,
                        pickFiles = ::pickFiles,
                        onMessage = viewModel::show,
                        resolveProfileForUrl = { url ->
                            viewModel.state.value.data?.let { data ->
                                DomainRouting.profileForUrl(data.profiles, url, profile.id)
                            }
                        },
                        onRouteToProfile = { target -> open(target) },
                        onCrashed = {
                            closeSession()
                            viewModel.show("The page crashed. Open the profile again.")
                        },
                    )
                }
            },
            onError = viewModel::show,
        )
    }

    private fun closeSession() {
        openRequest++ // also cancels an open that is still waiting for its proxy
        val old = session
        session = null
        old?.close()
        if (old?.profile?.incognito == true) viewModel.delete(old.profile.id)
    }

    private fun toggleLock(enabled: Boolean) {
        if (enabled && !AppLock.isAvailable(this)) {
            viewModel.show("Set up a screen lock on this phone first")
        } else {
            viewModel.setLockEnabled(enabled)
        }
    }

    private fun pickFiles(
        params: WebChromeClient.FileChooserParams,
        callback: ValueCallback<Array<Uri>>,
    ): Boolean {
        fileCallback?.onReceiveValue(null)
        fileCallback = callback
        return try {
            filePicker.launch(params.createIntent())
            true
        } catch (e: ActivityNotFoundException) {
            fileCallback = null
            viewModel.show("No app found to pick a file")
            false
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        if (requestCode == BrowserSession.WEB_PERMISSION_REQUEST ||
            requestCode == BrowserSession.GEO_PERMISSION_REQUEST
        ) {
            session?.onRuntimePermissionsResult(requestCode, grantResults)
            return
        }
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    override fun onStart() {
        super.onStart()
        val away = SystemClock.elapsedRealtime() - stoppedAt
        if (stoppedAt != 0L && away > RELOCK_AFTER_MS) viewModel.lock()
        viewModel.checkForUpdate(manual = false)
    }

    override fun onResume() {
        super.onResume()
        session?.resume()
    }

    override fun onPause() {
        session?.pause()
        super.onPause()
    }

    override fun onStop() {
        stoppedAt = SystemClock.elapsedRealtime()
        super.onStop()
    }

    override fun onDestroy() {
        closeSession()
        super.onDestroy()
    }

    private companion object {
        const val RELOCK_AFTER_MS = 30_000L
    }
}
