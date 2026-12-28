package com.zmail.feature.reader

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zmail.core.model.BodyState
import com.zmail.core.security.BodyTokenStore
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.BlobStore
import com.zmail.core.storage.ConversationItem
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.sync.LoadedReaderPayload
import com.zmail.core.sync.TieredSyncCoordinator
import com.zmail.core.sync.WritebackCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

sealed interface ReaderUiState {
    data object Loading : ReaderUiState
    data class Loaded(val payload: LoadedReaderPayload, val retryingAttachments: Boolean = false) : ReaderUiState
    data class Error(val message: String) : ReaderUiState
}

@HiltViewModel
class ReaderViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val database: ZmailDatabase,
    private val syncCoordinator: TieredSyncCoordinator,
    private val writebackCoordinator: WritebackCoordinator,
    val bodyTokenStore: BodyTokenStore,
    private val blobStore: BlobStore,
    private val appPreferences: AppPreferences
) : ViewModel() {

    private val initialMessageId: Long = savedStateHandle.get<Long>("messageId") ?: -1L
    private val activeMessageId = MutableStateFlow(initialMessageId)
    private var activeToken: String? = null
    private var loadJob: Job? = null
    private var threadJob: Job? = null
    private val cleared = AtomicBoolean(false)

    private val _state = MutableStateFlow<ReaderUiState>(ReaderUiState.Loading)
    val state: StateFlow<ReaderUiState> = _state.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice = _notice.asStateFlow()

    fun consumeNotice() {
        _notice.value = null
    }

    private val _threadMessages = MutableStateFlow<List<ConversationItem>>(emptyList())
    val threadMessages: StateFlow<List<ConversationItem>> = _threadMessages.asStateFlow()

    val readerTextZoom: StateFlow<Int> = appPreferences.settingsFlow
        .map { it.readerTextZoom }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 100)

    init {
        load(forceAllowRemoteImages = false)
    }

    fun cycleTextZoom(): Int {
        val steps = listOf(85, 100, 115, 130)
        val current = readerTextZoom.value
        val next = steps.firstOrNull { it > current } ?: steps.first()
        viewModelScope.launch { appPreferences.setReaderTextZoom(next) }
        return next
    }

    fun switchToMessage(id: Long) {
        if (id <= 0L || id == activeMessageId.value) return
        threadJob?.cancel()
        _threadMessages.value = emptyList()
        activeMessageId.value = id
        load(forceAllowRemoteImages = false)
    }

    fun trustSenderForImages(domainLevel: Boolean, onDone: (String) -> Unit = {}) {
        val current = (_state.value as? ReaderUiState.Loaded)?.payload?.message ?: return
        val email = current.fromAddr.trim().lowercase()
        val pattern = if (domainLevel) email.substringAfter('@', "") else email
        if (pattern.isBlank()) return
        val matchType = if (domainLevel) "DOMAIN" else "SENDER"
        viewModelScope.launch {
            syncCoordinator.trustImageSender(pattern, matchType)
            if (activeMessageId.value != current.id) return@launch
            load(forceAllowRemoteImages = true)
            onDone(if (domainLevel) "已信任域名 @$pattern" else "已信任发件人 $pattern")
        }
    }

    fun load(
        forceAllowRemoteImages: Boolean,
        retryAttachments: Boolean = false
    ) {
        val targetId = activeMessageId.value
        if (targetId <= 0L) {
            _state.value = ReaderUiState.Error("无效邮件 ID")
            return
        }
        val previous = (_state.value as? ReaderUiState.Loaded)?.takeIf {
            retryAttachments && it.payload.message.id == targetId
        }
        if (previous?.retryingAttachments == true) return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.value = previous?.copy(retryingAttachments = true) ?: ReaderUiState.Loading
            try {
                val payload = syncCoordinator.loadMessageForReader(targetId, forceAllowRemoteImages, retryAttachments)
                activeToken?.let { if (it != payload.bodyToken) bodyTokenStore.remove(it) }
                activeToken = payload.bodyToken
                _state.value = ReaderUiState.Loaded(payload)
                if (retryAttachments) {
                    _notice.value = if (payload.message.bodyState == BodyState.PARTIAL.name)
                        "部分附件仍未下载，已保留可用内容" else "附件已重新加载"
                }
                val convId = payload.message.conversationId
                if (!convId.isNullOrBlank()) {
                    threadJob?.cancel()
                    threadJob = viewModelScope.launch {
                        database.messageDao()
                            .observeConversationMessages(payload.message.accountId, convId)
                            .distinctUntilChanged()
                            .collect { list ->
                                _threadMessages.value = list
                                // A split-pane list can change flags while this reader stays open.
                                val current = _state.value as? ReaderUiState.Loaded ?: return@collect
                                val message = current.payload.message
                                val row = list.firstOrNull { it.id == message.id } ?: return@collect
                                if (message.isStarred != row.isStarred) {
                                    _state.value = current.copy(payload = current.payload.copy(
                                        message = message.copy(isStarred = row.isStarred)
                                    ))
                                }
                            }
                    }
                } else {
                    threadJob?.cancel()
                    _threadMessages.value = emptyList()
                }
                // A failed local flag update must not hide a successfully loaded body.
                if (!payload.message.isSeen && !retryAttachments) {
                    saveFlag(targetId) {
                        writebackCoordinator.enqueueSetSeen(payload.message.accountId, targetId, true)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (previous != null) {
                    val current = _state.value as? ReaderUiState.Loaded
                    _state.value = current?.copy(retryingAttachments = false) ?: previous
                    _notice.value = "附件重试失败，已保留原有正文和附件"
                } else {
                    _state.value = ReaderUiState.Error(formatReaderLoadError(e.message))
                }
            }
        }
    }

    suspend fun saveAttachment(key: String, destination: () -> java.io.OutputStream?) =
        withContext(Dispatchers.IO) { blobStore.copyTo(key, destination) }

    private suspend fun saveFlag(messageId: Long, change: suspend () -> Int): Boolean {
        val result = try {
            change()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
        if (activeMessageId.value != messageId) return false
        if (result == 1) return true
        _notice.value = if (result == 0) "邮件已移动或删除，请刷新列表" else "邮件标记未保存，请重试"
        return false
    }

    fun toggleStar() {
        val current = (_state.value as? ReaderUiState.Loaded)?.payload?.message ?: return
        viewModelScope.launch {
            val newStar = !current.isStarred
            val saved = saveFlag(current.id) {
                writebackCoordinator.enqueueSetStarred(current.accountId, current.id, newStar)
            }
            if (!saved) return@launch
            val loaded = _state.value as? ReaderUiState.Loaded ?: return@launch
            if (loaded.payload.message.id != current.id) return@launch
            val updated = loaded.payload.message.copy(isStarred = newStar)
            _state.value = loaded.copy(payload = loaded.payload.copy(message = updated))
        }
    }

    fun markUnread(onDone: () -> Unit) {
        val current = (_state.value as? ReaderUiState.Loaded)?.payload?.message ?: return
        viewModelScope.launch {
            val saved = saveFlag(current.id) {
                writebackCoordinator.enqueueSetSeen(current.accountId, current.id, false)
            }
            if (saved) onDone()
        }
    }

    /** Called strictly from WebView's background `shouldInterceptRequest` thread. */
    fun fetchRemoteImageBlocking(accountId: Long, url: String): Pair<String, ByteArray>? {
        if (cleared.get()) return null
        return runBlocking {
            withTimeoutOrNull(15_000L) {
                syncCoordinator.fetchRemoteImageForAccount(accountId, url)
            }
        }
    }

    override fun onCleared() {
        cleared.set(true)
        activeToken?.let { bodyTokenStore.remove(it) }
        super.onCleared()
    }
}

internal fun formatReaderLoadError(rawError: String?): String {
    val raw = rawError?.trim().orEmpty()
    if (raw.isEmpty()) return "读取邮件正文失败，请检查网络或代理后重试"
    val lower = raw.lowercase()
    if (("limit=" in lower && "content=" in lower) ||
        "unexpected end of stream" in lower ||
        "unexpected eof" in lower ||
        "connection reset" in lower
    ) {
        return "读取正文时连接提前断开，请检查网络或代理后重试"
    }
    return com.zmail.core.model.LoginErrorDiagnostics.diagnose(
        rawError = raw,
        preset = com.zmail.core.model.ProviderPreset.CUSTOM_IMAP,
        isSmtp = false
    )
}
