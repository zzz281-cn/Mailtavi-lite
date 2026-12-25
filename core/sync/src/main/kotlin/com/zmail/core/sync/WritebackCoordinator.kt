package com.zmail.core.sync

import com.zmail.core.imap.UidValidityMismatchException
import com.zmail.core.model.FolderRole
import com.zmail.core.model.WritebackAction
import com.zmail.core.storage.BlobStore
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.WritebackQueueEntity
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
    private val writebackScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var delayedDrainJob: Job? = null

    private suspend fun refreshLocalUnread(accountId: Long) {
        val unread = database.messageDao().countLocalInboxUnread(accountId)
        database.accountDao().updateUnreadCount(accountId, unread)
    }

    private fun triggerImmediateDrain() {
        writebackScope.launch {
            runCatching { drainDueWritebacks() }
        }
    }

    private fun scheduleDelayedDeleteDrain() {
        delayedDrainJob?.cancel()
        delayedDrainJob = writebackScope.launch {
            delay(UNDO_WINDOW_MS + 300L)
            runCatching { drainDueWritebacks() }
        }
    }

    suspend fun enqueueSetSeen(accountId: Long, messageId: Long, seen: Boolean) = withContext(Dispatchers.IO) {
        database.messageDao().setSeen(messageId, seen)
        refreshLocalUnread(accountId)
        database.writebackDao().cancelForMessage(messageId, WritebackAction.SET_SEEN.name)
        database.writebackDao().insert(
            WritebackQueueEntity(
                accountId = accountId,
                messageId = messageId,
                action = WritebackAction.SET_SEEN.name,
                payloadJson = if (seen) "true" else "false",
                executeAfterUtc = System.currentTimeMillis()
            )
        )
        triggerImmediateDrain()
    }

    suspend fun enqueueSetStarred(accountId: Long, messageId: Long, starred: Boolean) = withContext(Dispatchers.IO) {
        database.messageDao().setStarred(messageId, starred)
        database.writebackDao().cancelForMessage(messageId, WritebackAction.SET_STARRED.name)
        database.writebackDao().insert(
            WritebackQueueEntity(
                accountId = accountId,
                messageId = messageId,
                action = WritebackAction.SET_STARRED.name,
                payloadJson = if (starred) "true" else "false",
                executeAfterUtc = System.currentTimeMillis()
            )
        )
        triggerImmediateDrain()
    }

    suspend fun enqueueDelete(accountId: Long, messageId: Long) = withContext(Dispatchers.IO) {
        database.messageDao().softDeleteLocal(messageId)
        refreshLocalUnread(accountId)
        database.writebackDao().cancelForMessage(messageId, WritebackAction.DELETE.name)
        database.writebackDao().insert(
            WritebackQueueEntity(
                accountId = accountId,
                messageId = messageId,
                action = WritebackAction.DELETE.name,
                payloadJson = "{}",
                executeAfterUtc = System.currentTimeMillis() + UNDO_WINDOW_MS
            )
        )
        scheduleDelayedDeleteDrain()
    }

    suspend fun cancelUndoableDelete(messageId: Long) = withContext(Dispatchers.IO) {
        database.writebackDao().cancelForMessage(messageId, WritebackAction.DELETE.name)
        database.messageDao().undoDeleteLocal(messageId)
        database.messageDao().getById(messageId)?.let { refreshLocalUnread(it.accountId) }
    }

    suspend fun enqueueBatchSetSeen(items: List<Pair<Long, Long>>, seen: Boolean) = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext
        val now = System.currentTimeMillis()
        val payload = if (seen) "true" else "false"
        val touchedAccounts = mutableSetOf<Long>()
        for ((accountId, messageId) in items) {
            database.messageDao().setSeen(messageId, seen)
            touchedAccounts += accountId
            database.writebackDao().cancelForMessage(messageId, WritebackAction.SET_SEEN.name)
            database.writebackDao().insert(
                WritebackQueueEntity(
                    accountId = accountId,
                    messageId = messageId,
                    action = WritebackAction.SET_SEEN.name,
                    payloadJson = payload,
                    executeAfterUtc = now
                )
            )
        }
        touchedAccounts.forEach { refreshLocalUnread(it) }
        triggerImmediateDrain()
    }

    suspend fun enqueueBatchSetStarred(items: List<Pair<Long, Long>>, starred: Boolean) = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext
        val now = System.currentTimeMillis()
        val payload = if (starred) "true" else "false"
        for ((accountId, messageId) in items) {
            database.messageDao().setStarred(messageId, starred)
            database.writebackDao().cancelForMessage(messageId, WritebackAction.SET_STARRED.name)
            database.writebackDao().insert(
                WritebackQueueEntity(
                    accountId = accountId,
                    messageId = messageId,
                    action = WritebackAction.SET_STARRED.name,
                    payloadJson = payload,
                    executeAfterUtc = now
                )
            )
        }
        triggerImmediateDrain()
    }

    suspend fun enqueueBatchDelete(items: List<Pair<Long, Long>>) = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext
        val executeAfter = System.currentTimeMillis() + UNDO_WINDOW_MS
        val touchedAccounts = mutableSetOf<Long>()
        for ((accountId, messageId) in items) {
            database.messageDao().softDeleteLocal(messageId)
            touchedAccounts += accountId
            database.writebackDao().cancelForMessage(messageId, WritebackAction.DELETE.name)
            database.writebackDao().insert(
                WritebackQueueEntity(
                    accountId = accountId,
                    messageId = messageId,
                    action = WritebackAction.DELETE.name,
                    payloadJson = "{}",
                    executeAfterUtc = executeAfter
                )
            )
        }
        touchedAccounts.forEach { refreshLocalUnread(it) }
        scheduleDelayedDeleteDrain()
    }

    suspend fun cancelUndoableDeletes(messageIds: List<Long>) = withContext(Dispatchers.IO) {
        if (messageIds.isEmpty()) return@withContext
        val touchedAccounts = mutableSetOf<Long>()
        for (messageId in messageIds.distinct()) {
            database.writebackDao().cancelForMessage(messageId, WritebackAction.DELETE.name)
            database.messageDao().undoDeleteLocal(messageId)
            database.messageDao().getById(messageId)?.let { touchedAccounts += it.accountId }
        }
        touchedAccounts.forEach { refreshLocalUnread(it) }
    }

    suspend fun drainDueWritebacks(): Int = withContext(Dispatchers.IO) {
        drainMutex.withLock {
        val now = System.currentTimeMillis()
        val due = database.writebackDao().getDue(now)
        var processed = 0

        for (item in due) {
            val account = database.accountDao().getById(item.accountId)
            val msg = database.messageDao().getById(item.messageId)
            val folder = msg?.let { database.folderDao().getById(it.folderId) }
            if (account == null || msg == null || folder == null) {
                database.writebackDao().deleteById(item.id)
                continue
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
                database.writebackDao().deleteById(item.id)
                if (action == WritebackAction.DELETE) {
                    val attBlobs = database.attachmentDao().getForMessage(msg.id).mapNotNull { it.blobKey }
                    database.messageDao().deleteById(msg.id)
                    msg.bodyHtmlBlob?.let { blobStore.delete(it) }
                    msg.bodyPlainBlob?.let { blobStore.delete(it) }
                    attBlobs.forEach { blobStore.delete(it) }
                }
                processed++
            } catch (_: UidValidityMismatchException) {
                // Never retry stale UID mutations
                database.writebackDao().deleteById(item.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (item.retryCount >= MAX_RETRIES) {
                    database.writebackDao().markFailed(
                        item.id,
                        (e.message ?: e.javaClass.simpleName).take(200)
                    )
                } else {
                    val backoffMs = (30_000L shl item.retryCount).coerceAtMost(30 * 60 * 1000L)
                    database.writebackDao().incrementRetry(item.id, System.currentTimeMillis() + backoffMs)
                }
            }
        }
        processed
        }
    }

    suspend fun retryFailedWritebacks(): Int = withContext(Dispatchers.IO) {
        val count = database.writebackDao().retryAllFailed()
        if (count > 0) triggerImmediateDrain()
        count
    }

    suspend fun clearFailedWritebacks(): Int = withContext(Dispatchers.IO) {
        database.writebackDao().clearFailed()
    }

    companion object {
        const val UNDO_WINDOW_MS = 5_000L
        private const val MAX_RETRIES = 5
    }
}
