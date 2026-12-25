package com.zmail.core.storage

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.zmail.core.model.RemoteImagePolicy
import com.zmail.core.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

private val Context.zmailDataStore by preferencesDataStore(name = "zmail_settings")

data class ZmailSettingsSnapshot(
    val globalProxyUrl: String = "",
    val maxGlobalConcurrency: Int = 10,
    val maxPerBucketConcurrency: Int = 3,
    val blobCacheQuotaMb: Int = 500,
    val remoteImagePolicy: RemoteImagePolicy = RemoteImagePolicy.BLOCK,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val backgroundSyncEnabled: Boolean = false,
    val backgroundSyncIntervalMinutes: Int = 30,
    val webDavUrl: String = "",
    val webDavUsername: String = "",
    val webDavPasswordCipherBase64: String = "",
    val appLockEnabled: Boolean = false,
    val appLockPinHash: String = "",
    val appLockPinSalt: String = "",
    val appLockPinLength: Int = 0,
    val appLockTimeoutSec: Int = 0,
    val readerTextZoom: Int = 100,
    val updateFeed: String = "",
    val undoSendWindowSeconds: Int = DEFAULT_UNDO_SEND_SECONDS
) {
    companion object {
        const val DEFAULT_UNDO_SEND_SECONDS = 5
        val UNDO_SEND_OPTIONS = listOf(0, 5, 10, 30)

        fun normalizeUndoSendSeconds(seconds: Int): Int =
            if (seconds in UNDO_SEND_OPTIONS) seconds else DEFAULT_UNDO_SEND_SECONDS
    }
}

object AppLockPinHasher {
    private const val ITERATIONS = 60_000
    private val random = SecureRandom()

    /** Returns Pair(hashBase64, saltBase64). */
    fun hashPin(pin: String): Pair<String, String> {
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val hash = derive(pin, salt)
        return Base64.getEncoder().encodeToString(hash) to Base64.getEncoder().encodeToString(salt)
    }

    fun verifyPin(pin: String, storedHashB64: String, storedSaltB64: String): Boolean {
        if (storedHashB64.isBlank() || storedSaltB64.isBlank()) return false
        return runCatching {
            val expected = Base64.getDecoder().decode(storedHashB64)
            val salt = Base64.getDecoder().decode(storedSaltB64)
            val actual = derive(pin, salt)
            MessageDigest.isEqual(expected, actual)
        }.getOrDefault(false)
    }

    private fun derive(pin: String, salt: ByteArray): ByteArray {
        val chars = pin.toCharArray()
        val spec = PBEKeySpec(chars, salt, ITERATIONS, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }
}

class AppPreferences(private val context: Context) {
    private val keyGlobalProxy = stringPreferencesKey("global_proxy_url")
    private val keyMaxGlobal = intPreferencesKey("max_global_concurrency")
    private val keyMaxPerBucket = intPreferencesKey("max_per_bucket_concurrency")
    private val keyBlobQuotaMb = intPreferencesKey("blob_cache_quota_mb")
    private val keyRemoteImagePolicy = stringPreferencesKey("remote_image_policy")
    private val keyThemeMode = stringPreferencesKey("theme_mode")
    private val keyBgSyncEnabled = booleanPreferencesKey("background_sync_enabled")
    private val keyBgSyncIntervalMin = intPreferencesKey("background_sync_interval_min")
    private val keyWebDavUrl = stringPreferencesKey("webdav_url")
    private val keyWebDavUser = stringPreferencesKey("webdav_username")
    private val keyWebDavPassCipher = stringPreferencesKey("webdav_password_cipher")
    private val keyAppLockEnabled = booleanPreferencesKey("app_lock_enabled")
    private val keyAppLockPinHash = stringPreferencesKey("app_lock_pin_hash")
    private val keyAppLockPinSalt = stringPreferencesKey("app_lock_pin_salt")
    private val keyAppLockPinLength = intPreferencesKey("app_lock_pin_length")
    private val keyAppLockTimeoutSec = intPreferencesKey("app_lock_timeout_sec")
    private val keyReaderTextZoom = intPreferencesKey("reader_text_zoom")
    private val keyUpdateFeed = stringPreferencesKey("update_feed")
    private val keyUndoSendWindowSec = intPreferencesKey("undo_send_window_sec")

