package com.zmail.feature.inbox

import androidx.paging.ItemSnapshotList
import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import com.zmail.core.storage.GroupWithCount
import com.zmail.core.storage.MessageDao
import com.zmail.core.storage.MessageListItem
import com.zmail.core.storage.QueryPages

/** Identify a list by the data it shows, independent of labels, unread counts and entry route. */
internal sealed interface InboxQuery {
    data class Unified(val tier: HomeTierFilter, val filter: P0QuickFilter) : InboxQuery
    data class Group(val ids: List<Long>) : InboxQuery
    data class Folder(val accountId: Long, val folderId: Long, val filter: MailboxFilter) : InboxQuery
    data class Search(val text: String) : InboxQuery

    fun source(dao: MessageDao): PagingSource<Int, MessageListItem> = when (this) {
        is Search -> dao.pagingSearch(text)
        is Group -> dao.pagingGroupInbox(ids)
        is Folder -> when (filter) {
            MailboxFilter.ALL -> dao.pagingAccountFolder(accountId, folderId)
            else -> dao.pagingFilteredFolder(accountId, folderId, filter.name)
        }
        is Unified -> when (filter) {
            P0QuickFilter.INBOX -> dao.pagingUnifiedInboxByTiers(tier.tierNames)
            P0QuickFilter.UNREAD -> dao.pagingUnreadInboxByTiers(tier.tierNames)
            P0QuickFilter.OTP -> dao.pagingOtpInboxByTiers(tier.tierNames)
            P0QuickFilter.STARRED -> dao.pagingStarredInboxByTiers(tier.tierNames)
        }
    }
}

internal fun inboxQuery(
    scope: InboxScope,
    tier: HomeTierFilter,
    filter: P0QuickFilter,
    search: String,
    groups: List<GroupWithCount>
): InboxQuery {
    val text = search.trim()
    if (text.isNotEmpty()) return InboxQuery.Search(text)
    return when (scope) {
        InboxScope.UnifiedP0 -> InboxQuery.Unified(tier, filter)
        is InboxScope.Group -> InboxQuery.Group(SidebarGroupTreeHelper.expandDescendantIds(scope.groupId, groups).sorted())
        is InboxScope.Account -> InboxQuery.Folder(scope.accountId, scope.folderId, scope.filter)
    }
}

internal typealias InboxPages = QueryPages<InboxQuery, MessageListItem>

// Absolute positions survive page eviction and database invalidation. Large jumps (e.g.
// "back to top") can load the destination without paging through the entire mailbox.
internal val inboxPaging = PagingConfig(pageSize = 30, enablePlaceholders = true, maxSize = 240, jumpThreshold = 90)

internal fun ItemSnapshotList<MessageListItem>.positionOfAny(ids: Set<Long>): Int? {
    val offset = items.indexOfFirst { it.id in ids }
    return if (offset < 0) null else placeholdersBefore + offset
}
