package com.example.profilebrowser

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-encrypted, portable profile settings backup.
 *
 * Android WebView intentionally does not expose an API for exporting cookies, cache or
 * origin storage. The optional browsing-data section therefore contains browser history;
 * bookmarks are always included with the profile configuration.
 */
object ProfileBackup {
    private const val MAGIC = "PBR1"
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val ITERATIONS = 210_000
    private const val KEY_BITS = 256
    private const val MAX_BACKUP_BYTES = 64 * 1024 * 1024
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Payload(
        val formatVersion: Int = 1,
        val exportedAt: Long = System.currentTimeMillis(),
        val includesHistory: Boolean,
        val profiles: List<BrowserProfile>,
    )

    fun export(data: AppData, password: CharArray, includeHistory: Boolean): ByteArray {
        require(password.size >= 8) { "Use a backup password with at least 8 characters." }
        val safeProfiles = data.profiles.filterNot { it.incognito }.map { profile ->
            profile.copy(
                history = if (includeHistory) profile.history else emptyList(),
                incognito = false,
            )
        }
        val plain = json.encodeToString(Payload(includesHistory = includeHistory, profiles = safeProfiles))
            .toByteArray(Charsets.UTF_8)
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val key = deriveKey(password, salt)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            val encrypted = cipher.doFinal(plain)
            ByteBuffer.allocate(MAGIC.toByteArray().size + SALT_BYTES + IV_BYTES + encrypted.size)
                .put(MAGIC.toByteArray())
                .put(salt)
                .put(iv)
                .put(encrypted)
                .array()
        } finally {
            plain.fill(0)
            password.fill('\u0000')
        }
    }

    fun import(blob: ByteArray, password: CharArray): List<BrowserProfile> {
        require(blob.size in (MAGIC.length + SALT_BYTES + IV_BYTES + 16)..MAX_BACKUP_BYTES) {
            "This backup file is invalid or too large."
        }
        val buffer = ByteBuffer.wrap(blob)
        val magic = ByteArray(MAGIC.length).also(buffer::get).toString(Charsets.UTF_8)
        require(magic == MAGIC) { "This isn't a Profile Browser backup." }
        val salt = ByteArray(SALT_BYTES).also(buffer::get)
        val iv = ByteArray(IV_BYTES).also(buffer::get)
        val encrypted = ByteArray(buffer.remaining()).also(buffer::get)
        val key = deriveKey(password, salt)
        val plain = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            cipher.doFinal(encrypted)
        } catch (_: Exception) {
            throw IllegalArgumentException("Incorrect backup password or damaged backup.")
        } finally {
            password.fill('\u0000')
        }
        return try {
            val payload = json.decodeFromString<Payload>(plain.toString(Charsets.UTF_8))
            require(payload.formatVersion == 1) { "This backup version isn't supported." }
            payload.profiles
        } finally {
            plain.fill(0)
        }
    }

    /** Imported profiles get fresh IDs and WebView storage; they never overwrite live profiles. */
    fun merge(current: AppData, imported: List<BrowserProfile>): AppData {
        var result = current
        imported.forEach { source ->
            val baseName = source.name.ifBlank { "Imported profile" }
            val names = result.profiles.map { it.name.lowercase() }.toSet()
            var name = baseName
            var suffix = 2
            while (name.lowercase() in names) {
                name = "$baseName ($suffix)"
                suffix++
            }
            result = result.upsert(
                source.copy(
                    id = java.util.UUID.randomUUID().toString(),
                    name = name,
                    storageId = newStorageId(),
                    incognito = false,
                    fingerprintSnapshot = emptyList(),
                    fingerprintSnapshotAt = 0,
                )
            )
        }
        return result
    }

    private fun deriveKey(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, ITERATIONS, KEY_BITS)
        return try {
            SecretKeySpec(
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded,
                "AES",
            )
        } finally {
            spec.clearPassword()
        }
    }
}