    val settingsFlow: Flow<ZmailSettingsSnapshot> = context.zmailDataStore.data.map { prefs ->
        ZmailSettingsSnapshot(
            globalProxyUrl = prefs[keyGlobalProxy].orEmpty(),
            maxGlobalConcurrency = (prefs[keyMaxGlobal] ?: 10).coerceIn(1, 32),
            maxPerBucketConcurrency = (prefs[keyMaxPerBucket] ?: 3).coerceIn(1, 8),
            blobCacheQuotaMb = (prefs[keyBlobQuotaMb] ?: 500).coerceIn(100, 4096),
            remoteImagePolicy = runCatching {
                RemoteImagePolicy.valueOf(prefs[keyRemoteImagePolicy] ?: RemoteImagePolicy.BLOCK.name)
            }.getOrDefault(RemoteImagePolicy.BLOCK),
            themeMode = runCatching {
                ThemeMode.valueOf(prefs[keyThemeMode] ?: ThemeMode.SYSTEM.name)
            }.getOrDefault(ThemeMode.SYSTEM),
            backgroundSyncEnabled = prefs[keyBgSyncEnabled] ?: false,
            backgroundSyncIntervalMinutes = (prefs[keyBgSyncIntervalMin] ?: 30).coerceIn(15, 240),
            webDavUrl = prefs[keyWebDavUrl].orEmpty(),
            webDavUsername = prefs[keyWebDavUser].orEmpty(),
            webDavPasswordCipherBase64 = prefs[keyWebDavPassCipher].orEmpty(),
            appLockEnabled = prefs[keyAppLockEnabled] ?: false,
            appLockPinHash = prefs[keyAppLockPinHash].orEmpty(),
            appLockPinSalt = prefs[keyAppLockPinSalt].orEmpty(),
            appLockPinLength = (prefs[keyAppLockPinLength] ?: 0).let { if (it in 4..6) it else 0 },
            appLockTimeoutSec = (prefs[keyAppLockTimeoutSec] ?: 0).coerceIn(0, 3600),
            readerTextZoom = (prefs[keyReaderTextZoom] ?: 100).coerceIn(80, 160),
            updateFeed = prefs[keyUpdateFeed].orEmpty(),
            undoSendWindowSeconds = ZmailSettingsSnapshot.normalizeUndoSendSeconds(
                prefs[keyUndoSendWindowSec] ?: ZmailSettingsSnapshot.DEFAULT_UNDO_SEND_SECONDS
            )
        )
    }

    suspend fun snapshot(): ZmailSettingsSnapshot = settingsFlow.first()

    suspend fun setUpdateFeed(url: String) {
        context.zmailDataStore.edit { it[keyUpdateFeed] = url }
    }

    suspend fun setGlobalProxyUrl(url: String) {
        context.zmailDataStore.edit { it[keyGlobalProxy] = url.trim() }
    }

    suspend fun setConcurrency(maxGlobal: Int, maxPerBucket: Int) {
        context.zmailDataStore.edit {
            it[keyMaxGlobal] = maxGlobal.coerceIn(1, 32)
            it[keyMaxPerBucket] = maxPerBucket.coerceIn(1, 8)
        }
    }

    suspend fun setBlobCacheQuotaMb(quotaMb: Int) {
        context.zmailDataStore.edit { it[keyBlobQuotaMb] = quotaMb.coerceIn(100, 4096) }
    }

    suspend fun setRemoteImagePolicy(policy: RemoteImagePolicy) {
        context.zmailDataStore.edit { it[keyRemoteImagePolicy] = policy.name }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.zmailDataStore.edit { it[keyThemeMode] = mode.name }
    }

    suspend fun setBackgroundSync(enabled: Boolean, intervalMinutes: Int) {
        context.zmailDataStore.edit {
            it[keyBgSyncEnabled] = enabled
            it[keyBgSyncIntervalMin] = intervalMinutes.coerceIn(15, 240)
        }
    }

    suspend fun setWebDavConfig(url: String, username: String, encryptedPasswordBase64: String?) {
        context.zmailDataStore.edit {
            it[keyWebDavUrl] = url.trim()
            it[keyWebDavUser] = username.trim()
            if (encryptedPasswordBase64 != null) {
                it[keyWebDavPassCipher] = encryptedPasswordBase64
            }
        }
    }

    suspend fun setAppLock(enabled: Boolean, timeoutSec: Int) {
        context.zmailDataStore.edit {
            it[keyAppLockEnabled] = enabled
            it[keyAppLockTimeoutSec] = timeoutSec.coerceIn(0, 3600)
        }
    }

    suspend fun setAppLockPin(hashBase64: String, saltBase64: String, pinLength: Int = 0) {
        context.zmailDataStore.edit {
            it[keyAppLockPinHash] = hashBase64
            it[keyAppLockPinSalt] = saltBase64
            if (pinLength in 4..6) {
                it[keyAppLockPinLength] = pinLength
            } else {
                it.remove(keyAppLockPinLength)
            }
        }
    }

    suspend fun setReaderTextZoom(zoom: Int) {
        context.zmailDataStore.edit { it[keyReaderTextZoom] = zoom.coerceIn(80, 160) }
    }

    suspend fun setUndoSendWindowSeconds(seconds: Int) {
        context.zmailDataStore.edit {
            it[keyUndoSendWindowSec] = ZmailSettingsSnapshot.normalizeUndoSendSeconds(seconds)
        }
    }
}
