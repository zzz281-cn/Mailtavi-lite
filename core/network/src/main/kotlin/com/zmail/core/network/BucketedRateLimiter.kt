package com.zmail.core.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class RateLimitBucketKey(
    val proxyIdentity: String,
    val targetHost: String
)

/**
 * Admit requests in arrival order among buckets with capacity. A saturated host must not
 * reserve global slots while it waits. Changing preferences leaves live leases intact.
 */
class BucketedRateLimiter(
    maxGlobalConcurrency: Int = 10,
    maxPerBucketConcurrency: Int = 3
) {
    private class Request(val key: RateLimitBucketKey) {
        val ready = CompletableDeferred<Unit>()
        var admitted = false
    }

    private val lock = Any()
    private val waiting = LinkedHashSet<Request>()
    private val active = mutableMapOf<RateLimitBucketKey, Int>()
    private val cooldownUntilMs = mutableMapOf<RateLimitBucketKey, Long>()
    private var inUse = 0

    @Volatile
    var maxGlobalConcurrency = maxGlobalConcurrency.coerceAtLeast(1)
        set(value) {
            field = value.coerceAtLeast(1)
            dispatch()
        }

    @Volatile
    var maxPerBucketConcurrency = maxPerBucketConcurrency.coerceAtLeast(1)
        set(value) {
            field = value.coerceAtLeast(1)
            dispatch()
        }

    suspend fun <T> withPermit(
        proxyIdentity: String,
        targetHost: String,
        block: suspend () -> T
    ): T {
        val key = RateLimitBucketKey(proxyIdentity, targetHost.lowercase())
        val request = Request(key)
        synchronized(lock) {
            checkCooldown(key)
            waiting.add(request)
        }
        try {
            dispatch()
            request.ready.await()
            currentCoroutineContext().ensureActive()
            // A peer can receive a 429 while this call is still queued.
            synchronized(lock) { checkCooldown(key) }
            return block()
        } finally {
            synchronized(lock) {
                if (request.admitted) {
                    inUse--
                    val remaining = active.getValue(key) - 1
                    if (remaining == 0) active.remove(key) else active[key] = remaining
                } else {
                    waiting.remove(request)
                }
            }
            dispatch()
        }
    }

    private fun dispatch() {
        val admitted = synchronized(lock) {
            if (waiting.isEmpty() || inUse >= maxGlobalConcurrency) return
            val ready = mutableListOf<Request>()
            val iterator = waiting.iterator()
            while (iterator.hasNext() && inUse < maxGlobalConcurrency) {
                val request = iterator.next()
                val count = active[request.key] ?: 0
                if (count >= maxPerBucketConcurrency) continue
                iterator.remove()
                active[request.key] = count + 1
                inUse++
                request.admitted = true
                ready.add(request)
            }
            ready
        }
        // Never resume a coroutine while holding the scheduler lock.
        admitted.forEach { it.ready.complete(Unit) }
    }

    private fun checkCooldown(key: RateLimitBucketKey) {
        val deadline = cooldownUntilMs[key] ?: return
        val remaining = deadline - nowMs()
        if (remaining > 0L) throw RateLimitCooldownException(key, remaining)
        cooldownUntilMs.remove(key)
    }

    private fun nowMs() = System.nanoTime() / 1_000_000L

    fun recordCooldown(proxyIdentity: String, targetHost: String, durationMs: Long) {
        val key = RateLimitBucketKey(proxyIdentity, targetHost.lowercase())
        synchronized(lock) {
            val now = nowMs()
            cooldownUntilMs.entries.removeAll { it.value <= now }
            val deadline = now + durationMs.coerceAtLeast(0L)
            cooldownUntilMs[key] = maxOf(cooldownUntilMs[key] ?: now, deadline)
        }
    }

    fun clearCooldown(proxyIdentity: String, targetHost: String) {
        synchronized(lock) {
            cooldownUntilMs.remove(RateLimitBucketKey(proxyIdentity, targetHost.lowercase()))
        }
    }
}

class RateLimitCooldownException(
    val bucketKey: RateLimitBucketKey,
    val remainingMs: Long
) : RuntimeException("通道冷却中 (${bucketKey.targetHost})，请 ${(remainingMs - 1) / 1000 + 1}s 后重试")
