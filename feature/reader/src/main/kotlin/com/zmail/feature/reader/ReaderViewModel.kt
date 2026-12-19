package com.zmail.feature.reader

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zmail.core.security.BodyTokenStore
import com.zmail.core.storage.AttachmentEntity
import com.zmail.core.storage.BlobStore
import com.zmail.core.storage.MessageEntity
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.sync.LoadedReaderPayload
import com.zmail.core.sync.TieredSyncCoordinator
import com.zmail.core.sync.WritebackCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

sealed interface ReaderUiState {
    data object Loading : ReaderUiState
    data class Loaded(val payload: LoadedReaderPayload) : ReaderUiState
    data class Error(val message: String) : ReaderUiState
}

@HiltViewModel
class ReaderViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val database: ZmailDatabase,
    private val syncCoordinator: TieredSyncCoordinator,
    private val writebackCoordinator: WritebackCoordinator,
    val bodyTokenStore: BodyTokenStore,
    private val blobStore: BlobStore
) : ViewModel() {

    private val initialMessageId: Long = savedStateHandle.get<Long>("messageId") ?: -1L
    private val activeMessageId = MutableStateFlow(initialMessageId)
    private var activeToken: String? = null
    private var threadJob: Job? = null
    private val cleared = AtomicBoolean(false)

    private val _state = MutableStateFlow<ReaderUiState>(ReaderUiState.Loading)
    val state: StateFlow<ReaderUiState> = _state.asStateFlow()

    private val _threadMessages = MutableStateFlow<List<MessageEntity>>(emptyList())
    val threadMessages: StateFlow<List<MessageEntity>> = _threadMessages.asStateFlow()

    init {
        load(forceAllowRemoteImages = false)
    }

    fun switchToMessage(id: Long) {
        if (id <= 0L || id == activeMessageId.value) return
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
            load(forceAllowRemoteImages = true)
            onDone(if (domainLevel) "已信任域名 @$pattern" else "已信任发件人 $pattern")
        }
    }

    fun load(forceAllowRemoteImages: Boolean) {
        val targetId = activeMessageId.value
        if (targetId <= 0L) {
            _state.value = ReaderUiState.Error("无效邮件 ID")
            return
        }
        viewModelScope.launch {
            _state.value = ReaderUiState.Loading
            try {
                val payload = syncCoordinator.loadMessageForReader(targetId, forceAllowRemoteImages)
                activeToken?.let { if (it != payload.bodyToken) bodyTokenStore.remove(it) }
                activeToken = payload.bodyToken
                if (!payload.message.isSeen) {
                    writebackCoordinator.enqueueSetSeen(payload.message.accountId, targetId, true)
                }
                _state.value = ReaderUiState.Loaded(payload)
                val convId = payload.message.conversationId
                if (!convId.isNullOrBlank()) {
                    threadJob?.cancel()
                    threadJob = viewModelScope.launch {
                        database.messageDao()
                            .observeConversationMessages(payload.message.accountId, convId)
                            .collect { list -> _threadMessages.value = list }
                    }
                } else {
                    threadJob?.cancel()
                    _threadMessages.value = emptyList()
                }
            } catch (e: Exception) {
                _state.value = ReaderUiState.Error(e.message ?: "读取邮件正文失败")
            }
        }
    }

    suspend fun exportAttachmentToCache(cacheDir: File, attachment: AttachmentEntity): File? =
        withContext(Dispatchers.IO) {
            val bytes = blobStore.read(attachment.blobKey) ?: return@withContext null
            val outDir = File(cacheDir, "shared_attachments").apply { if (!exists()) mkdirs() }
            val cleaned = attachment.filename
                .replace(Regex("[/\\\\:*?\"<>|]"), "_")
                .trim()
                .trimStart('.')
            val safeName = cleaned.ifBlank { "attachment_${attachment.id}" }
            val file = File(outDir, safeName)
            val outCanonical = outDir.canonicalPath + File.separator
            if (!file.canonicalPath.startsWith(outCanonical)) return@withContext null
            file.writeBytes(bytes)
            file
        }

    fun toggleStar() {
        val current = (_state.value as? ReaderUiState.Loaded)?.payload?.message ?: return
        viewModelScope.launch {
            val newStar = !current.isStarred
            writebackCoordinator.enqueueSetStarred(current.accountId, current.id, newStar)
            val updated = current.copy(isStarred = newStar)
            val loaded = _state.value as? ReaderUiState.Loaded ?: return@launch
            _state.value = loaded.copy(payload = loaded.payload.copy(message = updated))
        }
    }

    fun markUnread(onDone: () -> Unit) {
        val current = (_state.value as? ReaderUiState.Loaded)?.payload?.message ?: return
        viewModelScope.launch {
            writebackCoordinator.enqueueSetSeen(current.accountId, current.id, false)
            onDone()
        }
    }

    fun deleteMessage(onDone: () -> Unit) {
        val current = (_state.value as? ReaderUiState.Loaded)?.payload?.message ?: return
        viewModelScope.launch {
            writebackCoordinator.enqueueDelete(current.accountId, current.id)
            onDone()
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
