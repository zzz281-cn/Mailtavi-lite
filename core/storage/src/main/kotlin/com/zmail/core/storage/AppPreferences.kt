package com.zmail.core.storage

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.zmail.core.model.RemoteImagePolicy
import com.zmail.core.model.ThemeMode
import com.zmail.core.model.TokenRenewalMode
import com.zmail.core.model.TokenRenewalSettings
import com.zmail.core.model.TranslationConfig
import com.zmail.core.model.TranslationDisplayMode
import com.zmail.core.model.TranslationEngine
import com.zmail.core.model.TranslationLanguages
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
    val undoSendWindowSeconds: Int = DEFAULT_UNDO_SEND_SECONDS,
    val translationEngine: TranslationEngine = TranslationEngine.MLKIT_OFFLINE,
    val translationDisplayMode: TranslationDisplayMode = TranslationDisplayMode.BILINGUAL,
    val translationTargetLanguage: String = TranslationLanguages.DEFAULT_TARGET_CODE,
    val translationTranslateSubject: Boolean = true,
    val translationShowBar: Boolean = true,
    val translationAutoOffline: Boolean = false,
    val translationIgnoredLanguages: Set<String> = emptySet(),
    val translationAiBaseUrl: String = "",
    val translationAiModel: String = "",
    val translationAiApiKeyCipherBase64: String = "",
    val translationAiApiKeyHint: String = "",
    val translationAiKeyBoundEndpoint: String = "",
    val translationAiConfirmedHost: String = "",
    val translationAiConfirmedEndpoint: String = "",
    val translationAiConfirmedIncludeSubject: Boolean = false,
    val translationAiConfirmedScope: String = "",
    val translationCloudBlockedAccountIds: Set<Long> = emptySet(),
    val otpBackfillVersion: Int = 0,
    val otpBackfillMessageCursor: Long = 0L,
    val otpBackfillTempCursor: Long = 0L,
    val otpBackfillCompleted: Boolean = false,
    val tokenAutoRenewGlobalEnabled: Boolean = true,
    val tokenRenewalMode: TokenRenewalMode = TokenRenewalMode.SMART_DAILY,
    val tokenLeadDays: Int = TokenRenewalSettings.DEFAULT_LEAD_DAYS,
    val tokenIncludeUnknownExpiry: Boolean = true,
    val tokenPeriodicIntervalDays: Int = TokenRenewalSettings.DEFAULT_PERIODIC_INTERVAL_DAYS,
    val tokenWindowStartHour: Int = 0,
    val tokenWindowEndHour: Int = 24,
    val tokenRequireWifi: Boolean = false,
    val tokenRequireCharging: Boolean = false,
    val tokenBatchSize: Int = TokenRenewalSettings.DEFAULT_BATCH_SIZE,
    val tokenMaxConcurrency: Int = TokenRenewalSettings.DEFAULT_MAX_CONCURRENCY
) {
    fun toTokenRenewalSettings(): TokenRenewalSettings = TokenRenewalSettings(
        globalAutoRenewEnabled = tokenAutoRenewGlobalEnabled,
        mode = tokenRenewalMode,
        leadDays = tokenLeadDays,
        includeUnknownExpiry = tokenIncludeUnknownExpiry,
        periodicIntervalDays = tokenPeriodicIntervalDays,
        windowStartHour = tokenWindowStartHour,
        windowEndHour = tokenWindowEndHour,
        requireWifi = tokenRequireWifi,
        requireCharging = tokenRequireCharging,
        batchSize = tokenBatchSize,
        maxConcurrency = tokenMaxConcurrency
    ).normalized()
    fun toTranslationConfig(): TranslationConfig = TranslationConfig(
        engine = translationEngine,
        defaultDisplayMode = translationDisplayMode,
        targetLanguage = translationTargetLanguage,
        translateSubject = translationTranslateSubject,
        showTranslationBar = translationShowBar,
        autoTranslateOffline = translationAutoOffline,
        ignoredLanguages = translationIgnoredLanguages,
        aiBaseUrl = translationAiBaseUrl,
        aiModel = translationAiModel,
        aiConfirmedHost = translationAiConfirmedHost,
        aiConfirmedEndpoint = translationAiConfirmedEndpoint,
        aiConfirmedIncludeSubject = translationAiConfirmedIncludeSubject,
        aiConfirmedScope = translationAiConfirmedScope,
        aiKeyBoundEndpoint = translationAiKeyBoundEndpoint,
        hasAiApiKey = translationAiApiKeyCipherBase64.isNotBlank() && translationAiKeyBoundEndpoint.isNotBlank(),
        aiApiKeyHint = translationAiApiKeyHint,
        cloudBlockedAccountIds = translationCloudBlockedAccountIds
    )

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
    private val keyTransEngine = stringPreferencesKey("translation_engine")
    private val keyTransDisplayMode = stringPreferencesKey("translation_display_mode")
    private val keyTransTargetLang = stringPreferencesKey("translation_target_lang")
    private val keyTransSubject = booleanPreferencesKey("translation_translate_subject")
    private val keyTransShowBar = booleanPreferencesKey("translation_show_bar")
    private val keyTransAutoOffline = booleanPreferencesKey("translation_auto_offline")
    private val keyTransIgnoredLangs = stringPreferencesKey("translation_ignored_langs")
    private val keyTransAiBaseUrl = stringPreferencesKey("translation_ai_base_url")
    private val keyTransAiModel = stringPreferencesKey("translation_ai_model")
    private val keyTransAiKeyCipher = stringPreferencesKey("translation_ai_key_cipher")
    private val keyTransAiKeyHint = stringPreferencesKey("translation_ai_key_hint")
    private val keyTransAiKeyBoundEndpoint = stringPreferencesKey("translation_ai_key_bound_endpoint")
    private val keyTransAiConfirmedHost = stringPreferencesKey("translation_ai_confirmed_host")
    private val keyTransAiConfirmedEndpoint = stringPreferencesKey("translation_ai_confirmed_endpoint")
    private val keyTransAiConfirmedIncludeSubject = booleanPreferencesKey("translation_ai_confirmed_include_subject")
    private val keyTransAiConfirmedScope = stringPreferencesKey("translation_ai_confirmed_scope")
    private val keyTransCloudBlockedIds = stringPreferencesKey("translation_cloud_blocked_account_ids")
    private val keyOtpBackfillVersion = intPreferencesKey("otp_backfill_version")
    private val keyOtpBackfillMsgCursor = longPreferencesKey("otp_backfill_msg_cursor")
    private val keyOtpBackfillTempCursor = longPreferencesKey("otp_backfill_temp_cursor")
    private val keyOtpBackfillCompleted = booleanPreferencesKey("otp_backfill_completed")
    private val keyTokenGlobalEnabled = booleanPreferencesKey("token_auto_renew_global_enabled")
    private val keyTokenRenewalMode = stringPreferencesKey("token_renewal_mode")
    private val keyTokenLeadDays = intPreferencesKey("token_lead_days")
    private val keyTokenIncludeUnknown = booleanPreferencesKey("token_include_unknown_expiry")
    private val keyTokenPeriodicDays = intPreferencesKey("token_periodic_interval_days")
    private val keyTokenWindowStart = intPreferencesKey("token_window_start_hour")
    private val keyTokenWindowEnd = intPreferencesKey("token_window_end_hour")
    private val keyTokenRequireWifi = booleanPreferencesKey("token_require_wifi")
    private val keyTokenRequireCharging = booleanPreferencesKey("token_require_charging")
    private val keyTokenBatchSize = intPreferencesKey("token_batch_size")
    private val keyTokenMaxConcurrency = intPreferencesKey("token_max_concurrency")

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
            ),
            translationEngine = runCatching {
                TranslationEngine.valueOf(prefs[keyTransEngine] ?: TranslationEngine.MLKIT_OFFLINE.name)
            }.getOrDefault(TranslationEngine.MLKIT_OFFLINE),
            translationDisplayMode = runCatching {
                TranslationDisplayMode.valueOf(prefs[keyTransDisplayMode] ?: TranslationDisplayMode.BILINGUAL.name)
            }.getOrDefault(TranslationDisplayMode.BILINGUAL),
            translationTargetLanguage = TranslationLanguages.normalizeCode(
                prefs[keyTransTargetLang] ?: TranslationLanguages.DEFAULT_TARGET_CODE
            ).ifBlank { TranslationLanguages.DEFAULT_TARGET_CODE },
            translationTranslateSubject = prefs[keyTransSubject] ?: true,
            translationShowBar = prefs[keyTransShowBar] ?: true,
            translationAutoOffline = prefs[keyTransAutoOffline] ?: false,
            translationIgnoredLanguages = prefs[keyTransIgnoredLangs]
                ?.split(',')
                ?.map { TranslationLanguages.normalizeCode(it) }
                ?.filter { it.isNotBlank() && it != TranslationLanguages.AUTO_CODE }
                ?.toSet()
                .orEmpty(),
            translationAiBaseUrl = prefs[keyTransAiBaseUrl].orEmpty(),
            translationAiModel = prefs[keyTransAiModel].orEmpty(),
            translationAiApiKeyCipherBase64 = prefs[keyTransAiKeyCipher].orEmpty(),
            translationAiApiKeyHint = prefs[keyTransAiKeyHint].orEmpty(),
            translationAiKeyBoundEndpoint = prefs[keyTransAiKeyBoundEndpoint].orEmpty(),
            translationAiConfirmedHost = prefs[keyTransAiConfirmedHost].orEmpty(),
            translationAiConfirmedEndpoint = prefs[keyTransAiConfirmedEndpoint].orEmpty(),
            translationAiConfirmedIncludeSubject = prefs[keyTransAiConfirmedIncludeSubject] ?: false,
            translationAiConfirmedScope = prefs[keyTransAiConfirmedScope].orEmpty(),
            translationCloudBlockedAccountIds = prefs[keyTransCloudBlockedIds]
                ?.split(',')
                ?.mapNotNull { it.trim().toLongOrNull() }
                ?.toSet()
                .orEmpty(),
            otpBackfillVersion = prefs[keyOtpBackfillVersion] ?: 0,
            otpBackfillMessageCursor = (prefs[keyOtpBackfillMsgCursor] ?: 0L).coerceAtLeast(0L),
            otpBackfillTempCursor = (prefs[keyOtpBackfillTempCursor] ?: 0L).coerceAtLeast(0L),
            otpBackfillCompleted = prefs[keyOtpBackfillCompleted] ?: false,
            tokenAutoRenewGlobalEnabled = prefs[keyTokenGlobalEnabled] ?: true,
            tokenRenewalMode = runCatching {
                TokenRenewalMode.valueOf(prefs[keyTokenRenewalMode] ?: TokenRenewalMode.SMART_DAILY.name)
            }.getOrDefault(TokenRenewalMode.SMART_DAILY),
            tokenLeadDays = (prefs[keyTokenLeadDays] ?: TokenRenewalSettings.DEFAULT_LEAD_DAYS).coerceIn(1, 30),
            tokenIncludeUnknownExpiry = prefs[keyTokenIncludeUnknown] ?: true,
            tokenPeriodicIntervalDays = (prefs[keyTokenPeriodicDays] ?: TokenRenewalSettings.DEFAULT_PERIODIC_INTERVAL_DAYS).coerceIn(1, 30),
            tokenWindowStartHour = (prefs[keyTokenWindowStart] ?: 0).coerceIn(0, 23),
            tokenWindowEndHour = (prefs[keyTokenWindowEnd] ?: 24).coerceIn(1, 24),
            tokenRequireWifi = prefs[keyTokenRequireWifi] ?: false,
            tokenRequireCharging = prefs[keyTokenRequireCharging] ?: false,
            tokenBatchSize = (prefs[keyTokenBatchSize] ?: TokenRenewalSettings.DEFAULT_BATCH_SIZE).coerceIn(5, 100),
            tokenMaxConcurrency = (prefs[keyTokenMaxConcurrency] ?: TokenRenewalSettings.DEFAULT_MAX_CONCURRENCY).coerceIn(1, 8)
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

    suspend fun setTranslationEngine(engine: TranslationEngine) {
        context.zmailDataStore.edit { it[keyTransEngine] = engine.name }
    }

    suspend fun setTranslationDisplayMode(mode: TranslationDisplayMode) {
        context.zmailDataStore.edit { it[keyTransDisplayMode] = mode.name }
    }

    suspend fun setTranslationTargetLanguage(code: String) {
        val norm = TranslationLanguages.normalizeCode(code).ifBlank { TranslationLanguages.DEFAULT_TARGET_CODE }
        context.zmailDataStore.edit { it[keyTransTargetLang] = norm }
    }

    suspend fun setTranslationTranslateSubject(enabled: Boolean) {
        context.zmailDataStore.edit { it[keyTransSubject] = enabled }
    }

    suspend fun setTranslationShowBar(enabled: Boolean) {
        context.zmailDataStore.edit { it[keyTransShowBar] = enabled }
    }

    suspend fun setTranslationAutoOffline(enabled: Boolean) {
        context.zmailDataStore.edit { it[keyTransAutoOffline] = enabled }
    }

    suspend fun setTranslationIgnoredLanguages(codes: Set<String>) {
        val serialized = codes.map { TranslationLanguages.normalizeCode(it) }
            .filter { it.isNotBlank() && it != TranslationLanguages.AUTO_CODE }
            .toSortedSet()
            .joinToString(",")
        context.zmailDataStore.edit { it[keyTransIgnoredLangs] = serialized }
    }

    /**
     * Atomically saves AI endpoint config AND (optionally) encrypted API key bound to the exact
     * normalized endpoint URL (scheme + host + port + normalized path).
     *
     * Rules:
     * - Caller must encrypt `newEncryptedKey` with AAD bound to `normalizedEndpoint` BEFORE calling.
     * - If the normalized endpoint changes (host, port, OR path), prior persistent consent is cleared.
     * - If the normalized endpoint changes and no new key is supplied, the old key is cleared so it
     *   can never be silently reused against a different host/port/path.
     * - Returns `true` if an existing saved key was cleared due to endpoint change.
     */
    suspend fun saveTranslationAiConfigAtomic(
        baseUrl: String,
        model: String,
        normalizedEndpoint: String,
        newEncryptedKey: Pair<String, String>? = null,
        clearKey: Boolean = false
    ): Boolean {
        val cleanUrl = baseUrl.trim()
        val cleanModel = model.trim()
        val cleanEndpoint = normalizedEndpoint.trim()
        var clearedOldKey = false
        context.zmailDataStore.edit {
            val prevBound = it[keyTransAiKeyBoundEndpoint].orEmpty().trim()
            val prevConfirmed = it[keyTransAiConfirmedEndpoint].orEmpty().trim()
            val prevHadKey = !it[keyTransAiKeyCipher].isNullOrBlank()
            val endpointChanged = prevConfirmed != cleanEndpoint
            val keyEndpointChanged = prevBound.isNotEmpty() && prevBound != cleanEndpoint

            it[keyTransAiBaseUrl] = cleanUrl
            it[keyTransAiModel] = cleanModel

            if (cleanEndpoint.isEmpty() || endpointChanged) {
                it.remove(keyTransAiConfirmedHost)
                it.remove(keyTransAiConfirmedEndpoint)
                it.remove(keyTransAiConfirmedIncludeSubject)
                it.remove(keyTransAiConfirmedScope)
            }

            when {
                clearKey || cleanEndpoint.isEmpty() -> {
                    if (prevHadKey) clearedOldKey = true
                    it.remove(keyTransAiKeyCipher)
                    it.remove(keyTransAiKeyHint)
                    it.remove(keyTransAiKeyBoundEndpoint)
                }
                newEncryptedKey != null -> {
                    it[keyTransAiKeyCipher] = newEncryptedKey.first
                    it[keyTransAiKeyHint] = newEncryptedKey.second
                    it[keyTransAiKeyBoundEndpoint] = cleanEndpoint
                }
                keyEndpointChanged || (prevHadKey && prevBound.isEmpty()) -> {
                    // Legacy unbound key or key bound to a different host/port/path: drop it safely.
                    clearedOldKey = true
                    it.remove(keyTransAiKeyCipher)
                    it.remove(keyTransAiKeyHint)
                    it.remove(keyTransAiKeyBoundEndpoint)
                }
            }
        }
        return clearedOldKey
    }

    suspend fun clearTranslationAiApiKey() {
        context.zmailDataStore.edit {
            it.remove(keyTransAiKeyCipher)
            it.remove(keyTransAiKeyHint)
            it.remove(keyTransAiKeyBoundEndpoint)
        }
    }

    suspend fun confirmTranslationAiAuthorization(
        normalizedEndpoint: String,
        host: String,
        includeSubject: Boolean,
        scope: String
    ) {
        context.zmailDataStore.edit {
            it[keyTransAiConfirmedEndpoint] = normalizedEndpoint.trim()
            it[keyTransAiConfirmedHost] = host.trim().lowercase()
            it[keyTransAiConfirmedIncludeSubject] = includeSubject
            it[keyTransAiConfirmedScope] = scope.trim()
        }
    }

    suspend fun clearTranslationAiConfirmation() {
        context.zmailDataStore.edit {
            it.remove(keyTransAiConfirmedHost)
            it.remove(keyTransAiConfirmedEndpoint)
            it.remove(keyTransAiConfirmedIncludeSubject)
            it.remove(keyTransAiConfirmedScope)
        }
    }

    suspend fun setAccountCloudTranslationBlocked(accountId: Long, blocked: Boolean) {
        if (accountId <= 0L) return
        context.zmailDataStore.edit {
            val current = it[keyTransCloudBlockedIds]
                ?.split(',')
                ?.mapNotNull { s -> s.trim().toLongOrNull() }
                ?.toMutableSet()
                ?: mutableSetOf()
            if (blocked) current.add(accountId) else current.remove(accountId)
            it[keyTransCloudBlockedIds] = current.sorted().joinToString(",")
        }
    }

    suspend fun removeCloudTranslationBlockedAccounts(accountIds: Collection<Long>) {
        if (accountIds.isEmpty()) return
        val dropSet = accountIds.toSet()
        context.zmailDataStore.edit {
            val current = it[keyTransCloudBlockedIds]
                ?.split(',')
                ?.mapNotNull { s -> s.trim().toLongOrNull() }
                ?.filterNot { id -> id in dropSet }
                ?.sorted()
                .orEmpty()
            it[keyTransCloudBlockedIds] = current.joinToString(",")
        }
    }

    suspend fun saveOtpBackfillCheckpoint(
        version: Int,
        messageCursor: Long,
        tempCursor: Long,
        completed: Boolean
    ) {
        context.zmailDataStore.edit {
            it[keyOtpBackfillVersion] = version
            it[keyOtpBackfillMsgCursor] = messageCursor.coerceAtLeast(0L)
            it[keyOtpBackfillTempCursor] = tempCursor.coerceAtLeast(0L)
            it[keyOtpBackfillCompleted] = completed
        }
    }

    suspend fun saveTokenRenewalSettings(settings: TokenRenewalSettings) {
        val norm = settings.normalized()
        context.zmailDataStore.edit {
            it[keyTokenGlobalEnabled] = norm.globalAutoRenewEnabled
            it[keyTokenRenewalMode] = norm.mode.name
            it[keyTokenLeadDays] = norm.leadDays
            it[keyTokenIncludeUnknown] = norm.includeUnknownExpiry
            it[keyTokenPeriodicDays] = norm.periodicIntervalDays
            it[keyTokenWindowStart] = norm.windowStartHour
            it[keyTokenWindowEnd] = norm.windowEndHour
            it[keyTokenRequireWifi] = norm.requireWifi
            it[keyTokenRequireCharging] = norm.requireCharging
            it[keyTokenBatchSize] = norm.batchSize
            it[keyTokenMaxConcurrency] = norm.maxConcurrency
        }
    }
}
