package com.zmail.core.storage

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zmail.core.model.OutboxState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression tests for Room v8 OutboxDao backoff scheduling and atomic conditional guards.
 */
@RunWith(AndroidJUnit4::class)
class OutboxDaoBackoffTest {
    @Test
    fun dueQueuedStrictlyRespectsBackoffAndAtomicTransitionsPreventDuplicates() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ZmailDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.outboxDao()
            val t0 = 1_000_000L

            val futureId = dao.insert(
                OutboxQueueEntity(
                    accountId = 1L,
                    idempotencyKey = "k-future",
                    mimeBlobKey = "b-future",
                    state = OutboxState.QUEUED.name,
                    retryCount = 1,
                    nextRetryAt = t0 + 15_000L,
                    lastError = "451 temporary",
                    subject = "BackedOff",
                    createdAt = t0 - 1_000L,
                    updatedAt = t0
                )
            )
            val dueNowId = dao.insert(
                OutboxQueueEntity(
                    accountId = 1L,
                    idempotencyKey = "k-now",
                    mimeBlobKey = "b-now",
                    state = OutboxState.QUEUED.name,
                    retryCount = 0,
                    nextRetryAt = 0L,
                    subject = "Immediate",
                    createdAt = t0,
                    updatedAt = t0
                )
            )
            val acceptedId = dao.insert(
                OutboxQueueEntity(
                    accountId = 1L,
                    idempotencyKey = "k-acc",
                    mimeBlobKey = "b-acc",
                    state = OutboxState.ACCEPTED.name,
                    subject = "AlreadySent",
                    createdAt = t0 - 2_000L,
                    updatedAt = t0
                )
            )
            val unknownId = dao.insert(
                OutboxQueueEntity(
                    accountId = 1L,
                    idempotencyKey = "k-unk",
                    mimeBlobKey = "b-unk",
                    state = OutboxState.UNKNOWN.name,
                    subject = "UnknownDelivery",
                    createdAt = t0 - 3_000L,
                    updatedAt = t0
                )
            )
            val failedId = dao.insert(
                OutboxQueueEntity(
                    accountId = 1L,
                    idempotencyKey = "k-fail",
                    mimeBlobKey = "b-fail",
                    state = OutboxState.FAILED.name,
                    subject = "HardFail",
                    createdAt = t0 - 4_000L,
                    updatedAt = t0
                )
            )

            // 1. Only dueNowId is eligible at t0; futureId must NOT be returned even though created earlier!
            assertEquals(listOf(dueNowId), dao.getDueQueued(t0).map { it.id })
            assertEquals(1, dao.countDueQueued(t0))

            // 2. Claiming futureId before its deadline MUST return 0.
            assertEquals(0, dao.claimForSending(futureId, t0 + 14_999L))

            // 3. Atomic double-claim on dueNowId: first succeeds, second returns 0!
            assertEquals(1, dao.claimForSending(dueNowId, t0))
            assertEquals(0, dao.claimForSending(dueNowId, t0))

            // 4. Cannot delete SENDING or QUEUED items atomically.
            assertEquals(0, dao.deleteIfResolvable(dueNowId))
            assertEquals(0, dao.deleteIfResolvable(futureId))

            // 5. Cannot manually requeue ACCEPTED, SENDING, or QUEUED; UNKNOWN only when explicitly allowed.
            assertEquals(0, dao.requeueManuallyFromAllowedState(acceptedId, listOf(OutboxState.FAILED.name), t0))
            assertEquals(0, dao.requeueManuallyFromAllowedState(acceptedId, listOf(OutboxState.UNKNOWN.name), t0))
            assertEquals(0, dao.requeueManuallyFromAllowedState(dueNowId, listOf(OutboxState.FAILED.name), t0))
            assertEquals(0, dao.requeueManuallyFromAllowedState(futureId, listOf(OutboxState.FAILED.name), t0))
            assertEquals(0, dao.requeueManuallyFromAllowedState(unknownId, listOf(OutboxState.FAILED.name), t0))
            assertEquals(1, dao.requeueManuallyFromAllowedState(failedId, listOf(OutboxState.FAILED.name), t0))
            // Second tap on failedId is rejected (already QUEUED).
            assertEquals(0, dao.requeueManuallyFromAllowedState(failedId, listOf(OutboxState.FAILED.name), t0))

            // 6. getNextQueuedTime returns 0L (failedId requeued immediately) before futureId.
            assertEquals(0L, dao.getNextQueuedTime())

            // 7. Once immediate items are claimed, getNextQueuedTime returns futureId's exact deadline.
            assertEquals(1, dao.claimForSending(failedId, t0))
            assertEquals(t0 + 15_000L, dao.getNextQueuedTime())

            // 8. At exact deadline t0 + 15_000L, futureId becomes eligible and claimable!
            assertEquals(listOf(futureId), dao.getDueQueued(t0 + 15_000L).map { it.id })
            assertEquals(1, dao.claimForSending(futureId, t0 + 15_000L))
            assertNull(dao.getNextQueuedTime())

            // 9. Resolvable delete works for UNKNOWN and ACCEPTED, refuses SENDING.
            assertEquals(1, dao.deleteIfResolvable(unknownId))
            assertEquals(1, dao.deleteIfResolvable(acceptedId))
            assertEquals(0, dao.deleteIfResolvable(futureId))
            assertTrue(dao.getById(futureId)?.state == OutboxState.SENDING.name)
        } finally {
            db.close()
        }
    }
}
