package com.zmail.core.sync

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

/**
 * Reliable send queue with idempotency keys and strict `UNKNOWN` protection:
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
    private var retryJob: Job? = null

    fun triggerDrainAsync() {
        outboxScope.launch {
            runCatching { drainOutbox() }
        }
    }

    private fun scheduleRetryDrain(delayMs: Long) {
        retryJob?.cancel()
        retryJob = outboxScope.launch {
            delay(delayMs)
            runCatching { drainOutbox() }
        }
    }

    suspend fun enqueueSend(
        accountId: Long,
        outgoing: OutgoingMessage,
        draftId: Long? = null
    ): Long = withContext(Dispatchers.IO) {
        val account = database.accountDao().getById(accountId) ?: error("发送账号不存在")
        val allRecipients = (outgoing.to + outgoing.cc).map { it.address }.filter { it.isNotBlank() }.distinct()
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

        val id = database.outboxDao().insert(
            OutboxQueueEntity(
                accountId = accountId,
                idempotencyKey = UUID.randomUUID().toString(),
                mimeBlobKey = blobKey,
                state = OutboxState.QUEUED.name,
                toSummary = allRecipients.joinToString(", ").take(120),
                recipientsJson = json.encodeToString(allRecipients),
                subject = outgoing.subject.take(120),
                channel = channel,
                draftId = draftId
            )
        )
        if (draftId != null) {
            val draft = database.draftDao().getById(draftId)
            database.draftDao().deleteById(draftId)
            if (draft != null) {
                DraftAttachmentRefs.extractBlobKeys(draft.attachmentsJson).forEach { blobStore.delete(it) }
            }
        }
        triggerDrainAsync()
        id
    }

    suspend fun recoverStaleSendingOnStartup(): Int = withContext(Dispatchers.IO) {
        database.outboxDao().recoverStaleSendingToUnknown()
    }

    suspend fun drainOutbox(): Int = withContext(Dispatchers.IO) {
        val (acceptedCount, retryDelayMs) = drainMutex.withLock {
        val due = database.outboxDao().getDueQueued()
        var acceptedCount = 0
        var nextRetryDelayMs: Long? = null

        for (item in due) {
            val account = database.accountDao().getById(item.accountId)
            if (account == null) {
                database.outboxDao().updateState(item.id, OutboxState.FAILED.name, item.retryCount, "账号已删除")
                continue
            }
            val payloadBytes = blobStore.read(item.mimeBlobKey)
            if (payloadBytes == null) {
                database.outboxDao().updateState(item.id, OutboxState.FAILED.name, item.retryCount, "发件缓存已丢失")
                continue
            }

            database.outboxDao().updateState(item.id, OutboxState.SENDING.name, item.retryCount, null)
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
                database.outboxDao().updateState(item.id, OutboxState.UNKNOWN.name, item.retryCount, "发送过程中任务被取消，状态未知，请确认已发送后再决定是否重发")
                throw e
            } catch (e: Exception) {
                SendOutcome.Failed(e.message ?: "发送异常", retryable = false)
            }

            when (outcome) {
                is SendOutcome.Accepted -> {
                    database.outboxDao().updateState(item.id, OutboxState.ACCEPTED.name, item.retryCount, null)
                    blobStore.delete(item.mimeBlobKey)
                    acceptedCount++
                }
                is SendOutcome.Unknown -> {
                    // NEVER auto-retry UNKNOWN
                    database.outboxDao().updateState(item.id, OutboxState.UNKNOWN.name, item.retryCount, outcome.reason)
                }
                is SendOutcome.Failed -> {
                    val nextRetry = item.retryCount + 1
                    val nextState = if (outcome.retryable && nextRetry < MAX_SEND_RETRIES) {
                        val backoff = (15_000L shl item.retryCount).coerceAtMost(5 * 60 * 1000L)
                        nextRetryDelayMs = minOf(nextRetryDelayMs ?: backoff, backoff)
                        OutboxState.QUEUED
                    } else {
                        OutboxState.FAILED
                    }
                    database.outboxDao().updateState(item.id, nextState.name, nextRetry, outcome.reason)
                }
            }
        }
        acceptedCount to nextRetryDelayMs
        }
        retryDelayMs?.let { scheduleRetryDrain(it) }
        acceptedCount
    }

    suspend fun retryManually(outboxId: Long) = withContext(Dispatchers.IO) {
        database.outboxDao().updateState(outboxId, OutboxState.QUEUED.name, 0, null)
        triggerDrainAsync()
    }

    suspend fun markResolvedOrRemove(outboxId: Long) = withContext(Dispatchers.IO) {
        val item = database.outboxDao().getById(outboxId)
        item?.let { blobStore.delete(it.mimeBlobKey) }
        database.outboxDao().deleteById(outboxId)
    }

    suspend fun clearAccepted(): Int = withContext(Dispatchers.IO) {
        database.outboxDao().clearAccepted()
    }

    companion object {
        private const val MAX_SEND_RETRIES = 3
    }
}
