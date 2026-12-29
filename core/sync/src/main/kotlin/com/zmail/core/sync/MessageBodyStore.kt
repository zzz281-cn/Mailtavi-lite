package com.zmail.core.sync

import androidx.room.withTransaction
import com.zmail.core.model.BodyState
import com.zmail.core.model.FetchedMessageBody
import com.zmail.core.model.mailPreview
import com.zmail.core.otp.OtpExtractor
import com.zmail.core.storage.AttachmentEntity
import com.zmail.core.storage.BlobStore
import com.zmail.core.storage.BlobWrite
import com.zmail.core.storage.CjkFtsTokenizer
import com.zmail.core.storage.MessageEntity
import com.zmail.core.storage.ZmailDatabase

internal data class StoredBody(val message: MessageEntity, val html: String?, val plain: String)

internal class MessageBodyStore(private val db: ZmailDatabase, private val blobs: BlobStore) {
    suspend fun save(original: MessageEntity, fetched: FetchedMessageBody, plain: String): StoredBody {
        val html = fetched.htmlBody
        val files = buildList {
            add(BlobWrite(plain, "txt"))
            if (html != null) add(BlobWrite(html, "html"))
            for (part in fetched.attachments) add(BlobWrite(part.bytes, if (part.isInline) "cid" else "att"))
        }
        val otp = if (!html.isNullOrBlank()) {
            OtpExtractor.extractFromHtml(original.subject, html, fetched.plainText.ifBlank { plain })
        } else {
            OtpExtractor.extract(original.subject, plain)
        }
        val preview = mailPreview(plain)
        val tokens = CjkFtsTokenizer.tokenizeForIndex(
            original.subject, original.fromName, original.fromAddr, plain,
            original.previewText.takeIf { original.remoteId != null },
            fetched.attachments.joinToString(" ") { it.filename }
        )
        val obsolete = mutableListOf<String>()
        val saved = blobs.saveBatch(files) { keys ->
            val staged = keys.iterator()
            val plainKey = staged.next()
            val htmlKey = if (html != null) staged.next() else null
            val attachments = fetched.attachments.map { part ->
                AttachmentEntity(
                    messageId = original.id, partId = part.partId, filename = part.filename,
                    mimeType = part.mimeType, sizeBytes = part.sizeBytes, contentId = part.contentId,
                    isInline = part.isInline, blobKey = staged.next()
                )
            }
            db.withTransaction {
                // Reader downloads overlap taps on Seen / Star / Delete and incoming sync.
                val live = db.messageDao().getById(original.id)
                check(live != null && !live.isLocalDeleted && live.accountId == original.accountId &&
                    live.folderId == original.folderId && live.uid == original.uid && live.uidValidity == original.uidValidity
                ) { "邮件已移动或删除，请刷新列表" }
                // An incomplete retry can return a different subset. Keep parts already downloaded
                // for this exact message until a complete response confirms the list.
                val retained = if (fetched.attachmentsComplete) emptyList() else {
                    val downloaded = attachments.mapTo(hashSetOf()) { it.partId }
                    db.attachmentDao().getForMessage(live.id).filter {
                        it.partId !in downloaded && it.blobKey?.let(blobs::fileFor) != null
                    }
                }
                val keep = retained.mapNotNullTo(hashSetOf()) { it.blobKey }
                obsolete += db.messageDao().getBlobKeysForMessages(listOf(live.id)).filterNot { it in keep }
                val updated = live.copy(
                    bodyState = if (fetched.attachmentsComplete) BodyState.READY.name else BodyState.PARTIAL.name,
                    bodyHtmlBlob = htmlKey,
                    bodyPlainBlob = plainKey,
                    previewText = if (live.remoteId == null) preview else live.previewText.ifBlank { preview },
                    extractedOtp = otp,
                    hasAttachments = attachments.any { !it.isInline } || live.hasAttachments
                )
                db.messageDao().update(updated)
                db.attachmentDao().deleteForMessage(live.id)
                if (retained.isNotEmpty()) db.attachmentDao().insertAll(retained)
                if (attachments.isNotEmpty()) db.attachmentDao().insertAll(attachments)
                val index = if (retained.isEmpty()) tokens else {
                    val names = CjkFtsTokenizer.tokenizeForIndex(retained.joinToString(" ") { it.filename })
                    "$tokens $names"
                }
                db.upsertMessageFts(live.id, index)
                updated
            }
        }
        obsolete.forEach(blobs::delete)
        return StoredBody(saved, html, plain)
    }
}
