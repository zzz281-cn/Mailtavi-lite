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
}
