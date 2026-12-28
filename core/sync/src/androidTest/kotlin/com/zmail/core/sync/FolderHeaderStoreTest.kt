package com.zmail.core.sync

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zmail.core.model.AttachmentPart
import com.zmail.core.model.FetchedMessageBody
import com.zmail.core.model.FolderSyncOutcome
import com.zmail.core.model.MessageHeader
import com.zmail.core.model.SyncWindow
import com.zmail.core.model.WritebackAction
import com.zmail.core.storage.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class FolderHeaderStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, ZmailDatabase::class.java).build()
    private val root = File(context.cacheDir, "test-sync-${System.nanoTime()}")
    private val blobs = BlobStore(root)
    private val headers = FolderHeaderStore(db, blobs)
    private var now = 0L
    private val edits = WritebackStore(db) { now }
    private val account = AccountEntity(id = 1, email = "one@example.invalid", displayName = "Test",
        providerPreset = "custom", imapHost = "imap.example.invalid")
    private val folder = FolderEntity(id = 1, accountId = 1, remoteName = "INBOX", displayName = "INBOX", role = "INBOX")

    @Before fun prepare() = runBlocking {
        db.openHelper.writableDatabase.execSQL("CREATE VIRTUAL TABLE messages_fts USING fts4(search_tokens)")
        db.groupDao().insert(GroupEntity(id = 1, name = "Test"))
        db.accountDao().insertIgnore(account)
        db.folderDao().insertIgnore(folder)
        Unit
    }

    @After fun close() {
        db.close()
        root.deleteRecursively()
    }

    private suspend fun apply(vararg uids: Long, validity: Long = 7): StoredHeaders {
        val result = FolderSyncOutcome(SyncWindow.IMAP_FULL, "INBOX", validity, (uids.maxOrNull() ?: 0) + 1, uids.size, uids.size,
            uids.map { MessageHeader(it, validity, null, null, null, "sender@example.invalid", "", emptyList(),
                emptyList(), "Test", it, 10, false, false, false) })
        return headers.apply(account, db.folderDao().getById(1)!!, result, 1000)
    }

    @Test fun oldServerSnapshotCannotOverwriteLocalEdits() = runBlocking {
        assertTrue(apply(1).newlyArrivedUnread.isEmpty())
        val message = db.messageDao().getByUid(1, 1, 1)!!
        val items = listOf(1L to message.id)
        edits.enqueueFlags(items, WritebackAction.SET_SEEN, true)
        edits.enqueueFlags(items, WritebackAction.SET_STARRED, true)
        val second = apply(1, 2)
        assertEquals(1, second.newlyArrivedUnread.size)
        val updated = db.messageDao().getById(message.id)!!
        assertTrue(updated.isSeen && updated.isStarred)
        assertEquals(1, db.accountDao().getById(1)!!.unreadCount)
        assertEquals(2, db.writebackDao().countPending())
    }

    @Test fun replacementGenerationDropsObsoleteEditsAndBlobsWithoutNewMailAlerts() = runBlocking {
        apply(1)
        val message = db.messageDao().getByUid(1, 1, 1)!!
        val blob = blobs.write(byteArrayOf(1, 2, 3))
        db.messageDao().update(message.copy(bodyPlainBlob = blob))
        edits.enqueueFlags(listOf(1L to message.id), WritebackAction.SET_SEEN, true)
        val result = apply(1, 2, validity = 8)
        assertTrue(result.newlyArrivedUnread.isEmpty())
        assertNull(blobs.read(blob))
        assertEquals(0, db.writebackDao().countPending())
        assertEquals(8L, db.messageDao().getByUid(1, 1, 1)!!.uidValidity)
    }

    @Test fun staleSyncOrRenewalDoesNotReactivateDisabledMailbox() = runBlocking {
        db.accountDao().batchUpdateStatus(listOf(1L), "DISABLED")
        assertTrue(runCatching { apply(1) }.isFailure)
        db.accountDao().updateSyncResult(1, 2, 123, null, "ACTIVE")
        db.accountDao().updateSyncStatusOnly(1, 123, null, "ERROR")
        db.accountDao().updateTokenRefreshResult(1, null, 123, null, "ACTIVE", null)
        assertEquals("DISABLED", db.accountDao().getById(1)!!.status)
        assertTrue(db.accountDao().getIdsForSync(listOf("P1_ACTIVE")).isEmpty())
    }

    @Test fun bulkEditsCoalesceAndUndoDoesNotResurrectExpiredDeletes() = runBlocking {
        val ids = (1L..520L).map { uid ->
            db.messageDao().insertIgnore(MessageEntity(accountId = 1, folderId = 1, uid = uid,
                uidValidity = 7, fromAddr = "mail@example.invalid", subject = "Test", dateUtc = uid))
        }
        val all = ids.map { 1L to it }
        assertNull(edits.enqueueDeletes(listOf(2L to ids.first()), 5))
        assertEquals(520, edits.enqueueFlags(all + all, WritebackAction.SET_SEEN, true))
        edits.enqueueFlags(all, WritebackAction.SET_SEEN, false)
        assertEquals(520, db.writebackDao().countPending())
        assertEquals(520, db.accountDao().getById(1)!!.unreadCount)
        val oneDelete = edits.enqueueDeletes(all.take(1), 5)!!
        val bulkDelete = edits.enqueueDeletes(all + all, 5)!!
        assertEquals(519, bulkDelete.messageIds.size)
        assertEquals(0, db.accountDao().getById(1)!!.unreadCount)
        now = 4
        assertEquals(519, edits.undoDeletes(bulkDelete))
        now = 5
        assertEquals(0, edits.undoDeletes(oneDelete))
        assertEquals(519, db.accountDao().getById(1)!!.unreadCount)
        val one = db.writebackDao().getForFolder(1, 1).single { it.action == "DELETE" }
        db.writebackDao().markFailed(one.id, "Test")
        assertEquals(1, edits.clearFailed())
        assertEquals(520, db.accountDao().getById(1)!!.unreadCount)
    }

    @Test fun undoFromEarlierInteractionCannotCancelANewerDelete() = runBlocking {
        apply(1)
        val message = db.messageDao().getByUid(1, 1, 1)!!
        val items = listOf(1L to message.id)
        val first = edits.enqueueDeletes(items, 5000)!!
        assertEquals(1, edits.undoDeletes(first))
        val second = edits.enqueueDeletes(items, 5000)!!
        assertEquals(first.expiresAt, second.expiresAt)
        assertEquals(0, edits.undoDeletes(first))
        assertTrue(db.messageDao().getById(message.id)!!.isLocalDeleted)
        assertEquals(1, edits.undoDeletes(second))
        assertFalse(db.messageDao().getById(message.id)!!.isLocalDeleted)
    }

    @Test fun incompleteAttachmentRetryKeepsPreviousPartsUntilAuthoritativeResponse() = runBlocking {
        apply(1)
        val msg = db.messageDao().getByUid(1, 1, 1)!!
        val store = MessageBodyStore(db, blobs)
        fun body(part: String, complete: Boolean) = FetchedMessageBody(
            "body", null, listOf(AttachmentPart(part, "$part.txt", "text/plain", 1, null, false, part.toByteArray())),
            attachmentsComplete = complete
        )
        store.save(msg, body("a", false), "body")
        val oldKey = db.attachmentDao().getForMessage(msg.id).single().blobKey
        store.save(msg, body("b", false), "body")
        assertEquals(setOf("a", "b"), db.attachmentDao().getForMessage(msg.id).map { it.partId }.toSet())
        assertNotNull(blobs.read(oldKey))
        store.save(msg, body("b", true), "body")
        assertEquals("b", db.attachmentDao().getForMessage(msg.id).single().partId)
        assertNull(blobs.read(oldKey))
        assertEquals("READY", db.messageDao().getById(msg.id)!!.bodyState)
    }

    @Test fun quotaPreservesOfflineTextAndDropsOnlyEvictedSearchTerms() = runBlocking {
        apply(1)
        val msg = db.messageDao().getByUid(1, 1, 1)!!
        val store = MessageBodyStore(db, blobs)
        val cache = MessageCache(db, blobs)
        val content = "readable " + "body ".repeat(44) + "bodyonlykeyword"
        val part = AttachmentPart("a", "document.txt", "text/plain", 16, null, false, ByteArray(16))
        val saved = store.save(msg, FetchedMessageBody(content, "<p>$content</p>", listOf(part)), content)
        val total = blobs.totalBytes()
        assertEquals(0L, cache.enforce(0, msg.id))
        assertEquals(16L, cache.enforce(total - 1))
        val partial = db.messageDao().getById(msg.id)!!
        assertEquals("PARTIAL", partial.bodyState)
        assertNotNull(blobs.fileFor(partial.bodyHtmlBlob!!))
        assertEquals(content, blobs.read(partial.bodyPlainBlob)!!.decodeToString())
        assertNull(db.attachmentDao().getForMessage(msg.id).single().blobKey)
        assertTrue(indexed(msg.id, "bodyonlykeyword"))
        assertEquals(total - 16, cache.enforce(0))
        assertNull(blobs.fileFor(saved.message.bodyHtmlBlob!!))
        assertNull(blobs.read(saved.message.bodyPlainBlob))
        assertEquals("HEADER_ONLY", db.messageDao().getById(msg.id)!!.bodyState)
        assertFalse(indexed(msg.id, "bodyonlykeyword"))
        assertTrue(indexed(msg.id, "readable"))
        assertTrue(indexed(msg.id, "sender"))
    }

    private fun indexed(id: Long, term: String) = db.openHelper.readableDatabase.query(
        "SELECT docid FROM messages_fts WHERE docid = ? AND messages_fts MATCH ?", arrayOf<Any>(id, term)
    ).use { it.moveToFirst() }

    @Test fun manualCleanupPreservesPrimaryDraftAndUnconfirmedOutbox() = runBlocking {
        apply(1)
        val msg = db.messageDao().getByUid(1, 1, 1)!!
        val store = MessageBodyStore(db, blobs)
        val content = "cache " + "body ".repeat(44) + "privatekeyword"
        val saved = store.save(msg, FetchedMessageBody(content, null, emptyList()), content)
        val draft = blobs.write(ByteArray(27), "draft_att")
        db.draftDao().upsert(DraftEntity(accountId = 1, attachmentsJson = """[{"blobKey":"$draft"}]"""))
        val pending = blobs.write(ByteArray(73), "outbox_smtp")
        db.outboxDao().insert(OutboxQueueEntity(accountId = 1, idempotencyKey = "test",
            mimeBlobKey = pending, state = "UNKNOWN"))
        val cache = MessageCache(db, blobs)
        db.accountDao().update(account.copy(syncTier = "P0_PINNED"))
        assertEquals(0L, cache.enforce(0L))
        assertEquals(0L, cache.clearNonPrimary())
        assertTrue(indexed(msg.id, "privatekeyword"))
        assertNotNull(blobs.read(saved.message.bodyPlainBlob))
        db.accountDao().update(account)
        assertEquals(content.length.toLong(), cache.clearNonPrimary())
        assertTrue(indexed(msg.id, "cache"))
        assertFalse(indexed(msg.id, "privatekeyword"))
        assertEquals(100L, blobs.totalBytes())
        assertNotNull(blobs.fileFor(draft))
        assertNotNull(blobs.fileFor(pending))
        // Clean up stale text terms left by older app versions even without any body references.
        db.messageDao().update(db.messageDao().getById(msg.id)!!.copy(bodyState = "NONE"))
        db.upsertMessageFts(msg.id, "orphanword")
        assertEquals(0L, cache.clearNonPrimary())
        assertFalse(indexed(msg.id, "orphanword"))
        assertTrue(indexed(msg.id, "cache"))
    }

    @Test fun cleanupSkipsUnchangedHeadersAndRepairsStaleRowsAcrossBatches() = runBlocking {
        apply(*(1L..254L).toList().toLongArray())
        val missing = db.messageDao().getByUid(1, 1, 2)!!
        val stale = db.messageDao().getByUid(1, 1, 252)!!
        val sql = db.openHelper.writableDatabase
        // Simulate an upgraded mailbox and keep one newly indexed header in the same folder.
        sql.execSQL("UPDATE messages SET body_state = 'NONE' WHERE uid <= 253")
        sql.execSQL("DELETE FROM messages_fts WHERE docid = ?", arrayOf(missing.id))
        db.upsertMessageFts(stale.id, "orphanword " + "x".repeat(9000))
        sql.execSQL("CREATE TRIGGER protect_current BEFORE UPDATE OF body_state ON messages " +
            "WHEN OLD.uid = 254 BEGIN SELECT RAISE(ABORT,'unnecessary update'); END")
        val cache = MessageCache(db, blobs)
        assertEquals(0L, cache.clearNonPrimary())
        assertTrue(indexed(missing.id, "sender"))
        assertFalse(indexed(stale.id, "orphanword"))
        assertTrue(indexed(stale.id, "sender"))
        assertTrue(db.messageDao().nonPrimarySearchHeadersAfter(0).isEmpty())
        sql.execSQL("CREATE TRIGGER protect_all BEFORE UPDATE OF body_state ON messages " +
            "BEGIN SELECT RAISE(ABORT,'unexpected repeated update'); END")
        assertEquals(0L, cache.clearNonPrimary())
    }

    @Test fun failedCleanupDoesNotUnlinkCommittedFiles() = runBlocking {
        apply(1)
        val msg = db.messageDao().getByUid(1, 1, 1)!!
        val saved = MessageBodyStore(db, blobs).save(msg, FetchedMessageBody("body", null, emptyList()), "body")
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_cleanup BEFORE UPDATE OF body_state ON messages " +
                "WHEN NEW.body_state='HEADER_ONLY' BEGIN SELECT RAISE(ABORT,'test'); END")
        val cache = MessageCache(db, blobs)
        assertTrue(runCatching { cache.clearNonPrimary() }.isFailure)
        assertTrue(runCatching { cache.enforce(0) }.isFailure)
        assertEquals("READY", db.messageDao().getById(msg.id)!!.bodyState)
        assertTrue(indexed(msg.id, "body"))
        assertEquals("body", blobs.read(saved.message.bodyPlainBlob)!!.decodeToString())
    }

    @Test fun lateBodyCommitKeepsNewFlagsAndRejectsDeletedMessage() = runBlocking {
        apply(1)
        val msg = db.messageDao().getByUid(1, 1, 1)!!
        val store = MessageBodyStore(db, blobs)
        val content = FetchedMessageBody("body", "<p>body</p>", emptyList())
        val items = listOf(1L to msg.id)
        edits.enqueueFlags(items, WritebackAction.SET_STARRED, true)
        val first = store.save(msg, content, "body")
        assertTrue(first.message.isStarred)
        assertNotNull(blobs.read(first.message.bodyHtmlBlob))
        val replaced = store.save(first.message, content, "updated")
        assertNull(blobs.read(first.message.bodyHtmlBlob))
        assertEquals("updated", blobs.read(replaced.message.bodyPlainBlob)!!.decodeToString())
        assertEquals(0, db.messageDao().updatePreview(msg.id, first.message.bodyPlainBlob!!, "stale"))
        assertEquals("updated", db.messageDao().getById(msg.id)!!.previewText)
        val before = blobs.totalBytes()
        edits.enqueueDeletes(items, 500)
        assertTrue(runCatching { store.save(msg, content, "stale") }.isFailure)
        assertTrue(db.messageDao().getById(msg.id)!!.isLocalDeleted)
        assertEquals(before, blobs.totalBytes())
    }

    @Test fun wideningImapWindowDoesNotReplayHistoryThroughMailRules() = runBlocking {
        apply(9, 10)
        val latest = apply(1, 7, 9, 10, 12)
        assertEquals(3, latest.insertedCount)
        assertEquals(listOf(12L), latest.newlyArrivedUnread.map { it.uid })
        assertNotNull(db.messageDao().getByUid(1, 1, 1))
    }

    @Test fun graphBackfillPreservesPageTiesAndFullResultRetiresVanishedOldestMail() = runBlocking {
        suspend fun graph(full: Boolean, vararg entries: Pair<Long, Long>): StoredHeaders {
            val result = FolderSyncOutcome(SyncWindow.GRAPH_PAGE, "INBOX", 1, 0, entries.size, entries.size,
                entries.map { (uid, date) -> MessageHeader(uid, 1, null, null, null, "sender@example.invalid",
                    "", emptyList(), emptyList(), "Test", date, 10, false, false, false, remoteId = "m$uid") },
                coversEntireFolder = full)
            return headers.apply(account, db.folderDao().getById(1)!!, result, 1000)
        }
        graph(false, 1L to 300L, 2L to 200L, 3L to 100L)
        val history = graph(false, 4L to 400L, 1L to 300L, 2L to 200L, 5L to 100L)
        assertEquals(listOf(4L), history.newlyArrivedUnread.map { it.uid })
        assertNotNull(db.messageDao().getByUid(1, 1, 3))
        val complete = graph(true, 4L to 400L, 1L to 300L, 2L to 200L)
        assertTrue(complete.newlyArrivedUnread.isEmpty())
        assertNull(db.messageDao().getByUid(1, 1, 3))
        assertNull(db.messageDao().getByUid(1, 1, 5))
        graph(true)
        assertTrue(db.messageDao().getIdsForFolder(1, 1).isEmpty())
    }

    @Test fun fullReconciliationDeletesOnlyCoveredMessagesAndTheirCache() = runBlocking {
        apply(1, 2, 3, 4)
        val old = db.messageDao().getByUid(1, 1, 1)!!
        val removed = db.messageDao().getByUid(1, 1, 3)!!
        val key = blobs.write("cached".toByteArray())
        db.messageDao().update(removed.copy(bodyPlainBlob = key))
        apply(2, 4)
        assertNotNull(db.messageDao().getById(old.id))
        assertNull(db.messageDao().getById(removed.id))
        assertNull(blobs.read(key))
    }

    @Test fun enqueueFailureRollsBackLocalFlags() = runBlocking {
        apply(1)
        val id = db.messageDao().getByUid(1, 1, 1)!!.id
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_insert BEFORE INSERT ON writeback_queue BEGIN SELECT RAISE(ABORT,'test'); END"
        )
        assertTrue(runCatching { edits.enqueueFlags(listOf(1L to id), WritebackAction.SET_SEEN, true) }.isFailure)
        assertFalse(db.messageDao().getById(id)!!.isSeen)
        assertEquals(1, db.accountDao().getById(1)!!.unreadCount)
    }
}
