package com.zmail.feature.settings

import com.zmail.core.model.formatMailSize
import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.RemoteImagePolicy
import com.zmail.core.model.ThemeMode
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

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val preferences: AppPreferences,
    private val blobStore: BlobStore,
    private val database: ZmailDatabase,
    private val syncCoordinator: TieredSyncCoordinator,
    private val backupCoordinator: BackupCoordinator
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
}
