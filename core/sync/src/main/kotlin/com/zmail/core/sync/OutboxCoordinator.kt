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
import com.zmail.core.storage.BlobStore
import com.zmail.core.storage.DraftAttachmentRefs
import com.zmail.core.storage.OutboxQueueEntity
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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
    private val scheduleLock = Any()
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

    private fun prepareScheduleNextWakeupLocked(earliestNextRetryAtMs: Long?, reconcileLater: Boolean = false): (() -> Unit)? {
        return synchronized(scheduleLock) {
            if (earliestNextRetryAtMs == null) {
                val hadJob = retryJob != null || scheduledWakeupAtMs != Long.MAX_VALUE
                retryJob?.cancel()
                retryJob = null
                scheduledWakeupAtMs = Long.MAX_VALUE
                return@synchronized if (hadJob) ({ onCancelWakeup?.invoke() }) else null
            }
            val now = clockMs()
            val delayMs = (earliestNextRetryAtMs - now).coerceAtLeast(0L)
            val prev = scheduledWakeupAtMs
            val active = retryJob?.isActive == true
            val shouldReschedule = !active ||
                earliestNextRetryAtMs < prev ||
                (reconcileLater && earliestNextRetryAtMs != prev)
            if (shouldReschedule) {
                retryJob?.cancel()
                scheduledWakeupAtMs = earliestNextRetryAtMs
                lateinit var launched: Job
                launched = outboxScope.launch {
                    if (delayMs > 0L) delay(delayMs)
                    val stillOwner = synchronized(scheduleLock) {
                        if (retryJob === launched) {
                            scheduledWakeupAtMs = Long.MAX_VALUE
                            true
                        } else {
                            false
                        }
                    }
                    if (stillOwner) {
                        runCatching { drainOutbox() }
                    }
                }
                retryJob = launched
                { onScheduleWakeup?.invoke(delayMs) }
            } else {
                null
            }
        }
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
        forwardRule: String? = null
    ): Long = withContext(Dispatchers.IO) {
        val account = database.accountDao().getById(accountId) ?: error("发送账号不存在")
        val allRecipients = (outgoing.to + outgoing.cc).map { it.address }.filter { it.isNotBlank() }.distinct()
        require(account.status != "DISABLED") { "邮箱已停用，请先启用" }
        require(account.scopeMode != "READ" || account.protocol != "OUTLOOK_GRAPH") {
            "此邮箱仅授权读取邮件，请在邮箱库更改授权范围后再发送"
        }
        val policy = AttachmentPolicy.forAccount(account)
        policy.validate(outgoing.attachments.sumOf { it.bytes.size.toLong() })
        val isGraph = policy == AttachmentPolicy.GRAPH
        val channel = policy.name

        val payloadBytes = if (isGraph) {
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
            json.encodeToString(payload).toByteArray(StandardCharsets.UTF_8)
        } else {
            MimeBuilder.build(outgoing)
        }
        val blobKey = blobStore.write(payloadBytes, if (isGraph) "outbox_graph" else "outbox_smtp")

        val now = clockMs()
        val draftBlobKeys = mutableListOf<String>()
        val id = database.withTransaction {
            val outboxId = database.outboxDao().insert(
                OutboxQueueEntity(
                    accountId = accountId,
                    idempotencyKey = UUID.randomUUID().toString(),
                    mimeBlobKey = blobKey,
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
            if (draftId != null) {
                val draft = database.draftDao().getById(draftId)
                if (draft != null) {
                    draftBlobKeys.addAll(DraftAttachmentRefs.extractBlobKeys(draft.attachmentsJson))
                }
                database.draftDao().deleteById(draftId)
            }
            outboxId
        }
        // Delete obsolete draft attachment blobs strictly after transaction commit.
        draftBlobKeys.forEach { blobStore.delete(it) }
        triggerDrainAsync()
        id
    }

    suspend fun recoverStaleSendingOnStartup(): Int = withContext(Dispatchers.IO) {
        val (recovered, wakeupAction) = drainMutex.withLock {
            val count = ensureStartupRecoveredLocked()
            val action = prepareScheduleNextWakeupLocked(database.outboxDao().getNextQueuedTime(), reconcileLater = true)
            count to action
        }
        wakeupAction?.invoke()
        recovered
    }

    suspend fun drainOutbox(): Int = withContext(Dispatchers.IO) {
        val (acceptedCount, wakeupAction) = drainMutex.withLock {
            // Guarantee stale SENDING recovery completes strictly BEFORE any new claim.
            ensureStartupRecoveredLocked()
            val due = database.outboxDao().getDueQueued(clockMs())
            var acceptedCount = 0

            for (item in due) {
                val claimNow = clockMs()
                // Atomic conditional claim guarantees no duplicate concurrent send.
                if (database.outboxDao().claimForSending(item.id, claimNow) == 0) {
                    continue
                }
                val account = database.accountDao().getById(item.accountId)
                if (account == null) {
                    database.outboxDao().updateFromSending(
                        item.id, OutboxState.FAILED.name, item.retryCount, "账号已删除", 0L, clockMs()
                    )
                    continue
                }
                val payloadBytes = blobStore.read(item.mimeBlobKey)
                if (payloadBytes == null) {
                    database.outboxDao().updateFromSending(
                        item.id, OutboxState.FAILED.name, item.retryCount, "发件缓存已丢失", 0L, clockMs()
                    )
                    continue
                }

                val outcome = try {
                    val creds = secretRepository.loadCredentials(account)
                    val proxy = proxyResolver.resolveFor(account.email, account.proxyUrlOverride, account.groupId)
                    val domainAccount = account.toDomainAccount()

                    if (item.channel == "GRAPH" && domainAccount.protocol == MailProtocol.OUTLOOK_GRAPH) {
                        val token = hybridBackend.ensureAccessToken(domainAccount, creds, proxy, imapScopeMode = false)
                        val decoded = json.decodeFromString<GraphOutboxPayload>(String(payloadBytes, StandardCharsets.UTF_8))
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
                        graphClient.sendMail(token, proxy, outgoing)
                    } else {
                        val recipients = runCatching {
                            json.decodeFromString<List<String>>(item.recipientsJson)
                        }.getOrDefault(emptyList())
                            .filter { it.isNotBlank() }
                            .ifEmpty { item.toSummary.split(',').map { it.trim() }.filter { it.isNotBlank() } }
                        val effectiveCreds = if (domainAccount.protocol == MailProtocol.OUTLOOK_GRAPH) {
                            creds.copy(accessToken = hybridBackend.ensureAccessToken(domainAccount, creds, proxy, imapScopeMode = true))
                        } else {
                            creds
                        }
                        smtpClient.send(domainAccount, effectiveCreds, proxy, recipients, payloadBytes)
                    }
                } catch (e: CancellationException) {
                    database.outboxDao().updateFromSending(
                        item.id,
                        OutboxState.UNKNOWN.name,
                        item.retryCount,
                        "发送过程中任务被取消，状态未知，请确认已发送后再决定是否重发",
                        0L,
                        clockMs()
                    )
                    throw e
                } catch (e: Exception) {
                    SendOutcome.Failed(e.message ?: "发送异常", retryable = false)
                }

                when (outcome) {
                    is SendOutcome.Accepted -> {
                        val updated = database.outboxDao().updateFromSending(
                            item.id, OutboxState.ACCEPTED.name, item.retryCount, null, 0L, clockMs()
                        )
                        if (updated > 0) {
                            blobStore.delete(item.mimeBlobKey)
                            acceptedCount++
                        }
                    }
                    is SendOutcome.Unknown -> {
                        // NEVER auto-retry UNKNOWN
                        database.outboxDao().updateFromSending(
                            item.id, OutboxState.UNKNOWN.name, item.retryCount, outcome.reason, 0L, clockMs()
                        )
                    }
                    is SendOutcome.Failed -> {
                        val nextRetry = item.retryCount + 1
                        val doneAt = clockMs()
                        if (outcome.retryable && nextRetry < MAX_SEND_RETRIES) {
                            val backoff = backoffDelayMs(item.retryCount)
                            database.outboxDao().updateFromSending(
                                item.id, OutboxState.QUEUED.name, nextRetry, outcome.reason, doneAt + backoff, doneAt
                            )
                        } else {
                            database.outboxDao().updateFromSending(
                                item.id, OutboxState.FAILED.name, nextRetry, outcome.reason, 0L, doneAt
                            )
                        }
                    }
                }
            }
            acceptedCount to prepareScheduleNextWakeupLocked(database.outboxDao().getNextQueuedTime(), reconcileLater = true)
        }
        wakeupAction?.invoke()
        acceptedCount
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
            (15_000L shl retryCount.coerceAtLeast(0)).coerceAtMost(5 * 60 * 1000L)
    }
}
