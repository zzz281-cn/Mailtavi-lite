package com.zmail.feature.composer

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.SavedStateHandle
import androidx.room.withTransaction
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zmail.core.model.ComposeMode
import com.zmail.core.model.EmailAliasResolver
import com.zmail.core.model.MailAddress
import com.zmail.core.model.OutgoingAttachment
import com.zmail.core.model.OutgoingMessage
import com.zmail.core.sync.AttachmentPolicy
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.BlobStore
import com.zmail.core.storage.BlobWrite
import com.zmail.core.storage.DraftAttachmentRefs
import com.zmail.core.storage.DraftEntity
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.sync.OutboxCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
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
import com.zmail.core.model.readTextPrefix
import javax.inject.Inject

data class UndoSendState(
    val draftId: Long,
    val accountId: Long,
    val totalSeconds: Int,
    val remainingSeconds: Int,
    val toSummary: String,
    val subject: String,
    val hasAttachments: Boolean,
    val committing: Boolean = false
)

data class ComposerAttachmentItem(
    val filename: String,
    val mimeType: String,
    val bytes: ByteArray,
    val blobKey: String? = null
)

internal data class ComposerSnapshot(
    val to: String = "",
    val cc: String = "",
    val subject: String = "",
    val body: String = "",
    val attachments: List<ComposerAttachmentItem> = emptyList(),
    val sender: Long? = null
) {
    val hasContent: Boolean get() = to.isNotBlank() || cc.isNotBlank() ||
        subject.isNotBlank() || body.isNotBlank() || attachments.isNotEmpty()

    fun changedFrom(saved: ComposerSnapshot): Boolean =
        (hasContent || saved.hasContent) && this != saved
}

