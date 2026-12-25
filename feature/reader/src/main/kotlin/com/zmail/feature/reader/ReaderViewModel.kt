package com.zmail.feature.reader

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zmail.core.security.BodyTokenStore
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.AttachmentEntity
import com.zmail.core.storage.BlobStore
import com.zmail.core.storage.MessageEntity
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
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

    private val _threadMessages = MutableStateFlow<List<MessageEntity>>(emptyList())
    val threadMessages: StateFlow<List<MessageEntity>> = _threadMessages.asStateFlow()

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

    fun load(forceAllowRemoteImages: Boolean) {
        val targetId = activeMessageId.value
        if (targetId <= 0L) {
            _state.value = ReaderUiState.Error("无效邮件 ID")
            return
        }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = ReaderUiState.Error(formatReaderLoadError(e.message))
            }
        }
    }

    suspend fun exportAttachmentToCache(cacheDir: File, attachment: AttachmentEntity): File? =
        withContext(Dispatchers.IO) {
            val bytes = blobStore.read(attachment.blobKey) ?: return@withContext null
            val outDir = File(cacheDir, "shared_attachments/${attachment.id}").apply { mkdirs() }
            val file = File(outDir, attachmentName(attachment.filename, attachment.id))
            val outCanonical = outDir.canonicalPath + File.separator
            if (!file.canonicalPath.startsWith(outCanonical)) return@withContext null
            file.writeBytes(bytes)
            file
        }

    suspend fun saveAttachment(key: String, destination: () -> java.io.OutputStream?) =
        withContext(Dispatchers.IO) {
            val source = blobStore.fileFor(key)?.takeIf { it.isFile } ?: return@withContext false
            source.inputStream().use { input ->
                destination()?.use { input.copyTo(it) } ?: return@withContext false
            }
            true
        }

    fun toggleStar() {
        val current = (_state.value as? ReaderUiState.Loaded)?.payload?.message ?: return
        viewModelScope.launch {
            val newStar = !current.isStarred
            writebackCoordinator.enqueueSetStarred(current.accountId, current.id, newStar)
            val loaded = _state.value as? ReaderUiState.Loaded ?: return@launch
            if (loaded.payload.message.id != current.id) return@launch
            val updated = loaded.payload.message.copy(isStarred = newStar)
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
