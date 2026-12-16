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
