package com.zmail.core.sync

import androidx.room.withTransaction
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.BodyState
import com.zmail.core.model.FolderRole
import com.zmail.core.model.FolderSyncOutcome
import com.zmail.core.model.MessageHeader
import com.zmail.core.model.SyncWindow
import com.zmail.core.model.WritebackAction
import com.zmail.core.otp.OtpExtractor
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.BlobStore
import com.zmail.core.storage.CjkFtsTokenizer
import com.zmail.core.storage.FolderEntity
import com.zmail.core.storage.MessageEntity
import com.zmail.core.storage.MessageDao
import com.zmail.core.storage.ZmailDatabase
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal data class StoredHeaders(
    val insertedCount: Int,
    val newlyArrivedUnread: List<MessageEntity>
)

/** Commit a remote snapshot without undoing local edits made while it was in flight. */
internal class FolderHeaderStore(private val database: ZmailDatabase, private val blobs: BlobStore) {
    private val json = Json

    suspend fun apply(
        account: AccountEntity,
        targetFolder: FolderEntity,
        outcome: FolderSyncOutcome,
        now: Long
    ): StoredHeaders {
        require(targetFolder.accountId == account.id)
        val msgDao = database.messageDao()
        val queue = database.writebackDao()
        val obsoleteKeys = mutableListOf<String>()
        var insertedCount = 0
        val newlyArrivedUnread = mutableListOf<MessageEntity>()
        val isFirstSync = targetFolder.lastSyncAt == 0L
        database.withTransaction {
            val current = database.accountDao().getById(account.id)
            if (current == null || current.status == AccountStatus.DISABLED.name ||
                current.email != account.email || current.imapUseTls != account.imapUseTls ||
                current.protocol != account.protocol || current.imapHost != account.imapHost ||
                current.imapPort != account.imapPort || current.preferredChannel != account.preferredChannel ||
                current.scopeMode != account.scopeMode || current.clientId != account.clientId
            ) throw StaleAuthorizationException()
            database.folderDao().update(targetFolder.afterSync(outcome, now))

            val reset = outcome.coversWindow() && targetFolder.uidValidity > 0L && outcome.uidValidity > 0L &&
                (targetFolder.uidValidity != outcome.uidValidity ||
                    (targetFolder.lastFullSyncAt > 0L && outcome.window == SyncWindow.GRAPH_PAGE) ||
                    (targetFolder.lastFullSyncAt == 0L && targetFolder.lastSyncAt > 0L &&
                        targetFolder.uidNext == 0L && outcome.hasImapUids()))
            // Read the old high-water mark before deleting stale rows. A larger sync
            // window must never replay old messages through notifications or forwarding.
            val isArrival: (MessageHeader) -> Boolean = when {
                isFirstSync || reset || targetFolder.role != FolderRole.INBOX.name || outcome.headers.isEmpty() ->
                    { _ -> false }
                else -> msgDao.arrivalFilter(targetFolder, outcome)
            }
            val removed = when {
                !outcome.coversWindow() -> emptyList()
                reset -> msgDao.getIdsForFolder(account.id, targetFolder.id)
                outcome.coversEntireFolder -> outcome.vanishedIds(msgDao.getFolderRefs(account.id, targetFolder.id))
                outcome.headers.isEmpty() -> emptyList()
                outcome.window == SyncWindow.GRAPH_PAGE -> outcome.vanishedIds(
                    msgDao.getGraphWindow(account.id, targetFolder.id, outcome.headers.minOf { it.dateUtc })
                )
                else -> outcome.vanishedIds(
                    msgDao.getImapWindow(account.id, targetFolder.id, outcome.headers.minOf { it.uid })
                )
            }
            // The blob query binds the same list three times (SQLite limit on older phones: 999).
            for (ids in removed.chunked(300)) {
                obsoleteKeys += msgDao.getBlobKeysForMessages(ids)
                queue.deleteForMessages(ids)
                msgDao.deleteByIds(ids)
            }

            val pending = queue.getForFolder(account.id, targetFolder.id)
            val pendingSeen = pending.filter { it.action == WritebackAction.SET_SEEN.name }.mapTo(hashSetOf()) { it.messageId }
            val pendingStars = pending.filter { it.action == WritebackAction.SET_STARRED.name }.mapTo(hashSetOf()) { it.messageId }
            val existingByUid = mutableMapOf<Long, MessageEntity>()
            for (uids in outcome.headers.map { it.uid }.distinct().chunked(500)) {
                msgDao.getByUids(account.id, targetFolder.id, uids).associateByTo(existingByUid) { it.uid }
            }

            for (h in outcome.headers) {
                val existing = existingByUid[h.uid]
                if (existing != null) {
                    check(existing.remoteId == h.remoteId && existing.uidValidity == h.uidValidity) { "邮件标识不一致，本次同步已回滚" }
                    val seen = if (existing.id in pendingSeen) existing.isSeen else h.isSeen
                    val starred = if (existing.id in pendingStars) existing.isStarred else h.isStarred
                    val preview = existing.previewText.ifBlank { h.previewText }
                    if (existing.isSeen != seen || existing.isStarred != starred || preview != existing.previewText) {
                        var updated = existing.copy(isSeen = seen, isStarred = starred)
                        if (preview != existing.previewText) {
                            updated = updated.copy(previewText = preview)
                            // Never let a lower-quality preview overwrite an OTP computed from a cached full body.
                            if (existing.bodyHtmlBlob == null && existing.bodyPlainBlob == null) {
                                updated = updated.copy(
                                    extractedOtp = OtpExtractor.extract(existing.subject, preview),
                                    bodyState = BodyState.HEADER_ONLY.name
                                )
                                val tokens = CjkFtsTokenizer.tokenizeForIndex(
                                    existing.subject, existing.fromName, existing.fromAddr, preview
                                )
                                database.upsertMessageFts(existing.id, tokens)
                            }
                        }
                        msgDao.update(updated)
                    }
                    continue
                }

                val otp = OtpExtractor.extract(h.subject, h.previewText.ifBlank { null })
                val convId = ConversationThreadNormalizer.normalizeConversationId(
                    references = h.references,
                    inReplyTo = h.inReplyTo,
                    messageId = h.messageId,
                    subject = h.subject
                )
                val entity = MessageEntity(
                    accountId = account.id,
                    folderId = targetFolder.id,
                    uid = h.uid,
                    uidValidity = h.uidValidity,
                    messageId = h.messageId,
                    conversationId = convId,
                    fromAddr = h.fromAddr,
                    fromName = h.fromName,
                    toJson = json.encodeToString(h.to),
                    ccJson = json.encodeToString(h.cc),
                    subject = h.subject,
                    previewText = h.previewText,
                    bodyState = BodyState.HEADER_ONLY.name,
                    dateUtc = h.dateUtc,
                    sizeBytes = h.sizeBytes,
                    hasAttachments = h.hasAttachments,
                    isSeen = h.isSeen,
                    isStarred = h.isStarred,
                    extractedOtp = otp,
                    remoteId = h.remoteId
                )
                val msgRowId = msgDao.insertIgnore(entity)
                if (msgRowId > 0L) {
                    insertedCount++
                    if (!h.isSeen && isArrival(h)) {
                        newlyArrivedUnread += entity.copy(id = msgRowId)
                    }
                    val tokens = CjkFtsTokenizer.tokenizeForIndex(h.subject, h.fromName, h.fromAddr, h.previewText)
                    database.upsertMessageFts(msgRowId, tokens)
                }
            }

            val dao = database.accountDao()
            if (targetFolder.role == FolderRole.INBOX.name) {
                val localUnread = pendingSeen.isNotEmpty() || pending.any { it.action == WritebackAction.DELETE.name }
                dao.updateSyncResult(
                    account.id, if (localUnread) msgDao.countLocalInboxUnread(account.id) else outcome.unreadCount,
                    now, null, AccountStatus.ACTIVE.name
                )
            } else {
                dao.updateSyncStatusOnly(account.id, now, null, AccountStatus.ACTIVE.name)
            }
        }
        obsoleteKeys.forEach { blobs.delete(it) }
        return StoredHeaders(insertedCount, newlyArrivedUnread)
    }

    private suspend fun MessageDao.arrivalFilter(
        folder: FolderEntity,
        outcome: FolderSyncOutcome
    ): (MessageHeader) -> Boolean {
        if (outcome.window == SyncWindow.GRAPH_PAGE) {
            val latest = latestReceivedAt(folder.accountId, folder.id) ?: Long.MIN_VALUE
            // Distinct messages can share a Graph receivedDateTime down to the millisecond.
            return { it.dateUtc >= latest }
        }
        // IMAP UIDs track arrival order even if the sender's Date header is old.
        val previous = if (folder.uidNext > 0L) folder.uidNext - 1L
            else latestUid(folder.accountId, folder.id) ?: 0L
        return { it.uid > previous }
    }
}
