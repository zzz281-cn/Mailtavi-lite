package com.zmail.feature.inbox

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class InboxRefreshTest {
    @Test fun duplicateRefreshIsIgnoredAndProgressResets() = runBlocking {
        val session = InboxRefresh()
        session.runOnce {
            session.update(50, 0)
            session.runOnce { fail("duplicate request") }
            session.update(50, 25)
            assertEquals(RefreshProgress(50, 25), session.progress.value)
        }
        assertNull(session.progress.value)
    }

    @Test fun cancellationAndFailureAllowRetry() = runBlocking {
        val session = InboxRefresh()
        for (error in listOf(CancellationException(), IllegalStateException())) {
            val failure = runCatching { session.runOnce { throw error } }
            assertSame(error, failure.exceptionOrNull())
            assertNull(session.progress.value)
        }
        var retried = false
        session.runOnce { retried = true }
        assertTrue(retried)
    }

    @Test fun refreshTracksTargetQueryAndClearsItAfterCompletion() = runBlocking {
        val session = InboxRefresh()
        val unified = InboxQuery.Unified(HomeTierFilter.ALL, P0QuickFilter.INBOX)
        val account = InboxQuery.Folder(7L, 3L, MailboxFilter.ALL)
        session.runOnce(unified) {
            assertEquals(unified, session.progress.value?.query)
            session.update(10, 4)
            assertEquals(RefreshProgress(total = 10, done = 4, query = unified), session.progress.value)
            session.runOnce(account) { fail("concurrent refresh for another scope must be ignored") }
            assertEquals(unified, session.progress.value?.query)
        }
        assertNull(session.progress.value)
    }
}
