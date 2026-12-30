package com.zmail.feature.inbox

import androidx.paging.ItemSnapshotList
import androidx.paging.PagingData
import com.zmail.core.storage.GroupWithCount
import com.zmail.core.storage.InboxOverview
import com.zmail.core.storage.MessageListItem
import com.zmail.core.storage.cachedPagesByQuery
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class InboxQueryTest {
    private fun query(
        scope: InboxScope = InboxScope.UnifiedP0,
        tier: HomeTierFilter = HomeTierFilter.ALL,
        filter: P0QuickFilter = P0QuickFilter.INBOX,
        search: String = "",
        groups: List<GroupWithCount> = emptyList()
    ) = inboxQuery(scope, tier, filter, search, groups)

    @Test fun newTierFilterFolderOrKeywordRestartsFromNewest() {
        assertNotEquals(query(), query(tier = HomeTierFilter.ACTIVE))
        assertNotEquals(query(), query(filter = P0QuickFilter.UNREAD))
        val account = InboxScope.Account(7L, "user@example.invalid", 3L, "Inbox")
        assertEquals(listOf("全部", "未读邮件", "星标邮件", "垃圾邮件"), MailboxFilter.entries.map { it.label })
        assertEquals(4, MailboxFilter.entries.map { query(account.copy(filter = it)) }.distinct().size)
        assertNotEquals(query(account), query(account.copy(folderId = 4L)))
        assertEquals(query(account), query(account.copy(folderName = "收件箱", fromLibrary = true)))
        assertNotEquals(query(search = "new"), query(search = "old"))
        assertEquals(query(search = "invoice"), query(account, search = "  invoice  "))
        assertEquals(query(), query(search = " "))
    }

    @Test fun bannerDoesNotWelcomeReturningUsersDuringColdStart() {
        val unknown = inboxBanner(null, HomeTierFilter.ALL, false)
        assertEquals("未读邮件", unknown.title)
        assertEquals("正在读取邮箱…", unknown.description)
        assertEquals("邮箱库", unknown.action)
        val empty = inboxBanner(InboxOverview(0, 0, 0, 0, 0), HomeTierFilter.ALL, false)
        assertEquals("添加账号", empty.action)
        val dormant = inboxBanner(InboxOverview(1, 0, 0, 0, 0), HomeTierFilter.ALL, true)
        assertEquals("邮箱库", dormant.action)
        assertEquals("0 封未读", dormant.title)
    }

    @Test fun tierSwitchReusesOneSnapshotWithoutMixingItsCounts() {
        val counts = InboxOverview(8, 2, 5, 4, 17)
        assertEquals("21 封未读", inboxBanner(counts, HomeTierFilter.ALL, false).title)
        assertEquals("4 封未读", inboxBanner(counts, HomeTierFilter.PRIMARY, false).title)
        assertEquals("17 封未读", inboxBanner(counts, HomeTierFilter.ACTIVE, false).title)
        assertEquals("主要 2 · 活跃 5", inboxBanner(counts, HomeTierFilter.ALL, true).description)
    }

    @Test fun onlyChangesToGroupMembershipChangeTheList() {
        val scope = InboxScope.Group(1L, "Work")
        fun child(id: Long) = GroupWithCount(
            id = id, name = "Child", parentId = 1, sortOrder = 0, proxyUrl = null,
            defaultSyncTier = "P1_ACTIVE", accountCount = 1, unreadCount = 1
        )
        val first = query(scope, groups = listOf(child(2), child(3)))
        assertEquals(InboxQuery.Group(listOf(1L, 2L, 3L)), first)
        assertEquals(first, query(scope.copy(groupName = "New"), groups = listOf(child(3), child(2).copy(unreadCount = 9))))
        assertNotEquals(first, query(scope, groups = listOf(child(2))))
    }

    @Test fun aNewQueryNeverReplaysOldPagesAndResubscribingKeepsTheCurrentStream() = runTest {
        val searches = MutableSharedFlow<InboxQuery>(replay = 1)
        val streams = Channel<InboxPages>(Channel.UNLIMITED)
        val started = mutableListOf<InboxQuery>()
        val cancelled = mutableListOf<InboxQuery>()
        val collector = backgroundScope.launch {
            searches.cachedPagesByQuery { request ->
                flow {
                    started += request
                    try {
                        emit(PagingData.empty<MessageListItem>())
                        awaitCancellation()
                    } finally {
                        cancelled += request
                    }
                }
            }.collect { streams.send(it) }
        }
        val secondMessage = query(search = "longfixture")
        searches.emit(secondMessage)
        val result = streams.receive()
        result.rows.first()
        result.rows.first()
        assertEquals(listOf(secondMessage), started)
        searches.emit(secondMessage)
        searches.emit(query())
        val inbox = streams.receive()
        assertEquals(query(), inbox.query)
        assertNotSame(result.rows, inbox.rows)
        assertEquals(listOf(secondMessage), cancelled)
        inbox.rows.first()
        assertEquals(listOf(secondMessage, query()), started)
        collector.cancel()
        collector.join()
        assertEquals(started, cancelled)
    }

    @Test fun undoUsesAbsolutePositionAfterOlderPagesWereDropped() {
        val row = MessageListItem(10L, 1L, "box@example.invalid", 1, "", "", "Invoice", "", 1, false, true, false, null)
        val snapshot = ItemSnapshotList(180, 2_000, listOf(row, row.copy(id = 12L)))
        assertEquals(181, snapshot.positionOfAny(setOf(12L)))
        assertNull(snapshot.positionOfAny(setOf(7L)))
        assertTrue(inboxPaging.enablePlaceholders)
        assertTrue(inboxPaging.maxSize < Int.MAX_VALUE)
    }

    @Test fun syncFailureBannerMatchesOnlyItsOriginQuery() {
        val unified = InboxQuery.Unified(HomeTierFilter.ALL, P0QuickFilter.INBOX)
        val acc = InboxQuery.Folder(2L, 9L, MailboxFilter.ALL)
        val failure = SyncFailureBanner(acc, "同步失败：网络错误", partial = false)
        assertEquals(acc, failure.query)
        assertNotEquals(unified, failure.query)
    }
}
