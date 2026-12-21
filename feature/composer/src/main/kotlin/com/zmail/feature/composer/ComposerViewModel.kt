package com.zmail.feature.composer

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zmail.core.model.ComposeMode
import com.zmail.core.model.EmailAliasResolver
import com.zmail.core.model.MailAddress
import com.zmail.core.model.OutgoingAttachment
import com.zmail.core.model.OutgoingMessage
import com.zmail.core.sync.AttachmentPolicy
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import javax.inject.Inject

data class ComposerAttachmentItem(
    val filename: String,
    val mimeType: String,
    val bytes: ByteArray,
    val blobKey: String? = null
)

private data class ComposerSnapshot(
    val to: String = "",
    val cc: String = "",
    val subject: String = "",
    val body: String = "",
    val attachmentSignature: List<String> = emptyList()
)

@HiltViewModel
class ComposerViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val database: ZmailDatabase,
    private val blobStore: BlobStore,
    private val outboxCoordinator: OutboxCoordinator
) : ViewModel() {

    private var thread = ComposerThread(
        ComposeMode.entries.firstOrNull { it.name == savedStateHandle.get<String>("mode") } ?: ComposeMode.NEW,
        savedStateHandle.get<Long>("replyMessageId")?.takeIf { it > 0 }
    )
    val composeMode: ComposeMode get() = thread.mode
    private var draftId: Long? = null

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

    private val _recentRecipients = MutableStateFlow<List<String>>(emptyList())
    val recentRecipients: StateFlow<List<String>> = _recentRecipients.asStateFlow()

    private val _baseline = MutableStateFlow(ComposerSnapshot())

    val hasUnsavedChanges: StateFlow<Boolean> = combine(
        _toInput,
        _ccInput,
        _subject,
        _body,
        _attachments,
        _baseline
    ) { values ->
        val to = values[0] as String
        val cc = values[1] as String
        val subj = values[2] as String
        val b = values[3] as String
        @Suppress("UNCHECKED_CAST")
        val atts = values[4] as List<ComposerAttachmentItem>
        val base = values[5] as ComposerSnapshot
        val hasContent = to.isNotBlank() || cc.isNotBlank() || subj.isNotBlank() || b.isNotBlank() || atts.isNotEmpty()
        if (!hasContent) return@combine false
        val current = ComposerSnapshot(
            to = to,
            cc = cc,
            subject = subj,
            body = b,
            attachmentSignature = atts.map { "${it.filename}:${it.bytes.size}" }
        )
        current != base
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private val tasks = ComposerTasks(viewModelScope) { _statusMessage.value = it.message ?: "操作失败" }
    val busy = tasks.busy

    init {
        tasks.start {
            _recentRecipients.value = withContext(Dispatchers.IO) {
                database.messageDao().getRecentSenderEmails(12)
            }
            val replyMessageId = thread.sourceId
            if (replyMessageId != null) {
                prefillFromMessage(replyMessageId)
            } else {
                val first = database.accountDao().getActiveByTier("P0_PINNED").firstOrNull()
                    ?: database.accountDao().getAll().firstOrNull { it.status == "ACTIVE" }
                if (first != null) _selectedAccountId.value = first.id
            }
        }
    }

    private fun captureBaseline() {
        _baseline.value = ComposerSnapshot(
            to = _toInput.value,
            cc = _ccInput.value,
            subject = _subject.value,
            body = _body.value,
            attachmentSignature = _attachments.value.map { "${it.filename}:${it.bytes.size}" }
        )
    }

    private suspend fun prefillFromMessage(msgId: Long) {
        val msg = database.messageDao().getById(msgId) ?: return
        _selectedAccountId.value = msg.accountId
        thread = thread.withSource(msg)

        val quotedPlain = withContext(Dispatchers.IO) {
            blobStore.read(msg.bodyPlainBlob)?.toString(StandardCharsets.UTF_8).orEmpty().take(4000)
        }
        val headerPrefix = "\n\n--- 原始邮件 ---\n发件人: ${msg.fromName.ifBlank { msg.fromAddr }}\n主题: ${msg.subject}\n\n$quotedPlain"

        when (thread.mode) {
            ComposeMode.REPLY -> {
                _toInput.value = msg.fromAddr
                _subject.value = if (msg.subject.startsWith("Re:", ignoreCase = true)) msg.subject else "Re: ${msg.subject}"
                _body.value = headerPrefix
            }
            ComposeMode.REPLY_ALL -> {
                val ownEmail = database.accountDao().getById(msg.accountId)?.email?.lowercase().orEmpty()
                val ownAliases = database.aliasDao().getForAccount(msg.accountId).map { it.aliasEmail }
                val senderLower = msg.fromAddr.lowercase()
                val parsedTo = runCatching { json.decodeFromString<List<MailAddress>>(msg.toJson) }.getOrDefault(emptyList())
                val parsedCc = runCatching { json.decodeFromString<List<MailAddress>>(msg.ccJson) }.getOrDefault(emptyList())
                val ccRecipients = (parsedTo + parsedCc)
                    .map { it.address.trim() }
                    .filter {
                        it.isNotBlank() &&
                            !EmailAliasResolver.matchesAddress(it, ownEmail, ownAliases) &&
                            it.lowercase() != senderLower
                    }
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
        captureBaseline()
    }

    fun selectAccount(accountId: Long) { _selectedAccountId.value = accountId }
    fun updateTo(value: String) { _toInput.value = value }
    fun updateCc(value: String) { _ccInput.value = value }
    fun updateSubject(value: String) { _subject.value = value }
    fun updateBody(value: String) { _body.value = value }

    fun addAttachmentsFromUris(resolver: ContentResolver, uris: List<Uri>) {
        val account = activeAccounts.value.firstOrNull { it.id == selectedAccountId.value }
        val policy = account?.let { AttachmentPolicy.forAccount(it) } ?: AttachmentPolicy.SMTP
        tasks.start {
            val currentTotal = _attachments.value.sumOf { it.bytes.size.toLong() }
            var runningTotal = currentTotal
            val added = mutableListOf<ComposerAttachmentItem>()
            withContext(Dispatchers.IO) {
                for (uri in uris) {
                    val name = queryDisplayName(resolver, uri) ?: "attachment"
                    val reportedSize = queryDisplaySize(resolver, uri)
                    if (reportedSize > 0L && runningTotal + reportedSize > policy.maxBytes) {
                        _statusMessage.value = "${policy.limitMessage}，已跳过 $name"
                        continue
                    }
                    val mime = resolver.getType(uri) ?: "application/octet-stream"
                    val remaining = (policy.maxBytes - runningTotal).coerceAtLeast(0L)
                    if (remaining <= 0L) {
                        _statusMessage.value = "${policy.limitMessage}，已跳过 $name"
                        continue
                    }
                    val bytes = readBytesCapped(resolver, uri, remaining)
                    if (bytes == null) {
                        _statusMessage.value = "${policy.limitMessage} 或无法读取，已跳过 $name"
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
        if (busy.value) return
        val list = _attachments.value.toMutableList()
        if (index in list.indices) {
            list.removeAt(index)
            _attachments.value = list
        }
    }

    fun loadDraft(draft: DraftEntity) {
        tasks.load(read = {
            val restoredThread = ComposerThread.restore(draft) { database.messageDao().getById(it) }
            val items = withContext(Dispatchers.IO) {
                parseDraftAttachmentRefs(draft.attachmentsJson).map { (name, mime, key) ->
                    val bytes = blobStore.read(key) ?: error("无法载入草稿附件：$name")
                    ComposerAttachmentItem(name, mime, bytes, blobKey = key)
                }
            }
            restoredThread to items
        }) { (restoredThread, restored) ->
            draftId = draft.id
            thread = restoredThread
            _selectedAccountId.value = draft.accountId
            _toInput.value = draft.toJson
            _ccInput.value = draft.ccJson
            _subject.value = draft.subject
            _body.value = draft.bodyText
            _attachments.value = restored
            captureBaseline()
            _statusMessage.value = "已载入草稿"
        }
    }

    fun deleteDraft(id: Long) {
        tasks.start {
            val draft = database.draftDao().getById(id)
            database.draftDao().deleteById(id)
            if (draft != null) {
                withContext(Dispatchers.IO) {
                    parseDraftAttachmentRefs(draft.attachmentsJson).forEach { (_, _, key) ->
                        blobStore.delete(key)
                    }
                }
            }
            if (draftId == id) {
                draftId = null
                _attachments.value = _attachments.value.map { it.copy(blobKey = null) }
            }
        }
    }

    fun saveDraft(onSaved: (() -> Unit)? = null) {
        val accId = _selectedAccountId.value ?: return
        tasks.start {
            val updatedAttachments = withContext(Dispatchers.IO) {
                _attachments.value.map { att ->
                    if (!att.blobKey.isNullOrBlank()) att
                    else att.copy(blobKey = blobStore.write(att.bytes, "draft_att"))
                }
            }
            _attachments.value = updatedAttachments
            val attachmentsJson = buildJsonArray {
                updatedAttachments.forEach { att ->
                    val key = att.blobKey ?: return@forEach
                    add(buildJsonObject {
                        put("filename", att.filename)
                        put("mimeType", att.mimeType)
                        put("blobKey", key)
                    })
                }
            }.toString()

            val existing = draftId?.let { database.draftDao().getById(it) }
            val newKeys = updatedAttachments.mapNotNull { it.blobKey }.toSet()
            if (existing != null) {
                val oldKeys = com.zmail.core.storage.DraftAttachmentRefs.extractBlobKeys(existing.attachmentsJson)
                val obsoleteKeys = oldKeys.filter { it !in newKeys }
                if (obsoleteKeys.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        obsoleteKeys.forEach { blobStore.delete(it) }
                    }
                }
            }
            val nextRev = (existing?.revision ?: 0) + 1
            draftId = database.draftDao().upsert(
                DraftEntity(
                    id = draftId ?: 0L,
                    accountId = accId,
                    replyToMessageId = thread.sourceId,
                    mode = thread.mode.name,
                    toJson = _toInput.value,
                    ccJson = _ccInput.value,
                    subject = _subject.value,
                    bodyText = _body.value,
                    attachmentsJson = attachmentsJson,
                    revision = nextRev
                )
            )
            captureBaseline()
            _statusMessage.value = "草稿已保存"
            onSaved?.invoke()
        }
    }

    fun send(onQueued: () -> Unit) {
        if (busy.value) return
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

        tasks.start {
            try {
                val outgoing = OutgoingMessage(
                    from = MailAddress(account.displayName, account.email),
                    to = toList,
                    cc = ccList,
                    subject = _subject.value.ifBlank { "(无主题)" },
                    plainBody = _body.value,
                    inReplyTo = thread.inReplyTo,
                    references = thread.references,
                    attachments = _attachments.value.map { OutgoingAttachment(it.filename, it.mimeType, it.bytes) }
                )
                outboxCoordinator.enqueueSend(account.id, outgoing, draftId = draftId)
                onQueued()
            } catch (e: Exception) {
                _statusMessage.value = "加入发件队列失败：${e.message}"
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

    private fun parseDraftAttachmentRefs(rawJson: String): List<Triple<String, String, String>> {
        if (rawJson.isBlank() || rawJson == "[]") return emptyList()
        return json.parseToJsonElement(rawJson).jsonArray.map { el ->
            val obj = el.jsonObject
            val name = obj["filename"]?.jsonPrimitive?.contentOrNull ?: "attachment"
            val mime = obj["mimeType"]?.jsonPrimitive?.contentOrNull ?: "application/octet-stream"
            val key = obj["blobKey"]?.jsonPrimitive?.contentOrNull ?: error("草稿附件信息不完整")
            Triple(name, mime, key)
        }
    }

    private fun readBytesCapped(resolver: ContentResolver, uri: Uri, maxBytes: Long): ByteArray? {
        return runCatching {
            resolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) return@use null
                    out.write(buf, 0, read)
                }
                out.toByteArray()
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
