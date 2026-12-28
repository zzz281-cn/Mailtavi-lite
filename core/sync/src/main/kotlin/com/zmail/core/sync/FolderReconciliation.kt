package com.zmail.core.sync

import com.zmail.core.model.FolderSyncOutcome
import com.zmail.core.model.SyncWindow
import com.zmail.core.storage.FolderEntity
import com.zmail.core.storage.MessageSyncRef

/** Keep the discovery deadline independent of frequent header polls. */
internal fun shouldDiscoverFolders(lastPull: Long, now: Long): Boolean {
    val day = 24L * 60 * 60 * 1000
    return lastPull <= 0 || lastPull > now || lastPull / day != now / day
}

// Only IMAP sync results contain UIDs suitable for BODY.PEEK, including Outlook XOAUTH2.
internal fun FolderSyncOutcome.hasImapUids() =
    window == SyncWindow.IMAP_FULL || window == SyncWindow.IMAP_INCREMENTAL

internal fun FolderSyncOutcome.coversWindow() =
    window == SyncWindow.IMAP_FULL || window == SyncWindow.GRAPH_PAGE

internal fun FolderEntity.afterSync(result: FolderSyncOutcome, now: Long) = copy(
    uidValidity = result.uidValidity,
    uidNext = result.uidNext,
    totalCount = result.totalCount,
    unreadCount = result.unreadCount,
    lastSyncAt = now,
    lastFullSyncAt = when (result.window) {
        SyncWindow.IMAP_FULL -> now
        SyncWindow.GRAPH_PAGE -> 0L // Graph cursors cannot seed an IMAP incremental sync.
        else -> lastFullSyncAt
    }
)

internal fun FolderSyncOutcome.vanishedIds(local: List<MessageSyncRef>): List<Long> {
    if (!coversWindow()) return emptyList()
    val fetched = headers.mapTo(hashSetOf()) { it.uid }
    if (coversEntireFolder) {
        check(fetched.size == totalCount && headers.size == totalCount) { "邮件列表不完整，请重新同步" }
        return local.filterNot { it.uid in fetched }.map { it.id }
    }
    if (headers.isEmpty()) return emptyList()
    val minUid = headers.minOf { it.uid }
    val minDate = headers.minOf { it.dateUtc }
    return local.filter { row ->
        // A Graph page can end in the middle of a group with identical timestamps.
        row.uid !in fetched && if (window == SyncWindow.GRAPH_PAGE) row.dateUtc > minDate else row.uid >= minUid
    }.map { it.id }
}
