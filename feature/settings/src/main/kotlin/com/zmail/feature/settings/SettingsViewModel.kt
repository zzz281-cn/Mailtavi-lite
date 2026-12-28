package com.zmail.feature.settings

import com.zmail.core.model.formatMailSize
import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.RemoteImagePolicy
import com.zmail.core.model.ThemeMode
import com.zmail.core.model.TranslationDisplayMode
import com.zmail.core.model.TranslationEngine
import com.zmail.core.model.TranslationLanguages
import com.zmail.core.sync.translation.AiEndpointPolicy
import com.zmail.core.sync.translation.TranslationApiKeyStore
import com.zmail.core.sync.translation.TranslationCache
import com.zmail.core.sync.translation.TranslationCoordinator
import com.zmail.core.backup.MAX_BACKUP_FILE_BYTES
import com.zmail.core.network.readBoundedBytes
import com.zmail.core.network.RoutedSocketFactory
import com.zmail.core.storage.AppLockPinHasher
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.BlobStore
import com.zmail.core.storage.TrustedImageSenderEntity
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.storage.ZmailSettingsSnapshot
import com.zmail.core.sync.BackgroundScheduler
import com.zmail.core.sync.BackupCoordinator
import com.zmail.core.sync.TieredSyncCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class ProxyTestState(
    val testing: Boolean = false,
    val success: Boolean? = null,
    val detail: String = ""
)

