package com.zmail.core.sync

import com.zmail.core.model.OutboxState
import com.zmail.core.model.SendOutcome
import com.zmail.core.storage.OutboxDao
import com.zmail.core.storage.OutboxQueueEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** A summary may be truncated. Never silently deliver to a subset after a decoding error. */
internal fun OutboxQueueEntity.smtpRecipients(): List<String> {
    val recipients = Json.decodeFromString<List<String>>(recipientsJson).ifEmpty {
        require(toSummary.length < 120) { "旧版收件人列表可能不完整，请重新编辑" }
        toSummary.split(',')
    }.map { it.trim() }.distinct()
    require(recipients.isNotEmpty() && recipients.all { it.isNotBlank() && '@' in it }) {
        "收件人列表不完整，请重新编辑"
    }
    return recipients
}

/** The claim and final state are durable even if a worker times out during a transport call. */
internal class OutboxDelivery(private val dao: OutboxDao, private val clock: () -> Long) {
    suspend fun deliver(
        item: OutboxQueueEntity,
        send: suspend (markDispatch: () -> Unit) -> SendOutcome
    ): Boolean {
        currentCoroutineContext().ensureActive()
        val claimed = withContext(NonCancellable) { dao.claimForSending(item.id, clock()) }
        if (claimed == 0) return false

        var dispatched = false
        val outcome = try {
            currentCoroutineContext().ensureActive()
            send { dispatched = true }
        } catch (cancel: CancellationException) {
            withContext(NonCancellable) {
                if (dispatched) {
                    dao.updateFromSending(item.id, OutboxState.UNKNOWN.name, item.retryCount,
                        "投递过程中任务被取消，请检查已发送邮件再决定是否重发", 0L, clock())
                } else {
                    dao.updateFromSending(item.id, OutboxState.QUEUED.name, item.retryCount,
                        null, 0L, clock())
                }
            }
            throw cancel
        } catch (e: Exception) {
            if (dispatched) SendOutcome.Unknown("投递结果不确定，请检查已发送邮件再决定是否重发")
            else SendOutcome.Failed(e.message?.take(200) ?: "准备邮件失败", retryable = false)
        }

        return withContext(NonCancellable) {
            val now = clock()
            when (outcome) {
                is SendOutcome.Accepted -> dao.updateFromSending(
                    item.id, OutboxState.ACCEPTED.name, item.retryCount, null, 0L, now
                ) > 0
                is SendOutcome.Unknown -> {
                    dao.updateFromSending(item.id, OutboxState.UNKNOWN.name, item.retryCount,
                        outcome.reason, 0L, now)
                    false
                }
                is SendOutcome.Failed -> {
                    val attempts = item.retryCount + 1
                    val retry = outcome.retryable && attempts < OutboxCoordinator.MAX_SEND_RETRIES
                    val backoff = maxOf(OutboxCoordinator.backoffDelayMs(item.retryCount), outcome.retryAfterMs)
                    dao.updateFromSending(
                        item.id, if (retry) OutboxState.QUEUED.name else OutboxState.FAILED.name,
                        attempts, outcome.reason,
                        if (retry) now + backoff else 0L, now
                    )
                    false
                }
            }
        }
    }
}
