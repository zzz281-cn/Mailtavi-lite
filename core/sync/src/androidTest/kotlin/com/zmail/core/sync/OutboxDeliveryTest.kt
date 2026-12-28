package com.zmail.core.sync

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zmail.core.model.SendOutcome
import com.zmail.core.storage.OutboxQueueEntity
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class OutboxDeliveryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, ZmailDatabase::class.java).build()
    private val dao = db.outboxDao()
    private val delivery = OutboxDelivery(dao) { 10_000L }

    private suspend fun queued(): OutboxQueueEntity {
        val item = OutboxQueueEntity(accountId = 1, idempotencyKey = "test", mimeBlobKey = "test",
            state = "QUEUED", createdAt = 100)
        return item.copy(id = dao.insert(item))
    }

    @After fun close() = db.close()

    @Test fun cancellationBeforeAndAfterTransportHaveDifferentRecoveryRules() = runBlocking {
        for (started in listOf(false, true)) {
            val item = queued()
            val gate = CompletableDeferred<Unit>()
            val worker = launch {
                delivery.deliver(item) { markDispatch ->
                    if (started) markDispatch()
                    gate.complete(Unit)
                    awaitCancellation()
                }
            }
            withTimeout(5000) { gate.await() }
            worker.cancelAndJoin()
            assertEquals(if (started) "UNKNOWN" else "QUEUED", dao.getById(item.id)!!.state)
            if (started) assertFalse(delivery.deliver(item) { error("must not retry") })
        }
    }

    @Test fun serverCooldownOverridesShorterLocalBackoff() = runBlocking {
        val item = queued()
        delivery.deliver(item) { SendOutcome.Failed("429", retryable = true, retryAfterMs = 120_000L) }
        assertEquals(130_000L, dao.getNextQueuedTime())
        assertTrue(dao.getDueQueued(129_999L).isEmpty())
        assertEquals(item.id, dao.getDueQueued(130_000L).single().id)
    }

    @Test fun onlyOneOfTwoRacingDrainsCanSend() = runBlocking {
        val item = queued()
        var sent = 0
        val results = List(2) {
            async {
                delivery.deliver(item) { dispatch ->
                    dispatch()
                    sent++
                    yield()
                    SendOutcome.Accepted("test")
                }
            }
        }.awaitAll()
        assertEquals(1, sent)
        assertEquals(1, results.count { it })
        assertEquals("ACCEPTED", dao.getById(item.id)!!.state)
    }

    @Test fun badPayloadDoesNotBlockSubsequentMailOrRetryAnAmbiguousDispatch() = runBlocking {
        val bad = queued()
        val uncertain = queued()
        val retry = queued()
        delivery.deliver(bad) { throw IOException("missing attachment") }
        delivery.deliver(uncertain) { mark -> mark(); throw IOException("connection lost") }
        delivery.deliver(retry) { SendOutcome.Failed("temporary refusal", retryable = true) }
        assertEquals("FAILED", dao.getById(bad.id)!!.state)
        assertEquals("UNKNOWN", dao.getById(uncertain.id)!!.state)
        assertEquals("QUEUED", dao.getById(retry.id)!!.state)
        assertEquals(25_000L, dao.getNextQueuedTime())
        assertTrue(dao.getDueQueued(24_999L).isEmpty())
    }
}
