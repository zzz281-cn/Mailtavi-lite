package com.zmail.core.sync

import androidx.room.withTransaction
import com.zmail.core.graph.OutlookGraphClient
import com.zmail.core.model.MailAddress
import com.zmail.core.model.MailProtocol
import com.zmail.core.model.OutboxState
import com.zmail.core.model.OutgoingAttachment
import com.zmail.core.model.OutgoingMessage
import com.zmail.core.model.SendOutcome
import com.zmail.core.smtp.MimeBuilder
import com.zmail.core.smtp.SmtpClient
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.BlobStore
import com.zmail.core.storage.BlobWrite
import com.zmail.core.storage.DraftAttachmentRefs
import com.zmail.core.storage.OutboxQueueEntity
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class SerializedAttachment(
    val filename: String,
    val mimeType: String,
    val base64Bytes: String
)

@Serializable
private data class GraphOutboxPayload(
    val from: MailAddress,
    val to: List<MailAddress>,
    val cc: List<MailAddress>,
    val subject: String,
    val plainBody: String,
    val htmlBody: String? = null,
    val attachments: List<SerializedAttachment> = emptyList()
)

enum class OutboxActionResult {
    OK,
    MISSING_BLOB,
    INVALID_STATE,
    NOT_FOUND
}

/**
 * Reliable send queue with idempotency keys, persisted backoff (`next_retry_at`),
 * atomic state transitions, and strict `UNKNOWN` protection:
 * - For `SMTP`, `mimeBlobKey` holds the exact RFC 5322 MIME snapshot.
 * - For `GRAPH`, `mimeBlobKey` holds the lossless JSON payload (including attachments).
 * If a network drop occurs after SMTP `DATA` terminator or during Graph `POST /sendMail`,
 * the item enters `UNKNOWN` and is NEVER automatically resent until the user explicitly decides.
 */
