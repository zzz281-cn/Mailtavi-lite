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
    val webDavPasswordCipherBase64: String = ""
)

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
            webDavPasswordCipherBase64 = prefs[keyWebDavPassCipher].orEmpty()
        )
    }

    suspend fun snapshot(): ZmailSettingsSnapshot = settingsFlow.first()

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
}
