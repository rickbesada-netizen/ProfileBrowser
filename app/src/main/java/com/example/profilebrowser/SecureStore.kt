package com.example.profilebrowser

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Saves [AppData] as one AES-GCM encrypted file. The key stays in the Android Keystore. */
class SecureStore(context: Context) {
    private val target = File(context.noBackupFilesDir, "profiles.bin")
    private val file = AtomicFile(target)
    private val json = Json { ignoreUnknownKeys = true }

    class LoadResult(val data: AppData, val recovered: Boolean)

    @Synchronized
    fun load(): LoadResult {
        if (!target.exists()) return LoadResult(AppData(), recovered = false)
        return try {
            val text = decrypt(file.readFully()).decodeToString()
            LoadResult(json.decodeFromString<AppData>(text), recovered = false)
        } catch (e: Exception) {
            // Keep the unreadable file so nothing is silently destroyed, then start clean.
            target.copyTo(File(target.parentFile, "profiles.unreadable"), overwrite = true)
            LoadResult(AppData(), recovered = true)
        }
    }

    @Synchronized
    fun save(data: AppData) {
        val bytes = encrypt(json.encodeToString(data).encodeToByteArray())
        val out = file.startWrite()
        try {
            out.write(bytes)
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }

    private fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        return cipher.iv + cipher.doFinal(plain)
    }

    private fun decrypt(blob: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob, 0, IV_BYTES))
        return cipher.doFinal(blob, IV_BYTES, blob.size - IV_BYTES)
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }
            .generateKey()
    }

    private companion object {
        const val ALIAS = "profile_store"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}