@Singleton
class OutboxCoordinator @Inject constructor(
    private val database: ZmailDatabase,
    private val secretRepository: SecretRepository,
    private val blobStore: BlobStore,
    private val smtpClient: SmtpClient,
    private val graphClient: OutlookGraphClient,
    private val hybridBackend: HybridMailBackend,
    private val proxyResolver: ProxyResolverHelper
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val drainMutex = Mutex()
    private val outboxScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var startupRecoveryDone = false
    private var retryJob: Job? = null
    private var scheduledWakeupAtMs: Long = Long.MAX_VALUE
    internal var clockMs: () -> Long = { System.currentTimeMillis() }
    var onScheduleWakeup: ((delayMs: Long) -> Unit)? = null
    var onCancelWakeup: (() -> Unit)? = null

    fun triggerDrainAsync() {
        outboxScope.launch {
            runCatching { drainOutbox() }
        }
    }

    /** All deadline changes, including the WorkManager handoff, are ordered by drainMutex. */
    private suspend fun scheduleNextLocked() {
        val next = database.outboxDao().getNextQueuedTime()
        if (next == null) {
            if (retryJob == null) return
            retryJob?.cancel()
            retryJob = null
            scheduledWakeupAtMs = Long.MAX_VALUE
            onCancelWakeup?.invoke()
            return
        }
        if (next == scheduledWakeupAtMs && retryJob?.isActive == true) return
        retryJob?.cancel()
        scheduledWakeupAtMs = next
        val delayMs = (next - clockMs()).coerceAtLeast(0L)
        retryJob = outboxScope.launch {
            delay(delayMs)
            // A later deadline can replace this timer without cancelling a live delivery.
            triggerDrainAsync()
        }
        onScheduleWakeup?.invoke(delayMs)
    }

    /** Caller MUST hold [drainMutex]. Runs at most once per process lifetime before any claim. */
    private suspend fun ensureStartupRecoveredLocked(): Int {
        if (startupRecoveryDone) return 0
        val recovered = database.outboxDao().recoverStaleSendingToUnknown(clockMs())
        startupRecoveryDone = true
        return recovered
    }

    suspend fun enqueueSend(
        accountId: Long,
        outgoing: OutgoingMessage,
        draftId: Long? = null,
        forwardRule: String? = null,
        draftRevision: Int? = null
    ): Long = withContext(Dispatchers.IO) {
        val account = database.accountDao().getById(accountId) ?: error("发送账号不存在")
        val allRecipients = (outgoing.to + outgoing.cc).map { it.address }.filter { it.isNotBlank() }.distinct()
        require(allRecipients.isNotEmpty()) { "至少需要一个收件人" }
        checkSendable(account)
        val policy = AttachmentPolicy.forAccount(account)
        policy.validate(outgoing.attachments.sumOf { it.bytes.size.toLong() })
        val isGraph = policy == AttachmentPolicy.GRAPH
        val channel = policy.name

        val file = if (isGraph) {
            val payload = GraphOutboxPayload(
                from = outgoing.from,
                to = outgoing.to,
                cc = outgoing.cc,
                subject = outgoing.subject,
                plainBody = outgoing.plainBody,
                htmlBody = outgoing.htmlBody,
                attachments = outgoing.attachments.map {
                    SerializedAttachment(
                        filename = it.filename,
                        mimeType = it.mimeType,
                        base64Bytes = Base64.getEncoder().encodeToString(it.bytes)
                    )
                }
            )
            BlobWrite(json.encodeToString(payload).toByteArray(StandardCharsets.UTF_8), "outbox_graph")
        } else {
            BlobWrite("outbox_smtp") { MimeBuilder.writeTo(outgoing, it) }
        }
        val draftBlobKeys = mutableListOf<String>()
        val id = blobStore.saveBatch(listOf(file)) { keys ->
            database.withTransaction {
                val current = database.accountDao().getById(accountId) ?: error("发送账号不存在")
                checkSendable(current)
                check(current.protocol == account.protocol) { "邮箱类型已变更，请重新编辑" }
                if (draftId != null) {
                    val draft = database.draftDao().getById(draftId)
                    check(draft != null && (draftRevision == null || draft.revision == draftRevision)) {
                        "草稿已更新、删除或已加入发件队列，请重新检查"
                    }
                    draftBlobKeys += DraftAttachmentRefs.extractBlobKeys(draft.attachmentsJson)
                    database.draftDao().deleteById(draftId)
                }
                val now = clockMs()
                database.outboxDao().insert(
                    OutboxQueueEntity(
                        accountId = accountId,
                        idempotencyKey = UUID.randomUUID().toString(),
                        mimeBlobKey = keys.single(),
                        state = OutboxState.QUEUED.name,
                        nextRetryAt = 0L,
                        toSummary = allRecipients.joinToString(", ").take(120),
                        recipientsJson = json.encodeToString(allRecipients),
                        subject = outgoing.subject.take(120),
                        channel = channel,
                        draftId = draftId,
                        forwardRule = forwardRule,
                        createdAt = now,
                        updatedAt = now
                    )
                )
            }
        }
        // Delete obsolete draft attachment blobs strictly after transaction commit.
        draftBlobKeys.forEach { blobStore.delete(it) }
        triggerDrainAsync()
        id
    }

    suspend fun recoverStaleSendingOnStartup(): Int = withContext(Dispatchers.IO) {
        drainMutex.withLock {
            val recovered = ensureStartupRecoveredLocked()
            scheduleNextLocked()
            recovered
        }
    }

    suspend fun drainOutbox(): Int = withContext(Dispatchers.IO) {
        drainMutex.withLock {
            ensureStartupRecoveredLocked()
            val dao = database.outboxDao()
            val delivery = OutboxDelivery(dao, clockMs)
            var accepted = 0
            try {
                val cutoff = clockMs()
                while (true) {
                    val due = dao.getDueQueued(minOf(cutoff, clockMs()))
                    if (due.isEmpty()) break
                    for (item in due) {
                        if (delivery.deliver(item) { markDispatch -> send(item, markDispatch) }) {
                            blobStore.delete(item.mimeBlobKey)
                            accepted++
                        }
                    }
                }
                accepted
            } finally {
                withContext(NonCancellable) { scheduleNextLocked() }
            }
        }
    }

    private fun checkSendable(account: AccountEntity) {
        require(account.status != "DISABLED") { "邮箱已停用，请先启用" }
        require(account.status != "AUTH_EXPIRED" || account.protocol != MailProtocol.OUTLOOK_GRAPH.name) {
            "邮箱授权已过期，请重新登录"
        }
        require(account.scopeMode != "READ" || account.protocol != MailProtocol.OUTLOOK_GRAPH.name) {
            "此邮箱仅授权读取邮件，请在邮箱库更改授权范围后再发送"
        }
    }

    private suspend fun send(item: OutboxQueueEntity, markDispatch: () -> Unit): SendOutcome {
        val account = database.accountDao().getById(item.accountId) ?: error("账号已删除")
        checkSendable(account)
        val file = blobStore.fileFor(item.mimeBlobKey) ?: error("发件缓存已丢失")
        val creds = secretRepository.loadCredentials(account)
        val proxy = proxyResolver.resolveFor(account.email, account.proxyUrlOverride, account.groupId)
        val domain = account.toDomainAccount()

        return when (item.channel) {
            "GRAPH" -> {
                check(domain.protocol == MailProtocol.OUTLOOK_GRAPH) { "邮箱协议已变更，请重新编辑" }
                val decoded = json.decodeFromString<GraphOutboxPayload>(file.readText(StandardCharsets.UTF_8))
                val outgoing = OutgoingMessage(
                    from = decoded.from,
                    to = decoded.to,
                    cc = decoded.cc,
                    subject = decoded.subject,
                    plainBody = decoded.plainBody,
                    htmlBody = decoded.htmlBody,
                    attachments = decoded.attachments.map {
                        OutgoingAttachment(it.filename, it.mimeType, Base64.getDecoder().decode(it.base64Bytes))
                    }
                )
                val token = hybridBackend.ensureAccessToken(domain, creds, proxy, imapScopeMode = false)
                currentCoroutineContext().ensureActive()
                markDispatch()
                graphClient.sendMail(token, proxy, outgoing)
            }
            "SMTP" -> {
                val recipients = item.smtpRecipients()
                val effectiveCreds = if (domain.protocol == MailProtocol.OUTLOOK_GRAPH) {
                    creds.copy(accessToken = hybridBackend.ensureAccessToken(domain, creds, proxy, imapScopeMode = true))
                } else creds
                currentCoroutineContext().ensureActive()
                markDispatch()
                smtpClient.sendFile(domain, effectiveCreds, proxy, recipients, file)
            }
            else -> error("无法识别发件通道，请重新编辑")
        }
    }

    suspend fun retryManually(outboxId: Long, allowUnknown: Boolean = false): OutboxActionResult =
        withContext(Dispatchers.IO) {
            val item = database.outboxDao().getById(outboxId) ?: return@withContext OutboxActionResult.NOT_FOUND
            val allowedStates = if (allowUnknown) {
                listOf(OutboxState.UNKNOWN.name)
            } else {
                listOf(OutboxState.FAILED.name)
            }
            if (item.state !in allowedStates) {
                return@withContext OutboxActionResult.INVALID_STATE
            }
            val now = clockMs()
            if (blobStore.fileFor(item.mimeBlobKey)?.isFile != true) {
                database.outboxDao().markFailedIfAllowed(
                    outboxId, allowedStates, "发件缓存已丢失，请重新编辑发送", now
                )
                return@withContext OutboxActionResult.MISSING_BLOB
            }
            val updated = database.outboxDao().requeueManuallyFromAllowedState(outboxId, allowedStates, now)
            if (updated == 0) {
                return@withContext OutboxActionResult.INVALID_STATE
            }
            triggerDrainAsync()
            OutboxActionResult.OK
        }

    suspend fun markResolvedOrRemove(outboxId: Long): OutboxActionResult = withContext(Dispatchers.IO) {
        val item = database.outboxDao().getById(outboxId) ?: return@withContext OutboxActionResult.NOT_FOUND
        val deleted = database.outboxDao().deleteIfResolvable(outboxId)
        if (deleted == 0) {
            return@withContext OutboxActionResult.INVALID_STATE
        }
        blobStore.delete(item.mimeBlobKey)
        OutboxActionResult.OK
    }

    suspend fun clearAccepted(): Int = withContext(Dispatchers.IO) {
        database.outboxDao().clearAccepted()
    }

    companion object {
        const val MAX_SEND_RETRIES = 3

        fun backoffDelayMs(retryCount: Int): Long =
            (15_000L shl retryCount.coerceIn(0, 5)).coerceAtMost(5 * 60 * 1000L)
    }
}
