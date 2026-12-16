package com.example.profilebrowser

import android.app.Application
import android.content.ActivityNotFoundException
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class UiState(
    /** Null until the saved file has been read. */
    val data: AppData? = null,
    val unlocked: Boolean = false,
    val message: String? = null,
    val update: ReadyUpdate? = null,
    val checkingUpdate: Boolean = false,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = SecureStore(app)
    private val updater = Updater(app)
    private var lastCheck: Long? = null
    private val saveLock = Mutex()
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { store.load() }
            val cleaned = result.data.removeTemporaryProfiles()
            _state.value = _state.value.copy(
                data = cleaned,
                unlocked = !cleaned.lockEnabled,
                message = if (result.recovered) "Saved profiles couldn't be read. Starting fresh." else null,
            )
            // A temporary profile never survives an app restart, including a process crash.
            if (cleaned != result.data) withContext(Dispatchers.IO) { store.save(cleaned) }
            // Nothing has been opened yet, so this is the moment old data can be erased.
            purge()
        }
    }

    fun save(profile: BrowserProfile) = update { it.upsert(profile) }

    fun duplicate(id: String) {
        val source = _state.value.data?.profiles?.find { it.id == id } ?: return
        update { it.duplicate(id) }
        show("${source.name} duplicated with fresh site data")
    }

    fun exportBackup(password: CharArray, includeHistory: Boolean): ByteArray? {
        val current = _state.value.data ?: return null
        return try {
            ProfileBackup.export(current, password, includeHistory)
        } catch (failure: Exception) {
            show(failure.message ?: "Couldn't create backup")
            null
        } finally {
            password.fill('\\u0000')
        }
    }

    fun importBackup(blob: ByteArray, password: CharArray) {
        try {
            val imported = ProfileBackup.import(blob, password)
            update { ProfileBackup.merge(it, imported) }
            show("Restored ${imported.size} profile(s). Imported profiles use fresh website storage.")
        } catch (failure: Exception) {
            show(failure.message ?: "Couldn't restore backup")
        } finally {
            password.fill('\\u0000')
        }
    }

    fun createIncognito() {
        val current = _state.value.data ?: return
        var number = 1
        val names = current.profiles.map { it.name.lowercase() }.toSet()
        while ("incognito $number" in names) number++
        val temporary = BrowserProfile(name = "Incognito $number", incognito = true)
        update { it.upsert(temporary) }
        show("Temporary profile created. Its site data will be erased when closed.")
    }

    fun delete(id: String) {
        update { it.remove(id) }
        purge()
    }

    fun reset(id: String) {
        update { it.reset(id) }
        purge()
    }

    fun setLockEnabled(enabled: Boolean) = update { it.copy(lockEnabled = enabled) }

    fun unlock() {
        _state.value = _state.value.copy(unlocked = true)
    }

    fun lock() {
        if (_state.value.data?.lockEnabled == true) {
            _state.value = _state.value.copy(unlocked = false)
        }
    }

    fun show(message: String?) {
        _state.value = _state.value.copy(message = message)
    }

    /** Checks at most every few hours, unless the user asked. Debug builds never self-update. */
    fun checkForUpdate(manual: Boolean) {
        if (_state.value.checkingUpdate) return
        if (BuildConfig.DEBUG) {
            if (manual) show("Debug builds don't update themselves")
            return
        }
        val now = SystemClock.elapsedRealtime()
        val recent = lastCheck?.let { now - it < CHECK_EVERY_MS } == true
        if (recent && !manual) return
        lastCheck = now
        _state.value = _state.value.copy(checkingUpdate = true)
        viewModelScope.launch {
            try {
                val found = withContext(Dispatchers.IO) { updater.fetch() }
                _state.value = _state.value.copy(update = found)
                if (found == null && manual) show("You have the latest version")
            } catch (e: Exception) {
                lastCheck = null // try again next time the app opens
                if (manual) show("Couldn't check for updates: ${e.message}")
            } finally {
                _state.value = _state.value.copy(checkingUpdate = false)
            }
        }
    }

    fun installUpdate() {
        val update = _state.value.update ?: return
        dismissUpdate()
        try {
            updater.install(update)
        } catch (e: ActivityNotFoundException) {
            show("This device can't install updates from the app")
        }
    }

    fun dismissUpdate() {
        _state.value = _state.value.copy(update = null)
    }

    private fun purge() {
        val pending = _state.value.data?.pendingErase.orEmpty()
        val erased = WebProfiles.purge(pending)
        if (erased.isNotEmpty()) update { it.erased(erased) }
    }

    private fun update(change: (AppData) -> AppData) {
        val current = _state.value.data ?: return
        _state.value = _state.value.copy(data = change(current))
        viewModelScope.launch {
            try {
                // Reads the newest state inside the lock, so saves can't land out of order.
                saveLock.withLock {
                    val latest = _state.value.data ?: return@withLock
                    withContext(Dispatchers.IO) { store.save(latest) }
                }
            } catch (e: Exception) {
                show("Couldn't save: ${e.message}")
            }
        }
    }

    private companion object {
        const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L
    }
}
