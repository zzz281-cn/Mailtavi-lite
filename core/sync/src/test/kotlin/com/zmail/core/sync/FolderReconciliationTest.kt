package com.zmail.core.sync

import com.zmail.core.model.FolderSyncOutcome
import com.zmail.core.model.MessageHeader
import com.zmail.core.model.SyncWindow
import com.zmail.core.storage.FolderEntity
import com.zmail.core.storage.MessageSyncRef
import org.junit.Assert.*
import org.junit.Test

class FolderReconciliationTest {
    @Test fun frequentPollsDoNotPostponeFolderDiscoveryForever() {
        val day = 86_400_000L
        assertTrue(shouldDiscoverFolders(0, 1000))
        assertFalse(shouldDiscoverFolders(day + 10, day + 20))
        assertTrue(shouldDiscoverFolders(day - 10, day + 10))
        assertTrue(shouldDiscoverFolders(day + 100, day))
    }

    @Test fun previewFetchUsesActualSyncProtocol() {
        assertTrue(result(SyncWindow.IMAP_FULL).hasImapUids())
        assertTrue(result(SyncWindow.IMAP_INCREMENTAL).hasImapUids())
        assertFalse(result(SyncWindow.GRAPH_PAGE).hasImapUids())
        assertFalse(result(SyncWindow.STATUS_ONLY).hasImapUids())
    }

    private val folder = FolderEntity(accountId = 1, remoteName = "INBOX", displayName = "Inbox")
    private fun result(window: SyncWindow) = FolderSyncOutcome(
        window, "INBOX", 9, 102, 3, 1,
        listOf(MessageHeader(100, 9, null, null, null, "a@b.com", "", emptyList(), emptyList(),
            "delayed", 10, 42, false, false, false))
    )
    private val local = listOf(
        MessageSyncRef(1, 99, 20), MessageSyncRef(2, 100, 10),
        MessageSyncRef(3, 101, 5), MessageSyncRef(4, 98, 10)
    )

    @Test fun delayedMailOnImapFallbackNeverEvictsNewerLocalMail() {
        val incremental = result(SyncWindow.IMAP_INCREMENTAL)
        assertTrue(incremental.vanishedIds(local).isEmpty())
        assertFalse(incremental.copy(headers = emptyList(), totalCount = 0).coversWindow())
        assertFalse(result(SyncWindow.STATUS_ONLY).coversWindow())
    }

    @Test fun imapUsesUidEvenWhenDatesAreOutOfOrder() {
        assertEquals(listOf(3L), result(SyncWindow.IMAP_FULL).vanishedIds(local))
    }

    @Test fun graphPreservesTiesAtPageBoundaryAndResetsImapClock() {
        val page = result(SyncWindow.GRAPH_PAGE)
        assertEquals(listOf(1L), page.vanishedIds(local))
        assertEquals(0L, folder.copy(lastFullSyncAt = 1).afterSync(page, 2).lastFullSyncAt)
    }

    @Test fun onlyVerifiedCompleteFoldersCanRemoveRowsBeforeTheWindow() {
        for (window in listOf(SyncWindow.IMAP_FULL, SyncWindow.GRAPH_PAGE)) {
            val partial = result(window)
            val complete = partial.copy(coversEntireFolder = true, totalCount = 1)
            assertEquals(listOf(1L, 3L, 4L), complete.vanishedIds(local))
            assertTrue(runCatching { complete.copy(totalCount = 2).vanishedIds(local) }.isFailure)
            assertTrue(partial.copy(headers = emptyList()).vanishedIds(local).isEmpty())
        }
    }

    @Test fun frequentPollsDoNotMoveFullSyncDeadline() {
        var state = folder.afterSync(result(SyncWindow.IMAP_FULL), 1000)
        for (minute in 1..10) {
            val mode = if (minute % 2 == 0) SyncWindow.STATUS_ONLY else SyncWindow.IMAP_INCREMENTAL
            state = state.afterSync(result(mode), 1000 + minute * 60000L)
            assertEquals(1000L, state.lastFullSyncAt)
        }
        assertEquals(601000L, state.lastSyncAt)
        assertEquals(601001L, state.afterSync(result(SyncWindow.IMAP_FULL), 601001).lastFullSyncAt)
    }
}
