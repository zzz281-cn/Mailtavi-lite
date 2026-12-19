package com.zmail.feature.composer

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zmail.core.model.ComposeMode
import com.zmail.core.model.MailAddress
import com.zmail.core.model.OutgoingAttachment
import com.zmail.core.model.OutgoingMessage
import com.zmail.core.smtp.MimeBuilder
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.BlobStore
import com.zmail.core.storage.DraftEntity
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.sync.OutboxCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import javax.inject.Inject

data class ComposerAttachmentItem(
    val filename: String,
    val mimeType: String,
    val bytes: ByteArray
)

@HiltViewModel
class ComposerViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val database: ZmailDatabase,
    private val blobStore: BlobStore,
    private val outboxCoordinator: OutboxCoordinator
) : ViewModel() {

    private val mode: ComposeMode = runCatching {
        ComposeMode.valueOf(savedStateHandle.get<String>("mode") ?: ComposeMode.NEW.name)
    }.getOrDefault(ComposeMode.NEW)
    private val replyMessageId: Long = savedStateHandle.get<Long>("replyMessageId") ?: -1L
    private var draftId: Long? = null
    private var inReplyTo: String? = null
    private var references: String? = null

    private val json = Json { ignoreUnknownKeys = true }

    val activeAccounts: StateFlow<List<AccountEntity>> = database.accountDao()
        .observeAllActiveAccounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val drafts: StateFlow<List<DraftEntity>> = database.draftDao()
        .observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _selectedAccountId = MutableStateFlow<Long?>(null)
    val selectedAccountId: StateFlow<Long?> = _selectedAccountId.asStateFlow()

    private val _toInput = MutableStateFlow("")
    val toInput: StateFlow<String> = _toInput.asStateFlow()

    private val _ccInput = MutableStateFlow("")
    val ccInput: StateFlow<String> = _ccInput.asStateFlow()

    private val _subject = MutableStateFlow("")
    val subject: StateFlow<String> = _subject.asStateFlow()

    private val _body = MutableStateFlow("")
    val body: StateFlow<String> = _body.asStateFlow()

    private val _attachments = MutableStateFlow<List<ComposerAttachmentItem>>(emptyList())
    val attachments: StateFlow<List<ComposerAttachmentItem>> = _attachments.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _sending = MutableStateFlow(false)
    val sending: StateFlow<Boolean> = _sending.asStateFlow()

    init {
        viewModelScope.launch {
            if (replyMessageId > 0L) {
                prefillFromMessage(replyMessageId)
            } else {
                val first = database.accountDao().getActiveByTier("P0_PINNED").firstOrNull()
                if (first != null) _selectedAccountId.value = first.id
            }
        }
    }

    private suspend fun prefillFromMessage(msgId: Long) {
        val msg = database.messageDao().getById(msgId) ?: return
        _selectedAccountId.value = msg.accountId
        inReplyTo = msg.messageId
        references = msg.messageId

        val quotedPlain = withContext(Dispatchers.IO) {
            blobStore.read(msg.bodyPlainBlob)?.toString(StandardCharsets.UTF_8).orEmpty().take(4000)
        }
        val headerPrefix = "\n\n--- 原始邮件 ---\n发件人: ${msg.fromName.ifBlank { msg.fromAddr }}\n主题: ${msg.subject}\n\n$quotedPlain"

        when (mode) {
            ComposeMode.REPLY -> {
                _toInput.value = msg.fromAddr
                _subject.value = if (msg.subject.startsWith("Re:", ignoreCase = true)) msg.subject else "Re: ${msg.subject}"
                _body.value = headerPrefix
            }
            ComposeMode.REPLY_ALL -> {
                val ownEmail = database.accountDao().getById(msg.accountId)?.email?.lowercase().orEmpty()
                val senderLower = msg.fromAddr.lowercase()
                val parsedTo = runCatching { json.decodeFromString<List<MailAddress>>(msg.toJson) }.getOrDefault(emptyList())
                val parsedCc = runCatching { json.decodeFromString<List<MailAddress>>(msg.ccJson) }.getOrDefault(emptyList())
                val ccRecipients = (parsedTo + parsedCc)
                    .map { it.address.trim() }
                    .filter { it.isNotBlank() && it.lowercase() != ownEmail && it.lowercase() != senderLower }
                    .distinctBy { it.lowercase() }
                _toInput.value = msg.fromAddr
                _ccInput.value = ccRecipients.joinToString(", ")
                _subject.value = if (msg.subject.startsWith("Re:", ignoreCase = true)) msg.subject else "Re: ${msg.subject}"
                _body.value = headerPrefix
            }
            ComposeMode.FORWARD -> {
                _subject.value = if (msg.subject.startsWith("Fwd:", ignoreCase = true)) msg.subject else "Fwd: ${msg.subject}"
                _body.value = headerPrefix
            }
            ComposeMode.NEW -> Unit
        }
    }

    fun selectAccount(accountId: Long) { _selectedAccountId.value = accountId }
    fun updateTo(value: String) { _toInput.value = value }
    fun updateCc(value: String) { _ccInput.value = value }
    fun updateSubject(value: String) { _subject.value = value }
    fun updateBody(value: String) { _body.value = value }

    fun addAttachmentsFromUris(resolver: ContentResolver, uris: List<Uri>) {
        viewModelScope.launch {
            val currentTotal = _attachments.value.sumOf { it.bytes.size.toLong() }
            var runningTotal = currentTotal
            val added = mutableListOf<ComposerAttachmentItem>()
            withContext(Dispatchers.IO) {
                for (uri in uris) {
                    val name = queryDisplayName(resolver, uri) ?: "attachment"
                    val reportedSize = queryDisplaySize(resolver, uri)
                    if (reportedSize > 0L && runningTotal + reportedSize > MimeBuilder.MAX_TOTAL_ATTACHMENTS_BYTES) {
                        _statusMessage.value = "附件总大小不能超过 20 MB，已跳过 $name"
                        continue
                    }
                    val mime = resolver.getType(uri) ?: "application/octet-stream"
                    val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: continue
                    if (runningTotal + bytes.size > MimeBuilder.MAX_TOTAL_ATTACHMENTS_BYTES) {
                        _statusMessage.value = "附件总大小不能超过 20 MB，已跳过 $name"
                        continue
                    }
                    runningTotal += bytes.size
                    added += ComposerAttachmentItem(name, mime, bytes)
                }
            }
            if (added.isNotEmpty()) {
                _attachments.value = _attachments.value + added
            }
        }
    }

    fun removeAttachment(index: Int) {
        val list = _attachments.value.toMutableList()
        if (index in list.indices) {
            list.removeAt(index)
            _attachments.value = list
        }
    }

    fun loadDraft(draft: DraftEntity) {
        draftId = draft.id
        _selectedAccountId.value = draft.accountId
        _toInput.value = draft.toJson
        _ccInput.value = draft.ccJson
        _subject.value = draft.subject
        _body.value = draft.bodyText
        _statusMessage.value = "已载入草稿"
    }

    fun deleteDraft(id: Long) {
        viewModelScope.launch {
            database.draftDao().deleteById(id)
            if (draftId == id) draftId = null
        }
    }

    fun saveDraft() {
        val accId = _selectedAccountId.value ?: return
        viewModelScope.launch {
            val existing = draftId?.let { database.draftDao().getById(it) }
            val nextRev = (existing?.revision ?: 0) + 1
            draftId = database.draftDao().upsert(
                DraftEntity(
                    id = draftId ?: 0L,
                    accountId = accId,
                    replyToMessageId = replyMessageId.takeIf { it > 0L },
                    mode = mode.name,
                    toJson = _toInput.value,
                    ccJson = _ccInput.value,
                    subject = _subject.value,
                    bodyText = _body.value,
                    revision = nextRev
                )
            )
            _statusMessage.value = "草稿已保存"
        }
    }

    fun send(onQueued: () -> Unit) {
        val accId = _selectedAccountId.value
        val account = activeAccounts.value.firstOrNull { it.id == accId }
        if (account == null) {
            _statusMessage.value = "请选择发件账号"
            return
        }
        val toList = parseAddressList(_toInput.value)
        val ccList = parseAddressList(_ccInput.value)
        if (toList.isEmpty() && ccList.isEmpty()) {
            _statusMessage.value = "请填写至少一个收件人邮箱"
            return
        }

        _sending.value = true
        viewModelScope.launch {
            try {
                val outgoing = OutgoingMessage(
                    from = MailAddress(account.displayName, account.email),
                    to = toList,
                    cc = ccList,
                    subject = _subject.value.ifBlank { "(无主题)" },
                    plainBody = _body.value,
                    inReplyTo = inReplyTo,
                    references = references,
                    attachments = _attachments.value.map { OutgoingAttachment(it.filename, it.mimeType, it.bytes) }
                )
                outboxCoordinator.enqueueSend(account.id, outgoing, draftId = draftId)
                onQueued()
            } catch (e: Exception) {
                _statusMessage.value = "加入发件队列失败：${e.message}"
            } finally {
                _sending.value = false
            }
        }
    }

    fun consumeMessage() { _statusMessage.value = null }

    private fun parseAddressList(raw: String): List<MailAddress> = raw
        .split(',', ';', '，', '；', '\n')
        .map { it.trim() }
        .filter { '@' in it }
        .map { MailAddress("", it) }

    private fun queryDisplayName(resolver: ContentResolver, uri: Uri): String? {
        return runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    private fun queryDisplaySize(resolver: ContentResolver, uri: Uri): Long {
        return runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
            } ?: -1L
        }.getOrDefault(-1L)
    }
}
