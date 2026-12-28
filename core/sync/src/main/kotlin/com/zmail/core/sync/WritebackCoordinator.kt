package com.zmail.core.sync

import androidx.room.withTransaction
import com.zmail.core.imap.UidValidityMismatchException
import com.zmail.core.model.FolderRole
import com.zmail.core.model.WritebackAction
import com.zmail.core.storage.BlobStore
import com.zmail.core.storage.PendingDelete
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.WritebackQueueEntity
import com.zmail.core.storage.WritebackStore
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Durable optimistic writeback queue.
 * - `SET_SEEN` / `SET_STARRED` execute promptly in the background.
 * - `DELETE` carries a 5-second delay so the user's Undo action cleanly cancels it locally
 *   without ever touching the remote mailbox.
 */
@Singleton
class WritebackCoordinator @Inject constructor(
    private val database: ZmailDatabase,
    private val secretRepository: SecretRepository,
    private val hybridBackend: HybridMailBackend,
    private val proxyResolver: ProxyResolverHelper,
    private val blobStore: BlobStore
) {
    private val drainMutex = Mutex()
    private val edits = WritebackStore(database)
    internal val mailboxLocks = MailboxLocks()

    // Only the timer is replaceable. An edit must never cancel a network operation
    // already in progress for another message. Room replays the next deadline on restart.
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    suspend fun watchQueue(scheduleWakeup: (Long) -> Unit) {
        database.writebackDao().observeNextDue()
            .distinctUntilChanged()
            .transformLatest { due ->
                if (due == null) return@transformLatest
                val delayMs = due - System.currentTimeMillis()
                if (delayMs > 0) {
                    scheduleWakeup(delayMs)
                    delay(delayMs)
                }
                emit(Unit)
            }
            .conflate()
            .onEach { drainDueWritebacks() }
            .retryWhen { cause, _ ->
                if (cause !is Exception || cause is CancellationException) return@retryWhen false
                delay(30_000L)
                true
            }.collect()
    }

    suspend fun enqueueSetSeen(accountId: Long, messageId: Long, seen: Boolean) =
        enqueueBatchSetSeen(listOf(accountId to messageId), seen)

    suspend fun enqueueSetStarred(accountId: Long, messageId: Long, starred: Boolean) =
        enqueueBatchSetStarred(listOf(accountId to messageId), starred)

    suspend fun enqueueBatchSetSeen(items: List<Pair<Long, Long>>, seen: Boolean) =
        edits.enqueueFlags(items, WritebackAction.SET_SEEN, seen)

    suspend fun enqueueBatchSetStarred(items: List<Pair<Long, Long>>, starred: Boolean) =
        edits.enqueueFlags(items, WritebackAction.SET_STARRED, starred)

    suspend fun enqueueBatchDelete(items: List<Pair<Long, Long>>) =
        edits.enqueueDeletes(items, UNDO_WINDOW_MS)

    suspend fun cancelUndoableDeletes(attempt: PendingDelete) = edits.undoDeletes(attempt)

    suspend fun drainDueWritebacks(): Int = withContext(Dispatchers.IO) {
        drainMutex.withLock {
            val cutoff = System.currentTimeMillis()
            val processed = AtomicInteger()
            while (true) {
                val due = database.writebackDao().getDue(cutoff)
                if (due.isEmpty()) break
                val byAccount = due.groupBy { it.accountId }
                runRefreshQueue(byAccount.entries.toList(), 4) { (accountId, items) ->
                    for (item in items) {
                        mailboxLocks.withLock(accountId) {
                            if (process(item)) processed.incrementAndGet()
                        }
                    }
                }
            }
            processed.get()
        }
    }

    private suspend fun process(item: WritebackQueueEntity): Boolean {
        val queue = database.writebackDao()
        // A more recent edit may have replaced this row after the due-page query.
        if (!queue.isPending(item.id)) return false
        val account = database.accountDao().getById(item.accountId)
        val msg = database.messageDao().getById(item.messageId)
        val folder = msg?.let { database.folderDao().getById(it.folderId) }
        if (account == null || msg == null || folder == null ||
            msg.accountId != account.id || folder.accountId != account.id
        ) {
            queue.deleteById(item.id)
            return false
        }
        if (account.status == "DISABLED" || (account.protocol == "OUTLOOK_GRAPH" && account.scopeMode == "READ")) {
            queue.markFailed(item.id, if (account.status == "DISABLED") "邮箱已停用" else "邮箱仅授权读取")
            return false
        }

        try {
            val creds = secretRepository.loadCredentials(account)
            val proxy = proxyResolver.resolveFor(account.email, account.proxyUrlOverride, account.groupId)
            val domainAccount = account.toDomainAccount()
            val action = runCatching { WritebackAction.valueOf(item.action) }.getOrNull()
            when (action) {
                WritebackAction.SET_SEEN -> hybridBackend.setMessageFlags(
                    domainAccount, creds, proxy, folder.remoteName, msg.uid, msg.uidValidity,
                    seen = item.payloadJson == "true", remoteId = msg.remoteId
                )
                WritebackAction.SET_STARRED -> hybridBackend.setMessageFlags(
                    domainAccount, creds, proxy, folder.remoteName, msg.uid, msg.uidValidity,
                    starred = item.payloadJson == "true", remoteId = msg.remoteId
                )
                WritebackAction.DELETE -> {
                    val trashRemote = if (folder.role == FolderRole.TRASH.name) null
                    else database.folderDao().getByRole(account.id, FolderRole.TRASH.name)?.remoteName ?: "Trash"
                    hybridBackend.deleteMessage(
                        domainAccount, creds, proxy, folder.remoteName, msg.uid, msg.uidValidity,
                        trashFolderRemoteName = trashRemote, remoteId = msg.remoteId
                    )
                }
                WritebackAction.MOVE -> hybridBackend.moveMessage(
                    domainAccount, creds, proxy, folder.remoteName, msg.uid, msg.uidValidity,
                    targetFolderRemoteName = item.payloadJson, remoteId = msg.remoteId
                )
                null -> Unit
            }
            if (action == WritebackAction.DELETE) {
                val blobs = database.withTransaction {
                    val keys = database.attachmentDao().getForMessage(msg.id).mapNotNull { it.blobKey }
                    database.messageDao().deleteById(msg.id)
                    queue.deleteById(item.id)
                    keys + listOfNotNull(msg.bodyHtmlBlob, msg.bodyPlainBlob)
                }
                blobs.forEach { blobStore.delete(it) }
            } else {
                queue.deleteById(item.id)
            }
            return true
        } catch (_: UidValidityMismatchException) {
            // Never replay an old UID against a new folder generation.
            queue.deleteById(item.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (item.retryCount >= MAX_RETRIES) {
                queue.markFailed(item.id, (e.message ?: e.javaClass.simpleName).take(200))
            } else {
                val backoffMs = (30_000L shl item.retryCount).coerceAtMost(30 * 60 * 1000L)
                queue.incrementRetry(item.id, System.currentTimeMillis() + backoffMs)
            }
        }
        return false
    }

    suspend fun retryFailedWritebacks(): Int = database.writebackDao().retryAllFailed()

    suspend fun clearFailedWritebacks(): Int = edits.clearFailed()

    companion object {
        const val UNDO_WINDOW_MS = 5_000L
        private const val MAX_RETRIES = 5
    }
}
