package com.zmail.core.sync

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class RefreshSchedulerTest {
    @Test fun slowFirstMailboxDoesNotBlockRemaining49() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val finished = mutableListOf<Int>()
        var active = 0
        var peak = 0
        withTimeout(5000) {
            runRefreshQueue((1..50).toList(), 3) { id ->
                active++
                peak = maxOf(peak, active)
                if (id == 1) release.await() else yield()
                finished += id
                active--
                if (finished.size == 49) release.complete(Unit)
            }
        }
        assertEquals(3, peak)
        assertEquals(1, finished.last())
        assertEquals((1..50).toList(), finished.sorted())
    }

    @Test fun concurrentRequestsShareOnlyMatchingFolderAndDoNotCache() = runBlocking {
        val loader = SharedRefresh<Pair<Int, Int>, Int>()
        val key = 1 to 2
        val gate = CompletableDeferred<Unit>()
        val first = async(start = CoroutineStart.UNDISPATCHED) { loader.run(key) { gate.await(); 7 } }
        val second = async(start = CoroutineStart.UNDISPATCHED) { loader.run(key) { 8 } }
        assertEquals(9, loader.run(1 to 3) { 9 })
        gate.complete(Unit)
        assertEquals(7, first.await())
        assertEquals(7, second.await())
        assertEquals(10, loader.run(key) { 10 })
    }

    @Test fun ownerCancellationAllowsWaitingRefreshToTakeOver() = runBlocking {
        val loader = SharedRefresh<Int, Int>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) { loader.run(1) { awaitCancellation() } }
        val second = async(start = CoroutineStart.UNDISPATCHED) { loader.run(1) { 42 } }
        first.cancelAndJoin()
        assertEquals(42, withTimeout(5000) { second.await() })
    }

    @Test fun cancelledWaiterLeavesOwnerAlone() = runBlocking {
        val loader = SharedRefresh<Int, Int>()
        val gate = CompletableDeferred<Int>()
        val owner = async(start = CoroutineStart.UNDISPATCHED) { loader.run(1) { gate.await() } }
        val waiter = launch(start = CoroutineStart.UNDISPATCHED) { loader.run(1) { 0 } }
        waiter.cancelAndJoin()
        gate.complete(17)
        assertEquals(17, owner.await())
    }
}
