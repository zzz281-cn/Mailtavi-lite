package com.zmail.core.storage

import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InboxDaoPagingTest {
    private suspend fun PagingSource<Int, MessageListItem>.page(): List<Long> {
        val result = load(PagingSource.LoadParams.Refresh(null, 30, false))
        check(result is PagingSource.LoadResult.Page) { result.toString() }
        return result.data.map { it.id }
    }

    @Test fun singleChineseCharacterAlsoFindsEndOfAnIndexedBodyTerm() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ZmailDatabase::class.java).build()
        try {
            db.openHelper.writableDatabase.execSQL(
                "CREATE VIRTUAL TABLE messages_fts USING fts4(search_tokens, tokenize=unicode61)")
            db.groupDao().insert(GroupEntity(id = 1, name = "Default"))
            db.accountDao().insertIgnore(AccountEntity(id = 1, email = "box@example.invalid", displayName = "Test",
                imapHost = "example.invalid", providerPreset = "custom"))
            db.folderDao().insertIgnore(FolderEntity(id = 1, accountId = 1,
                role = "INBOX", remoteName = "INBOX", displayName = "INBOX"))
            val dao = db.messageDao()
            val row = MessageEntity(id = 1, uid = 1, accountId = 1, folderId = 1, uidValidity = 1,
                fromAddr = "sender@example.invalid", subject = "Test", dateUtc = 10, bodyState = "READY")
            for (index in 1L..3L) {
                dao.insertIgnore(row.copy(id = index, uid = index, isLocalDeleted = index == 3L))
                val body = if (index == 2L) "第二封 激活码" else "第一封 取件码 Receipt478"
                db.upsertMessageFts(index, CjkFtsTokenizer.tokenizeForIndex(row.subject, row.fromAddr, body))
            }
            fun search(query: String) = dao.pagingSearch(query)
            assertEquals(listOf(2L, 1L), search("码").page())
            assertEquals(listOf(1L), search("码 receipt").page())
            assertEquals(listOf(1L), search("件码").page())
            assertTrue(search("码 -nosuch").page().isEmpty())
        } finally { db.close() }
    }

    @Test fun pagesKeepStableIdsAndCountThreadsOutsideTheVisiblePage() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ZmailDatabase::class.java).build()
        try {
            db.openHelper.writableDatabase.execSQL(
                "CREATE VIRTUAL TABLE messages_fts USING fts4(search_tokens, tokenize=unicode61)")
            db.groupDao().insert(GroupEntity(id = 1, name = "Default"))
            db.accountDao().insertIgnore(AccountEntity(id = 1, email = "box@example.invalid", displayName = "Test",
                imapHost = "example.invalid", providerPreset = "custom"))
            db.folderDao().insertIgnore(FolderEntity(id = 1, accountId = 1,
                role = "INBOX", remoteName = "INBOX", displayName = "INBOX"))
            val dao = db.messageDao()
            for (id in 1L..103L) {
                dao.insertIgnore(MessageEntity(id = id, uid = id, accountId = 1, folderId = 1, uidValidity = 1,
                    fromAddr = "sender@example.invalid", subject = "Invoice", dateUtc = 10,
                    conversationId = "same-thread", isLocalDeleted = id == 55L))
                db.upsertMessageFts(id, "invoice")
            }
            for (source in listOf(dao.pagingSearch("invoi"), dao.pagingGroupInbox(listOf(1L)),
                    dao.pagingAccountFolder(1L, 1L), dao.pagingUnreadInboxByTiers(listOf("P1_ACTIVE")))) {
                val collected = mutableListOf<Long>()
                var next: PagingSource.LoadParams<Int> = PagingSource.LoadParams.Refresh(null, 30, false)
                while (true) {
                    val page = source.load(next)
                    check(page is PagingSource.LoadResult.Page)
                    assertTrue(page.data.all { it.threadCount == 102 })
                    collected.addAll(page.data.map { it.id })
                    val key = page.nextKey ?: break
                    check(collected.size <= 102)
                    next = PagingSource.LoadParams.Append(key, 30, false)
                }
                assertEquals((103L downTo 1L).filter { it != 55L }, collected)
            }
        } finally { db.close() }
    }

    @Test fun twentyThousandMessagesKeepAbsolutePositionsAcrossDeepJumpsAndDeletion() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ZmailDatabase::class.java).build()
        try {
            db.groupDao().insert(GroupEntity(id = 1, name = "Default"))
            db.accountDao().insertIgnore(AccountEntity(id = 1, email = "box@example.invalid", displayName = "Test",
                imapHost = "example.invalid", providerPreset = "custom"))
            db.folderDao().insertIgnore(FolderEntity(id = 1, accountId = 1,
                role = "INBOX", remoteName = "INBOX", displayName = "INBOX"))
            val sql = db.openHelper.writableDatabase
            sql.execSQL("CREATE VIRTUAL TABLE messages_fts USING fts4(search_tokens, tokenize=unicode61)")
            sql.execSQL("""
                WITH RECURSIVE ids(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM ids WHERE n < 20000)
                INSERT INTO messages(id, account_id, folder_id, uid, uid_validity, from_addr, from_name, to_json,
                    cc_json, subject, preview_text, date_utc, size_bytes, has_attachments, is_seen, is_starred,
                    is_local_archived, is_local_deleted, body_state, conversation_id)
                SELECT n, 1, 1, n, 1, 'sender@example.invalid', 'Sender', '[]', '[]', 'Invoice ' || n,
                    '', n, 10, 0, 1, 0, 0, 0, 'HEADER_ONLY', 'thread-' || ((n - 1) / 10) FROM ids
            """.trimIndent())
            sql.execSQL("INSERT INTO messages_fts(docid, search_tokens) SELECT id, subject FROM messages")
            val dao = db.messageDao()
            val source = dao.pagingSearch("invoice")
            assertTrue(source.jumpingSupported)
            val request = PagingSource.LoadParams.Refresh(18000, 90, true)
            val page = source.load(request)
            check(page is PagingSource.LoadResult.Page)
            assertEquals(18000, page.itemsBefore)
            assertEquals(1910, page.itemsAfter)
            assertEquals(2000L, page.data.first().id)
            assertEquals(1911L, page.data.last().id)
            assertTrue(page.data.all { it.threadCount == 10 })
            val state = PagingState(listOf(page), 18045, PagingConfig(pageSize = 30, enablePlaceholders = true), 18000)
            assertEquals(18000, source.getRefreshKey(state))
            val invalidated = CompletableDeferred<Unit>()
            source.registerInvalidatedCallback { invalidated.complete(Unit) }
            dao.setLocalDeleted(listOf(2000L), true)
            withTimeout(5000) { invalidated.await() }
            assertTrue(source.load(request) is PagingSource.LoadResult.Invalid)
            val replacement = dao.pagingSearch("invoice").load(request)
            check(replacement is PagingSource.LoadResult.Page)
            assertEquals(1999L, replacement.data.first().id)
            assertEquals(9, replacement.data.first().threadCount)
            assertEquals(1909, replacement.itemsAfter)
            val members = dao.observeConversationMessages(1L, "thread-199").first()
            assertEquals((1991L..1999L).toList(), members.map { it.id })
            assertTrue(members.all { it.fromName == "Sender" && !it.isStarred })
            val latest = dao.pagingUnifiedInboxByTiers(listOf("P1_ACTIVE")).page()
            assertEquals((20000L downTo 19971L).toList(), latest)
        } finally { db.close() }
    }

    @Test fun overviewIncludesEmptyMailboxesAndTracksReadAndArchiveWithoutCachedCounters() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ZmailDatabase::class.java).build()
        try {
            val messages = db.messageDao()
            val overview = messages.observeInboxOverview()
            assertEquals(InboxOverview(0, 0, 0, 0, 0), overview.first())
            db.groupDao().insert(GroupEntity(id = 1, name = "Default"))
            val primary = AccountEntity(id = 1, email = "first@example.invalid", displayName = "Test",
                syncTier = "P0_PINNED", imapHost = "example.invalid", providerPreset = "custom", unreadCount = 88)
            db.accountDao().insertIgnore(primary)
            db.accountDao().insertIgnore(primary.copy(id = 2, email = "second@example.invalid", syncTier = "P1_ACTIVE"))
            db.accountDao().insertIgnore(primary.copy(id = 3, email = "third@example.invalid", syncTier = "P2_DORMANT"))
            assertEquals(InboxOverview(3, 1, 1, 0, 0), overview.first())
            db.folderDao().insertIgnore(FolderEntity(id = 1, accountId = 1, role = "INBOX",
                remoteName = "INBOX", displayName = "Inbox"))
            repeat(3) { index ->
                val id = index + 1L
                messages.insertIgnore(MessageEntity(id = id, uid = id, uidValidity = 1, accountId = 1, folderId = 1,
                    fromAddr = "from@example.invalid", subject = "Overview $id", dateUtc = id))
            }
            assertEquals(InboxOverview(3, 1, 1, 3, 0), overview.first())
            messages.setSeen(listOf(1L), true)
            messages.archiveLocal(2L)
            assertEquals(InboxOverview(3, 1, 1, 1, 0), overview.first())
            db.accountDao().update(primary.copy(syncTier = "P1_ACTIVE"))
            assertEquals(InboxOverview(3, 0, 2, 0, 1), overview.first())
        } finally { db.close() }
    }

    @Test fun filtersHonorTierFolderAndStableOrderForEqualDates() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ZmailDatabase::class.java).build()
        try {
            db.groupDao().insert(GroupEntity(id = 1, name = "Default"))
            val messages = db.messageDao()
            val primary = listOf("P0_PINNED")
            val active = listOf("P1_ACTIVE")
            val both = primary + active
            suspend fun insert(id: Long, tier: String, role: String = "INBOX", deleted: Boolean = false) {
                db.accountDao().insertIgnore(AccountEntity(id = id, email = "a$id@example.invalid", displayName = "Test",
                    syncTier = tier, imapHost = "example.invalid", providerPreset = "custom"))
                db.folderDao().insertIgnore(FolderEntity(id = id, accountId = id,
                    role = role, remoteName = role, displayName = role))
                messages.insertIgnore(MessageEntity(id = id, uid = id, uidValidity = 1, accountId = id, folderId = id,
                    fromAddr = "from@example.invalid", dateUtc = 10L, isStarred = true, isLocalDeleted = deleted,
                    subject = if (id == 1L) "50% off" else "Hello"))
            }
            insert(1L, primary.single())
            insert(2L, active.single())
            insert(3L, "P2_DORMANT")
            insert(4L, primary.single(), "SENT")
            insert(5L, active.single(), deleted = true)
            insert(6L, "P2_DORMANT", "JUNK")
            insert(7L, "P2_DORMANT")
            messages.setSeen(listOf(7L), true)
            messages.setStarred(listOf(7L), false)
            assertEquals(listOf(1L), messages.pagingStarredInboxByTiers(primary).page())
            assertEquals(listOf(2L), messages.pagingStarredInboxByTiers(active).page())
            assertEquals(listOf(2L, 1L), messages.pagingStarredInboxByTiers(both).page())
            assertEquals(listOf(2L, 1L), messages.pagingUnifiedInboxByTiers(both).page())
            assertEquals(InboxOverview(7, 2, 2, 1, 1), messages.observeInboxOverview().first())
            assertEquals(listOf(1L), messages.pagingSearchFallback("%").page())
            val drawer = db.accountDao().observeDrawerMailboxes().first()
            assertEquals(listOf(1L, 4L), drawer.filter { it.syncTier == primary.single() }.map { it.id })
            assertEquals(listOf(2L, 5L), drawer.filter { it.syncTier == active.single() }.map { it.id })
            assertEquals(4, drawer.size)
            assertEquals(listOf(6L), messages.pagingFilteredFolder(6, 1, "JUNK").page())
            assertTrue(messages.pagingFilteredFolder(1, 1, "JUNK").page().isEmpty())
            assertEquals(listOf(1L), messages.pagingFilteredFolder(1, 1, "UNREAD").page())
            assertTrue(messages.pagingFilteredFolder(7, 7, "UNREAD").page().isEmpty())
            assertEquals(listOf(1L), messages.pagingFilteredFolder(1, 1, "STARRED").page())
            assertTrue(messages.pagingFilteredFolder(7, 7, "STARRED").page().isEmpty())
        } finally {
            db.close()
        }
    }
}
