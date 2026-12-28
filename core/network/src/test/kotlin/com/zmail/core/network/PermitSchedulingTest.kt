package com.zmail.core.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class PermitSchedulingTest {
    @Test fun saturatedHostDoesNotBlockOtherHosts() = runTest {
        val limiter = BucketedRateLimiter(2, 1)
        val gate = CompletableDeferred<Unit>()
        val owner = launch(start = CoroutineStart.UNDISPATCHED) {
            limiter.withPermit("direct", "A") { gate.await() }
        }
        val queued = launch(start = CoroutineStart.UNDISPATCHED) {
            limiter.withPermit("direct", "a") { check(gate.isCompleted) }
        }
        assertFalse(queued.isCompleted)
        limiter.withPermit("direct", "b") { gate.complete(Unit) }
        owner.join()
        queued.join()
    }

    @Test fun shrinkingLimitsPreservesExistingActivityAndGrowthWakesWaiters() = runTest {
        val limiter = BucketedRateLimiter(2, 2)
        val owners = List(2) {
            launch(start = CoroutineStart.UNDISPATCHED) {
                limiter.withPermit("direct", "a") { CompletableDeferred<Unit>().await() }
            }
        }
        limiter.maxGlobalConcurrency = 1
        limiter.maxPerBucketConcurrency = 1
        val waiter = async(start = CoroutineStart.UNDISPATCHED) { limiter.withPermit("direct", "a") { 123 } }
        assertFalse(waiter.isCompleted)
        owners.first().cancelAndJoin()
        testScheduler.runCurrent()
        assertFalse(waiter.isCompleted)
        limiter.maxGlobalConcurrency = 2
        testScheduler.runCurrent()
        assertFalse(waiter.isCompleted)
        limiter.maxPerBucketConcurrency = 2
        assertEquals(123, waiter.await())
        owners.last().cancelAndJoin()
    }

    @Test fun queuedRequestHonorsNewCooldownAndReturnsItsSlot() = runTest {
        val limiter = BucketedRateLimiter(1, 1)
        val gate = CompletableDeferred<Unit>()
        val owner = launch(start = CoroutineStart.UNDISPATCHED) {
            limiter.withPermit("direct", "a") { gate.await() }
        }
        val queued = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { limiter.withPermit("direct", "A") { fail("blocked request ran") } }
        }
        limiter.recordCooldown("direct", "a", 30_000)
        gate.complete(Unit)
        owner.join()
        assertTrue(queued.await().exceptionOrNull() is RateLimitCooldownException)
        limiter.clearCooldown("direct", "a")
        assertEquals(1, limiter.withPermit("direct", "a") { 1 })
    }

    @Test fun cancellationBeforeAndAfterGrantDoesNotLeakCapacity() = runTest {
        val limiter = BucketedRateLimiter(1, 1)
        val gate = CompletableDeferred<Unit>()
        val owner = launch(start = CoroutineStart.UNDISPATCHED) {
            limiter.withPermit("direct", "a") { gate.await() }
        }
        val waiters = List(2) {
            launch(start = CoroutineStart.UNDISPATCHED) {
                limiter.withPermit("direct", "a") { fail("cancelled request ran") }
            }
        }
        waiters.first().cancelAndJoin()
        limiter.maxGlobalConcurrency = 2
        limiter.maxPerBucketConcurrency = 2
        waiters.last().cancelAndJoin()
        limiter.withPermit("direct", "a") { gate.complete(Unit) }
        owner.join()
    }
}
