package com.zmail.core.sync

import androidx.room.withTransaction
import com.zmail.core.storage.BlobStore
import com.zmail.core.storage.DraftAttachmentRefs
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.storage.planEviction
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Commit reference and index changes before unlinking files. No network work holds this lock. */
internal class MessageCache(private val db: ZmailDatabase, private val blobs: BlobStore) {
    private val messages get() = db.messageDao()
    private val attachments get() = db.attachmentDao()

    suspend fun clearNonPrimary(): Long = blobs.withExclusiveAccess {
        val protected = db.withTransaction {
            val keep = protectedKeys()
            attachments.clearNonP0References()
            // Include previously evicted messages: older builds left body terms in their index.
            var lastId = 0L
            while (true) {
                val rows = messages.nonPrimarySearchHeadersAfter(lastId)
                if (rows.isEmpty()) break
                db.reindexHeaders(rows)
                messages.clearCachedBodies(rows.map { it.id })
                lastId = rows.last().id
            }
            keep
        }
        withContext(NonCancellable) { blobs.deleteUnprotected(protected) }
    }

    suspend fun enforce(maxBytes: Long, activeMessageId: Long? = null): Long = blobs.withExclusiveAccess {
        val files = blobs.inventoryIfOverQuota(maxBytes) ?: return@withExclusiveAccess 0L
        val plan = db.withTransaction {
            val selected = planEviction(files, messages.cachedBodies(), protectedKeys(activeMessageId), maxBytes)
            for (keys in selected.keys.chunked(400)) {
                val affected = attachments.getMessageIdsForBlobKeys(keys).distinct()
                if (affected.isEmpty()) continue
                attachments.clearBlobKeys(keys)
                for (ids in affected.chunked(400)) messages.markAttachmentsIncomplete(ids)
            }
            for (ids in selected.bodyIds.chunked(250)) {
                messages.clearCachedBodies(ids)
                db.reindexHeaders(messages.searchHeaders(ids))
            }
            selected
        }
        withContext(NonCancellable) { blobs.deleteKeys(plan.keys) }
    }

    private suspend fun protectedKeys(activeMessageId: Long? = null): Set<String> = buildSet {
        addAll(messages.getP0HtmlBlobKeys())
        addAll(messages.getP0PlainBlobKeys())
        addAll(attachments.getP0AttachmentBlobKeys())
        if (activeMessageId != null) addAll(messages.getBlobKeysForMessages(listOf(activeMessageId)))
        addAll(db.outboxDao().getActiveBlobKeys())
        db.draftDao().getAllAttachmentJsons().forEach { addAll(DraftAttachmentRefs.extractBlobKeys(it)) }
    }
}
