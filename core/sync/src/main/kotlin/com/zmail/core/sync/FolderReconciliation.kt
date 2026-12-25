package com.zmail.core.sync

import com.zmail.core.model.FolderSyncOutcome
import com.zmail.core.model.SyncWindow
import com.zmail.core.storage.FolderEntity
import com.zmail.core.storage.MessageSyncRef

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
    if (!coversWindow() || headers.isEmpty()) return emptyList()
    val fetched = headers.mapTo(hashSetOf()) { it.uid }
    val minUid = headers.minOf { it.uid }
    val minDate = headers.minOf { it.dateUtc }
    return local.filter { row ->
        // A Graph page can end in the middle of a group with identical timestamps.
        row.uid !in fetched && if (window == SyncWindow.GRAPH_PAGE) row.dateUtc > minDate else row.uid >= minUid
    }.map { it.id }
}