data class AccountCloudSummary(
    val id: Long,
    val email: String
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val preferences: AppPreferences,
    private val blobStore: BlobStore,
    private val database: ZmailDatabase,
    private val syncCoordinator: TieredSyncCoordinator,
    private val backupCoordinator: BackupCoordinator,
    private val translationCoordinator: TranslationCoordinator,
    private val translationApiKeyStore: TranslationApiKeyStore
) : ViewModel() {

    val settings: StateFlow<ZmailSettingsSnapshot> = preferences.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ZmailSettingsSnapshot())

    val trustedSenders: StateFlow<List<TrustedImageSenderEntity>> = database.trustedImageSenderDao()
        .observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _cacheBusy = MutableStateFlow(false)
    val cacheBusy = _cacheBusy.asStateFlow()
    private val _cacheBytes = MutableStateFlow(0L)
    val cacheBytes: StateFlow<Long> = _cacheBytes.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _proxyTestState = MutableStateFlow(ProxyTestState())
    val proxyTestState: StateFlow<ProxyTestState> = _proxyTestState.asStateFlow()

    private val _downloadedLanguagePacks = MutableStateFlow<Set<String>>(emptySet())
    val downloadedLanguagePacks: StateFlow<Set<String>> = _downloadedLanguagePacks.asStateFlow()

    private val _busyLanguagePacks = MutableStateFlow<Set<String>>(emptySet())
    val busyLanguagePacks: StateFlow<Set<String>> = _busyLanguagePacks.asStateFlow()

    private val _packsLoading = MutableStateFlow(false)
    val packsLoading: StateFlow<Boolean> = _packsLoading.asStateFlow()

    private val _translationCacheStats = MutableStateFlow(TranslationCache.CacheStats(0, 0))
    val translationCacheStats: StateFlow<TranslationCache.CacheStats> = _translationCacheStats.asStateFlow()

    private val _aiTestState = MutableStateFlow(ProxyTestState())
    val aiTestState: StateFlow<ProxyTestState> = _aiTestState.asStateFlow()

    val allAccountsSummary: StateFlow<List<AccountCloudSummary>> = database.accountDao()
        .observeAll()
        .let { flow ->
            kotlinx.coroutines.flow.flow {
                flow.collect { list ->
                    emit(list.map { AccountCloudSummary(it.id, it.email) })
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        refreshCacheSize()
    }

    fun refreshCacheSize() {
        viewModelScope.launch {
            _cacheBytes.value = withContext(Dispatchers.IO) { blobStore.totalBytes() }
        }
    }

    fun saveGlobalProxy(url: String) {
        viewModelScope.launch {
            val trimmed = url.trim()
            if (trimmed.isNotEmpty()) {
                val err = runCatching {
                    ProxyConfig.parse(trimmed.replace("{mail}", "test"))
                }.exceptionOrNull()
                if (err != null) {
                    _message.value = "全局代理格式无效：${err.message}"
                    return@launch
                }
            }
            preferences.setGlobalProxyUrl(trimmed)
            _proxyTestState.value = ProxyTestState()
            _message.value = if (trimmed.isEmpty()) "已切换为默认直连" else "全局代理已保存"
        }
    }

    fun clearProxyTestState() {
        _proxyTestState.value = ProxyTestState()
    }

    fun testGlobalProxy(rawUrl: String) {
        val trimmed = rawUrl.trim()
        val parsed = runCatching {
            ProxyConfig.parse(trimmed.replace("{mail}", "test"))
        }.getOrElse { err ->
            _proxyTestState.value = ProxyTestState(
                testing = false,
                success = false,
                detail = err.message ?: "代理格式无效"
            )
            return
        }
        if (parsed.type == com.zmail.core.model.ProxyType.DIRECT) {
            _proxyTestState.value = ProxyTestState(
                testing = false,
                success = false,
                detail = "请先填写代理主机与端口"
            )
            return
        }
        viewModelScope.launch {
            _proxyTestState.value = ProxyTestState(
                testing = true,
                detail = "正在通过代理握手测试…"
            )
            try {
                val elapsedMs = withContext(Dispatchers.IO) {
                    val startNs = System.nanoTime()
                    RoutedSocketFactory(connectTimeoutMs = 8_000, readTimeoutMs = 8_000)
                        .openTcp("dns.google", 443, parsed, useImplicitTls = false)
                        .closeQuietly()
                    ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                }
                _proxyTestState.value = ProxyTestState(
                    testing = false,
                    success = true,
                    detail = "代理握手成功 · $elapsedMs ms（${parsed.type.name} · ${parsed.host}:${parsed.port}）"
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _proxyTestState.value = ProxyTestState(
                    testing = false,
                    success = false,
                    detail = e.message?.take(120) ?: "代理连接失败，请检查地址、端口与认证信息"
                )
            }
        }
    }

    fun saveConcurrency(maxGlobal: Int, maxPerBucket: Int) {
        viewModelScope.launch {
            preferences.setConcurrency(maxGlobal, maxPerBucket)
        }
    }

    fun saveQuotaMb(quotaMb: Int) = updateCache {
        preferences.setBlobCacheQuotaMb(quotaMb)
        val freed = syncCoordinator.enforceBlobQuota()
        if (freed > 0) "已按新上限释放 ${formatMailSize(freed)}" else null
    }

    fun setRemoteImagePolicy(policy: RemoteImagePolicy) {
        viewModelScope.launch {
            preferences.setRemoteImagePolicy(policy)
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            preferences.setThemeMode(mode)
        }
    }

    fun setReaderZoom(percent: Int) {
        viewModelScope.launch { preferences.setReaderTextZoom(percent) }
    }

    fun setUndoSendWindowSeconds(seconds: Int) {
        viewModelScope.launch {
            val normalized = ZmailSettingsSnapshot.normalizeUndoSendSeconds(seconds)
            preferences.setUndoSendWindowSeconds(normalized)
            _message.value = if (normalized <= 0) {
                "已关闭发送前撤销窗口，点击发送将立即入队"
            } else {
                "发送前撤销窗口已设为 $normalized 秒"
            }
        }
    }

    fun setUpdateFeed(url: String) {
        viewModelScope.launch {
            preferences.setUpdateFeed(url)
            _message.value = if (url.isBlank()) "已清除更新源" else "更新源已保存"
        }
    }

    fun removeTrustedSender(id: Long) {
        viewModelScope.launch {
            database.trustedImageSenderDao().deleteById(id)
            _message.value = "已移除可信图片白名单条目"
        }
    }

    fun setAppLock(enabled: Boolean, timeoutSec: Int) {
        viewModelScope.launch {
            preferences.setAppLock(enabled, timeoutSec)
            _message.value = if (enabled) "应用锁已开启" else "应用锁已关闭"
        }
    }

    fun setAppLockPin(pin: String, enableLockAfterSave: Boolean = false) {
        val clean = pin.trim()
        if (clean.length !in 4..6 || !clean.all { it.isDigit() }) {
            _message.value = "PIN 码需为 4–6 位数字"
            return
        }
        viewModelScope.launch {
            val (hash, salt) = withContext(Dispatchers.Default) { AppLockPinHasher.hashPin(clean) }
            preferences.setAppLockPin(hash, salt, clean.length)
            if (enableLockAfterSave) {
                preferences.setAppLock(true, settings.value.appLockTimeoutSec)
                _message.value = "PIN 码已设置，应用锁已开启"
            } else {
                _message.value = "应用锁 PIN 码已更新"
            }
        }
    }

    fun updateBackgroundSync(context: Context, enabled: Boolean, intervalMinutes: Int) {
        viewModelScope.launch {
            preferences.setBackgroundSync(enabled, intervalMinutes)
            BackgroundScheduler.updatePeriodicSync(context, enabled, intervalMinutes)
            _message.value = if (enabled) {
                "已开启 P0 主要账号后台同步（约每 $intervalMinutes 分钟，具体由系统调度）"
            } else {
                "已关闭后台周期同步"
            }
        }
    }

    fun clearNonP0Cache() = updateCache {
        val freed = syncCoordinator.clearNonP0BodyCache()
        if (freed > 0) "已清理 ${formatMailSize(freed)} 非主要邮箱缓存" else "没有可清理的缓存"
    }

    private fun updateCache(action: suspend () -> String?) {
        if (!_cacheBusy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val detail = action()
                _cacheBytes.value = withContext(Dispatchers.IO) { blobStore.totalBytes() }
                if (detail != null) _message.value = detail
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                _message.value = "缓存整理未完成，请稍后重试"
                refreshCacheSize()
            } finally {
                _cacheBusy.value = false
            }
        }
    }

    fun exportBackupToUri(context: Context, uri: Uri, passphrase: String, includeSecrets: Boolean) {
        viewModelScope.launch {
            runCatching {
                val bytes = backupCoordinator.exportEncryptedBackup(passphrase, includeSecrets)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: error("无法写入目标文件")
                }
                bytes.size
            }.onSuccess { size ->
                _message.value = "加密备份导出成功（%.1f KB）".format(size / 1024.0)
            }.onFailure { e ->
                _message.value = "导出失败：${e.message}"
            }
        }
    }

    fun restoreBackupFromUri(context: Context, uri: Uri, passphrase: String) {
        viewModelScope.launch {
            runCatching {
                val bytes = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.readBoundedBytes(MAX_BACKUP_FILE_BYTES) }
                        ?: error("无法读取备份文件")
                }
                backupCoordinator.restoreEncryptedBackup(bytes, passphrase)
            }.onSuccess { s ->
                _message.value = "恢复完成：账号+${s.accountsRestored}，分组+${s.groupsRestored}，别名+${s.aliasesRestored}，规则+${s.rulesRestored}，可信发件+${s.trustedSendersRestored}，纯文本草稿+${s.draftsRestored}（跳过重复 ${s.skippedDuplicates}）"
            }.onFailure { e ->
                _message.value = "恢复失败：${e.message}"
            }
        }
    }

    fun saveWebDavConfig(url: String, username: String, password: String) {
        viewModelScope.launch {
            backupCoordinator.saveWebDavConfig(url, username, password.ifEmpty { null })
            _message.value = "WebDAV 配置已保存"
        }
    }

    fun testWebDav(url: String, username: String, password: String) {
        viewModelScope.launch {
            try {
                val res = backupCoordinator.testWebDav(url, username, password.ifEmpty { null })
                _message.value = (if (res.success) "✅ " else "❌ ") + res.message
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _message.value = "❌ 测试失败：${e.message ?: "请检查 WebDAV 地址或代理配置"}"
            }
        }
    }

    fun uploadWebDavBackup(passphrase: String, includeSecrets: Boolean) {
        viewModelScope.launch {
            runCatching {
                backupCoordinator.uploadBackupToWebDav(passphrase, includeSecrets)
            }.onSuccess { filename ->
                _message.value = "已加密上传至 WebDAV：$filename"
            }.onFailure { e ->
                _message.value = "WebDAV 上传失败：${e.message}"
            }
        }
    }

    fun restoreLatestFromWebDav(passphrase: String) {
        viewModelScope.launch {
            runCatching {
                backupCoordinator.restoreLatestFromWebDav(passphrase)
            }.onSuccess { (file, s) ->
                _message.value = "已从 $file 恢复：账号+${s.accountsRestored}，分组+${s.groupsRestored}，规则+${s.rulesRestored}，纯文本草稿+${s.draftsRestored}，跳过重复 ${s.skippedDuplicates}"
            }.onFailure { e ->
                _message.value = "WebDAV 恢复失败：${e.message}"
            }
        }
    }

    fun consumeMessage() {
        _message.value = null
    }

    fun refreshTranslationStatus() {
        _translationCacheStats.value = translationCoordinator.cacheStats()
        viewModelScope.launch {
            _packsLoading.value = true
            try {
                _downloadedLanguagePacks.value = translationCoordinator.getDownloadedPacks()
            } finally {
                _packsLoading.value = false
            }
        }
    }

    fun setTranslationEngine(engine: TranslationEngine) {
        viewModelScope.launch {
            preferences.setTranslationEngine(engine)
            _message.value = if (engine == TranslationEngine.MLKIT_OFFLINE) {
                "默认翻译引擎已设为本机离线（ML Kit）"
            } else {
                "已选择 AI 在线引擎；发送前仍需确认接收域名并受账号权限控制"
            }
        }
    }

    fun setTranslationDisplayMode(mode: TranslationDisplayMode) {
        viewModelScope.launch { preferences.setTranslationDisplayMode(mode) }
    }

    fun setTranslationTargetLanguage(code: String) {
        viewModelScope.launch { preferences.setTranslationTargetLanguage(code) }
    }

    fun setTranslationShowBar(enabled: Boolean) {
        viewModelScope.launch { preferences.setTranslationShowBar(enabled) }
    }

    fun setTranslationTranslateSubject(enabled: Boolean) {
        viewModelScope.launch { preferences.setTranslationTranslateSubject(enabled) }
    }

    fun setTranslationAutoOffline(enabled: Boolean) {
        viewModelScope.launch { preferences.setTranslationAutoOffline(enabled) }
    }

    fun toggleIgnoredLanguage(code: String) {
        viewModelScope.launch {
            val norm = TranslationLanguages.normalizeCode(code)
            val current = settings.value.translationIgnoredLanguages.toMutableSet()
            if (!current.add(norm)) current.remove(norm)
            preferences.setTranslationIgnoredLanguages(current)
        }
    }

    fun downloadLanguagePack(code: String) {
        val norm = TranslationLanguages.normalizeCode(code)
        if (norm in _busyLanguagePacks.value) return
        viewModelScope.launch {
            _busyLanguagePacks.value = _busyLanguagePacks.value + norm
            try {
                val res = translationCoordinator.downloadLanguagePack(norm)
                if (res.isSuccess) {
                    _downloadedLanguagePacks.value = translationCoordinator.getDownloadedPacks()
                    _message.value = "已下载 ${TranslationLanguages.displayName(norm)} 离线语言包"
                } else {
                    _message.value = "下载 ${TranslationLanguages.displayName(norm)} 语言包失败，请检查网络后重试"
                }
            } finally {
                _busyLanguagePacks.value = _busyLanguagePacks.value - norm
            }
        }
    }

    fun deleteLanguagePack(code: String) {
        val norm = TranslationLanguages.normalizeCode(code)
        if (norm in _busyLanguagePacks.value) return
        viewModelScope.launch {
            _busyLanguagePacks.value = _busyLanguagePacks.value + norm
            try {
                val res = translationCoordinator.deleteLanguagePack(norm)
                if (res.isSuccess) {
                    _downloadedLanguagePacks.value = translationCoordinator.getDownloadedPacks()
                    translationCoordinator.clearCache()
                    _translationCacheStats.value = translationCoordinator.cacheStats()
                    _message.value = "已删除 ${TranslationLanguages.displayName(norm)} 离线语言包"
                } else {
                    _message.value = "删除 ${TranslationLanguages.displayName(norm)} 语言包失败"
                }
            } finally {
                _busyLanguagePacks.value = _busyLanguagePacks.value - norm
            }
        }
    }

    fun saveAiTranslationConfig(
        baseUrl: String,
        model: String,
        newApiKey: String,
        expectedKeyEndpoint: String = "",
        hadUnmatchedDraftKey: Boolean = false
    ) {
        viewModelScope.launch {
            if (hadUnmatchedDraftKey) {
                _message.value = "未保存的 API Key 与当前接口地址不匹配，已阻止沿用，请重新填写"
                return@launch
            }
            val trimmedUrl = baseUrl.trim()
            val normalizedEndpoint = if (trimmedUrl.isNotEmpty()) {
                val validated = AiEndpointPolicy.validateAndNormalize(trimmedUrl)
                if (validated.isFailure) {
                    _message.value = validated.exceptionOrNull()?.message ?: "AI 接口地址无效"
                    return@launch
                }
                validated.getOrThrow().chatCompletionsUrl
            } else {
                ""
            }
            if (newApiKey.isNotBlank() &&
                expectedKeyEndpoint.isNotBlank() &&
                expectedKeyEndpoint != normalizedEndpoint
            ) {
                _message.value = "未保存的 API Key 与当前接口地址不匹配，已阻止保存，请重新填写"
                return@launch
            }
            // Encrypt FIRST before touching preferences so endpoint and key are written atomically.
            val encryptedKey: Pair<String, String>? = if (newApiKey.isNotBlank()) {
                if (normalizedEndpoint.isEmpty()) {
                    _message.value = "请先填写有效的 HTTPS 接口地址再保存 API Key"
                    return@launch
                }
                runCatching { translationApiKeyStore.encrypt(newApiKey, normalizedEndpoint) }.getOrElse {
                    _message.value = "API Key 加密保存失败"
                    return@launch
                }
            } else {
                null
            }
            val clearedOldKey = preferences.saveTranslationAiConfigAtomic(
                baseUrl = trimmedUrl,
                model = model,
                normalizedEndpoint = normalizedEndpoint,
                newEncryptedKey = encryptedKey
            )
            translationCoordinator.clearCache()
            _translationCacheStats.value = translationCoordinator.cacheStats()
            _aiTestState.value = ProxyTestState()
            _message.value = if (clearedOldKey && encryptedKey == null) {
                "接口地址已变更，已清除旧 API Key，如需鉴权请重新填写"
            } else {
                "AI 翻译配置已保存"
            }
        }
    }

    fun clearAiTranslationApiKey() {
        viewModelScope.launch {
            preferences.clearTranslationAiApiKey()
            translationCoordinator.clearCache()
            _translationCacheStats.value = translationCoordinator.cacheStats()
            _message.value = "已清除 AI API Key"
        }
    }

    fun testAiTranslationConnection(
        baseUrl: String,
        model: String,
        unsavedApiKey: String,
        expectedKeyEndpoint: String = "",
        hadUnmatchedDraftKey: Boolean = false
    ) {
        viewModelScope.launch {
            if (hadUnmatchedDraftKey) {
                _aiTestState.value = ProxyTestState(
                    testing = false,
                    success = false,
                    detail = "未保存的 API Key 与当前接口地址不匹配，已阻止沿用，请重新填写"
                )
                return@launch
            }
            val normalizedEndpoint = AiEndpointPolicy.validateAndNormalize(baseUrl).getOrNull()?.chatCompletionsUrl.orEmpty()
            if (unsavedApiKey.isNotBlank() &&
                expectedKeyEndpoint.isNotBlank() &&
                expectedKeyEndpoint != normalizedEndpoint
            ) {
                _aiTestState.value = ProxyTestState(
                    testing = false,
                    success = false,
                    detail = "未保存的 API Key 与当前接口地址不匹配，已阻止发送，请重新填写"
                )
                return@launch
            }
            _aiTestState.value = ProxyTestState(testing = true, detail = "正在使用固定测试文本「Hello」测试连接…")
            val res = translationCoordinator.testAiConnection(
                rawBaseUrl = baseUrl,
                model = model,
                unsavedApiKey = unsavedApiKey.takeIf { it.isNotBlank() }
            )
            _aiTestState.value = res.fold(
                onSuccess = { msg -> ProxyTestState(testing = false, success = true, detail = msg) },
                onFailure = { ex -> ProxyTestState(testing = false, success = false, detail = ex.message ?: "连接测试失败") }
            )
        }
    }

    fun confirmAiTranslationAuthorization(normalizedEndpoint: String, host: String, includeSubject: Boolean, scope: String) {
        viewModelScope.launch {
            preferences.confirmTranslationAiAuthorization(normalizedEndpoint, host, includeSubject, scope)
            _message.value = "已记住 AI 翻译授权：$host（${if (includeSubject) "主题+正文" else "仅正文"}）"
        }
    }

    fun revokeAiTranslationConsent() {
        viewModelScope.launch {
            preferences.clearTranslationAiConfirmation()
            _message.value = "已撤回云端 AI 翻译确认"
        }
    }

    fun setAccountCloudTranslationBlocked(accountId: Long, blocked: Boolean) {
        viewModelScope.launch {
            preferences.setAccountCloudTranslationBlocked(accountId, blocked)
            translationCoordinator.clearCache()
            _translationCacheStats.value = translationCoordinator.cacheStats()
        }
    }

    fun clearTranslationCache() {
        translationCoordinator.clearCache()
        _translationCacheStats.value = translationCoordinator.cacheStats()
        _message.value = "已清空翻译内存缓存"
    }
}
