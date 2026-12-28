package com.zmail.core.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class MailboxLocksTest {
    @Test fun perMailboxOrderingSurvivesWaiterCancellation() = runTest {
        val locks = MailboxLocks()
        val gate = CompletableDeferred<Unit>()
        val owner = launch(start = CoroutineStart.UNDISPATCHED) {
            locks.withLock(1) { gate.await() }
        }
        val cancelled = launch(start = CoroutineStart.UNDISPATCHED) {
            locks.withLock(1) { fail("cancelled waiter ran") }
        }
        cancelled.cancelAndJoin()
        val next = launch(start = CoroutineStart.UNDISPATCHED) {
            locks.withLock(1) { assertTrue(gate.isCompleted) }
        }
        assertFalse(next.isCompleted)
        locks.withLock(2) { gate.complete(Unit) }
        owner.join()
        next.join()
        locks.withLock(1) { assertTrue(next.isCompleted) }
    }

    @Test fun firstThousandEmailsHaveIndependentNotifications() {
        val ids = (1L..1000L).map(::mailNotificationId)
        assertEquals(1000, ids.distinct().size)
        assertTrue(ids.all { it < 0 })
    }
}