@HiltViewModel
class ComposerViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val database: ZmailDatabase,
    private val blobStore: BlobStore,
    private val outboxCoordinator: OutboxCoordinator,
    private val appPreferences: AppPreferences
) : ViewModel() {

    private var thread = ComposerThread(
        ComposeMode.entries.firstOrNull { it.name == savedStateHandle.get<String>("mode") } ?: ComposeMode.NEW,
        savedStateHandle.get<Long>("replyMessageId")?.takeIf { it > 0 }
    )
    val composeMode: ComposeMode get() = thread.mode
    private var draftId: Long? = null
    private var draftRevision: Int? = null

    private val json = Json { ignoreUnknownKeys = true }

    val activeAccounts: StateFlow<List<AccountEntity>> = database.accountDao()
        .observeSendableAccounts()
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

    private val undoSendGuard = UndoSendGuard()
    val preparingUndoSend: StateFlow<Boolean> = undoSendGuard.isPreparing
    private val _undoSendState = MutableStateFlow<UndoSendState?>(null)
    val undoSendState: StateFlow<UndoSendState?> = _undoSendState.asStateFlow()

    private val _baseline = MutableStateFlow(ComposerSnapshot())

    private val edits = combine(_toInput, _ccInput, _subject, _body, _attachments) { to, cc, subject, body, files ->
        ComposerSnapshot(to, cc, subject, body, files)
    }
    val hasUnsavedChanges = combine(edits, _selectedAccountId, _baseline) { edit, sender, saved ->
        edit.copy(sender = sender).changedFrom(saved)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private val tasks = ComposerTasks(viewModelScope) { _statusMessage.value = it.message ?: "操作失败" }
    val busy = tasks.busy
    @Volatile private var sentOrDiscarded = false
    @Volatile private var readyForAutoSave = false
    private var undoJob: Job? = null
    private var pendingAccountId: Long? = null
    private var pendingDraftId: Long? = null
    private var pendingOutgoing: OutgoingMessage? = null
    private var pendingOnQueued: (() -> Unit)? = null
    internal var monotonicNowMs: () -> Long = { System.nanoTime() / 1_000_000L }

    init {
        tasks.start {
            _recentRecipients.value = withContext(Dispatchers.IO) {
                database.messageDao().getRecentSenderEmails(12)
            }
            val replyMessageId = thread.sourceId
            if (replyMessageId != null) {
                prefillFromMessage(replyMessageId)
            } else {
                val first = database.accountDao().getSendableByTier("P0_PINNED").firstOrNull()
                    ?: database.accountDao().getAll()
                        .filter { it.status == "ACTIVE" || it.status == "ERROR" }
                        .minByOrNull { if (it.status == "ACTIVE") 0 else 1 }
                if (first != null) _selectedAccountId.value = first.id
            }
            readyForAutoSave = true
        }
        startDraftAutoSave()
    }

    @OptIn(FlowPreview::class)
    private fun startDraftAutoSave() {
        viewModelScope.launch {
            combine(edits, _selectedAccountId) { edit, sender ->
                edit.copy(sender = sender)
            }
                .debounce(AUTO_SAVE_DEBOUNCE_MS)
                .collect { candidate ->
                    if (!readyForAutoSave || sentOrDiscarded || busy.value || undoSendGuard.isActiveOrPreparing() || _undoSendState.value != null) return@collect
                    if (!candidate.hasContent || candidate.sender == null) return@collect
                    if (!candidate.changedFrom(_baseline.value)) return@collect
                    saveDraft(silent = true)
                }
        }
    }

    fun cancelAutoSave() {
        sentOrDiscarded = true
    }

    private fun snapshot() = ComposerSnapshot(
        _toInput.value, _ccInput.value, _subject.value, _body.value,
        _attachments.value, _selectedAccountId.value
    )

    private suspend fun prefillFromMessage(msgId: Long) {
        val msg = database.messageDao().getById(msgId) ?: return
        _selectedAccountId.value = msg.accountId
        thread = thread.withSource(msg)

        val quotedPlain = withContext(Dispatchers.IO) {
            blobStore.withTextReader(msg.bodyPlainBlob) { it.readTextPrefix(4000) }.orEmpty()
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
        _baseline.value = snapshot()
    }

    fun selectAccount(accountId: Long) {
        if (undoSendGuard.isActiveOrPreparing() || _undoSendState.value != null) return
        _selectedAccountId.value = accountId
    }
    fun updateTo(value: String) {
        if (undoSendGuard.isActiveOrPreparing() || _undoSendState.value != null) return
        _toInput.value = value
    }
    fun updateCc(value: String) {
        if (undoSendGuard.isActiveOrPreparing() || _undoSendState.value != null) return
        _ccInput.value = value
    }
    fun updateSubject(value: String) {
        if (undoSendGuard.isActiveOrPreparing() || _undoSendState.value != null) return
        _subject.value = value
    }
    fun updateBody(value: String) {
        if (undoSendGuard.isActiveOrPreparing() || _undoSendState.value != null) return
        _body.value = value
    }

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
        if (busy.value || undoSendGuard.isActiveOrPreparing() || _undoSendState.value != null) return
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
            draftRevision = draft.revision
            thread = restoredThread
            _selectedAccountId.value = draft.accountId
            _toInput.value = draft.toJson
            _ccInput.value = draft.ccJson
            _subject.value = draft.subject
            _body.value = draft.bodyText
            _attachments.value = restored
            _baseline.value = snapshot()
            _statusMessage.value = "已载入草稿"
        }
    }

    fun deleteDraft(id: Long) {
        tasks.start {
            val draft = database.withTransaction {
                val stored = database.draftDao().getById(id)
                database.draftDao().deleteById(id)
                stored
            }
            if (draft != null) {
                withContext(Dispatchers.IO) {
                    parseDraftAttachmentRefs(draft.attachmentsJson).forEach { (_, _, key) ->
                        blobStore.delete(key)
                    }
                }
            }
            if (draftId == id) {
                draftId = null
                draftRevision = null
                _baseline.value = ComposerSnapshot()
                _statusMessage.value = "草稿已删除，编辑中的内容尚未保存"
                _attachments.value = _attachments.value.map { it.copy(blobKey = null) }
            }
        }
    }

    private suspend fun persistDraftSnapshot(accId: Long, edit: ComposerSnapshot): Pair<Long, List<ComposerAttachmentItem>> {
        val currentId = draftId
        val expectedRevision = draftRevision
        val writes = edit.attachments.filter { it.blobKey.isNullOrBlank() }.map { BlobWrite(it.bytes, "draft_att") }
        val obsolete = mutableListOf<String>()
        val (savedId, updatedAttachments) = blobStore.saveBatch(writes) { keys ->
            val staged = keys.iterator()
            val attachments = edit.attachments.map { att ->
                if (att.blobKey.isNullOrBlank()) att.copy(blobKey = staged.next()) else att
            }
            val refs = buildJsonArray {
                for (att in attachments) add(buildJsonObject {
                    put("filename", att.filename)
                    put("mimeType", att.mimeType)
                    put("blobKey", requireNotNull(att.blobKey))
                })
            }.toString()
            val next = DraftEntity(
                id = currentId ?: 0L,
                accountId = accId,
                replyToMessageId = thread.sourceId,
                mode = thread.mode.name,
                toJson = edit.to,
                ccJson = edit.cc,
                subject = edit.subject,
                bodyText = edit.body,
                attachmentsJson = refs,
                revision = (expectedRevision ?: 0) + 1
            )
            val id = database.withTransaction {
                check(database.accountDao().getById(accId) != null) { "发件邮箱已删除" }
                if (currentId != null) {
                    val previous = database.draftDao().getById(currentId)
                    check(previous != null && previous.revision == expectedRevision) { "草稿已更新或删除，请重新打开" }
                    val kept = attachments.mapNotNull { it.blobKey }.toSet()
                    obsolete += DraftAttachmentRefs.extractBlobKeys(previous.attachmentsJson).filter { it !in kept }
                }
                database.draftDao().upsert(next)
            }
            id to attachments
        }
        if (obsolete.isNotEmpty()) withContext(Dispatchers.IO) { obsolete.forEach(blobStore::delete) }
        draftRevision = (expectedRevision ?: 0) + 1
        draftId = savedId
        return savedId to updatedAttachments
    }

    fun saveDraft(onSaved: (() -> Unit)? = null, silent: Boolean = false) {
        if (undoSendGuard.isActiveOrPreparing() || _undoSendState.value != null) return
        val edit = snapshot()
        if (!edit.hasContent) {
            if (!silent) _statusMessage.value = "草稿为空，请填写内容或添加附件"
            return
        }
        val accId = edit.sender ?: run {
            if (!silent) _statusMessage.value = "保存草稿前请选择发件账号"
            return
        }
        if (silent && sentOrDiscarded) return
        tasks.start {
            if (silent && sentOrDiscarded) return@start
            val (_, updatedAttachments) = persistDraftSnapshot(accId, edit)
            _attachments.value = updatedAttachments
            _baseline.value = edit.copy(attachments = updatedAttachments)
            if (snapshot() != _baseline.value) {
                if (!silent) _statusMessage.value = "草稿保存后有新修改，请再次保存"
                return@start
            }
            if (!silent) _statusMessage.value = "草稿已保存"
            onSaved?.invoke()
        }
    }

    fun send(onQueued: () -> Unit, review: ((List<String>) -> Unit)? = null) {
        if (busy.value || undoSendGuard.isActiveOrPreparing() || _undoSendState.value != null) return
        val accId = _selectedAccountId.value
        val account = activeAccounts.value.firstOrNull { it.id == accId }
        if (account == null) {
            _statusMessage.value = "请选择发件账号"
            return
        }
        val recipients = RecipientCheck.parse(_toInput.value, _ccInput.value)
        if (recipients.error != null) {
            _statusMessage.value = recipients.error
            return
        }
        val editSnapshot = snapshot()
        if (review != null) {
            val warnings = editSnapshot.sendWarnings(composeMode)
            if (warnings.isNotEmpty()) {
                review(warnings)
                return
            }
        }
        val toList = recipients.to.map { MailAddress("", it) }
        val ccList = recipients.cc.map { MailAddress("", it) }
        val outgoing = OutgoingMessage(
            from = MailAddress(account.displayName, account.email),
            to = toList,
            cc = ccList,
            subject = editSnapshot.subject.ifBlank { "(无主题)" },
            plainBody = editSnapshot.body,
            inReplyTo = thread.inReplyTo,
            references = thread.references,
            attachments = editSnapshot.attachments.map { OutgoingAttachment(it.filename, it.mimeType, it.bytes) }
        )

        // Always synchronously establish the cancelable preparation generation BEFORE launching
        // any coroutine (even if a stale cache thought the window was 0s), closing the race where
        // settings switched from 0s to enabled while snapshot() is suspended.
        // If snapshot() genuinely returns <= 0 and the user did not cancel/exit during the read,
        // UndoSendGuard.runPreparation releases immediately into the legacy direct-send path.
        val prepareToken = undoSendGuard.beginPrepare() ?: return
        tasks.start {
            handleUndoPreparation(prepareToken, account.id, editSnapshot, outgoing, recipients.to + recipients.cc, onQueued) {
                appPreferences.snapshot().undoSendWindowSeconds
            }
        }
    }

    private suspend fun handleUndoPreparation(
        prepareToken: Long,
        accountId: Long,
        editSnapshot: ComposerSnapshot,
        outgoing: OutgoingMessage,
        allRecipients: List<String>,
        onQueued: () -> Unit,
        readWindowSeconds: suspend () -> Int
    ) {
        when (
            val outcome = undoSendGuard.runPreparation(
                token = prepareToken,
                readWindowSeconds = readWindowSeconds,
                persistDraft = { persistDraftSnapshot(accountId, editSnapshot) }
            )
        ) {
            is PrepareOutcome.SendImmediately -> {
                sentOrDiscarded = true
                try {
                    outboxCoordinator.enqueueSend(accountId, outgoing, draftId = draftId, draftRevision = draftRevision)
                    onQueued()
                } catch (e: Exception) {
                    sentOrDiscarded = false
                    _statusMessage.value = "加入发件队列失败：${e.message}"
                }
            }
            PrepareOutcome.CancelledBeforePersist -> {
                sentOrDiscarded = false
            }
            is PrepareOutcome.PersistFailed -> {
                sentOrDiscarded = false
                _statusMessage.value = "保存草稿失败，未开始发送：${outcome.error.message}"
            }
            is PrepareOutcome.CancelledAfterPersist -> {
                // Exit/undo happened while draft was persisting (even if user returned immediately).
                // Keep saved draft recoverable; NEVER start countdown or enqueue.
                val (savedDraftId, updatedAttachments) = outcome.saved
                draftId = savedDraftId
                if (snapshot() == editSnapshot) {
                    _attachments.value = updatedAttachments
                    _baseline.value = editSnapshot.copy(attachments = updatedAttachments)
                }
                sentOrDiscarded = false
            }
            is PrepareOutcome.EnterCountdown -> {
                val (savedDraftId, updatedAttachments) = outcome.saved
                draftId = savedDraftId
                _attachments.value = updatedAttachments
                _baseline.value = editSnapshot.copy(attachments = updatedAttachments)

                pendingAccountId = accountId
                pendingDraftId = savedDraftId
                pendingOutgoing = outgoing
                pendingOnQueued = onQueued
                val allRecipientsSummary = allRecipients.joinToString(", ").take(80)
                _undoSendState.value = UndoSendState(
                    draftId = savedDraftId,
                    accountId = accountId,
                    totalSeconds = outcome.windowSeconds,
                    remainingSeconds = outcome.windowSeconds,
                    toSummary = allRecipientsSummary,
                    subject = outgoing.subject,
                    hasAttachments = updatedAttachments.isNotEmpty()
                )
                startUndoCountdown(outcome.windowSeconds)
            }
        }
    }

    private fun startUndoCountdown(windowSeconds: Int) {
        undoJob?.cancel()
        val deadlineMs = monotonicNowMs() + windowSeconds * 1_000L
        undoJob = viewModelScope.launch {
            while (true) {
                val remainingMs = deadlineMs - monotonicNowMs()
                if (remainingMs <= 0L) {
                    commitPendingUndoSend(fromTimer = true)
                    return@launch
                }
                val sec = ((remainingMs + 999L) / 1_000L).toInt().coerceAtLeast(1)
                _undoSendState.value?.let { cur ->
                    if (!cur.committing && cur.remainingSeconds != sec) {
                        _undoSendState.value = cur.copy(remainingSeconds = sec)
                    }
                }
                delay(minOf(200L, remainingMs))
            }
        }
    }

    fun undoPendingSend(reason: String = "已撤销发送，内容和附件已保留"): Boolean {
        val current = _undoSendState.value
        if (!undoSendGuard.cancelPending()) return false
        undoJob?.cancel()
        undoJob = null
        clearPendingUndoData()
        sentOrDiscarded = false
        _undoSendState.value = null
        _statusMessage.value = reason
        if (current != null && current.draftId > 0L) draftId = current.draftId
        return true
    }

    fun sendPendingNow() {
        commitPendingUndoSend(fromTimer = false)
    }

    private fun commitPendingUndoSend(fromTimer: Boolean) {
        val current = _undoSendState.value ?: return
        if (!undoSendGuard.claimCommit()) return
        if (!fromTimer) {
            undoJob?.cancel()
        }
        undoJob = null
        val accId = pendingAccountId ?: run {
            undoSendGuard.finishCommit()
            return
        }
        val outgoing = pendingOutgoing ?: run {
            undoSendGuard.finishCommit()
            return
        }
        val targetDraftId = pendingDraftId
        val callback = pendingOnQueued
        clearPendingUndoData()
        _undoSendState.value = current.copy(remainingSeconds = 0, committing = true)
        sentOrDiscarded = true
        viewModelScope.launch {
            try {
                outboxCoordinator.enqueueSend(accId, outgoing, draftId = targetDraftId, draftRevision = draftRevision)
                _undoSendState.value = null
                undoSendGuard.finishCommit()
                callback?.invoke()
            } catch (e: Exception) {
                sentOrDiscarded = false
                _undoSendState.value = null
                undoSendGuard.finishCommit()
                _statusMessage.value = "加入发件队列失败：${e.message}"
            }
        }
    }

    fun cancelPendingForExit(reason: String = "已安全取消发送并保留草稿"): Boolean {
        return undoPendingSend(reason)
    }

    private fun clearPendingUndoData() {
        pendingAccountId = null
        pendingDraftId = null
        pendingOutgoing = null
        pendingOnQueued = null
    }

    override fun onCleared() {
        // If ViewModel is destroyed during prepare or countdown, NEVER send; saved draft remains in Room.
        undoSendGuard.cancelPending()
        undoJob?.cancel()
        undoJob = null
        clearPendingUndoData()
        super.onCleared()
    }

    fun consumeMessage() { _statusMessage.value = null }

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

    companion object {
        private const val AUTO_SAVE_DEBOUNCE_MS = 1_200L
    }
}
