package com.zmail.core.network

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

data class RateLimitBucketKey(
    val proxyIdentity: String,
    val targetHost: String
)

/**
 * Enforces a bounded global connection pool and per-(proxy, targetHost) concurrency buckets
 * so hundreds/thousands of accounts never exhaust FDs or trigger IP rate limits.
 */
class BucketedRateLimiter(
    @Volatile var maxGlobalConcurrency: Int = 10,
    @Volatile var maxPerBucketConcurrency: Int = 3
) {
    private val globalLock = Mutex()
    @Volatile private var activeGlobalLimit: Int = maxGlobalConcurrency
    @Volatile private var activePerBucketLimit: Int = maxPerBucketConcurrency
    @Volatile private var globalSemaphore: Semaphore = Semaphore(maxGlobalConcurrency.coerceAtLeast(1))

    private val bucketSemaphores = ConcurrentHashMap<RateLimitBucketKey, Semaphore>()
    private val cooldownUntilMs = ConcurrentHashMap<RateLimitBucketKey, Long>()

    suspend fun <T> withPermit(
        proxyIdentity: String,
        targetHost: String,
        block: suspend () -> T
    ): T {
        val bucketKey = RateLimitBucketKey(proxyIdentity, targetHost.lowercase())
        val remainingCooldown = (cooldownUntilMs[bucketKey] ?: 0L) - System.currentTimeMillis()
        if (remainingCooldown > 0L) {
            throw RateLimitCooldownException(bucketKey, remainingCooldown)
        }

        val gSem = getOrRebuildGlobalSemaphore()
        val desiredBucket = maxPerBucketConcurrency.coerceAtLeast(1)
        if (desiredBucket != activePerBucketLimit) {
            synchronized(bucketSemaphores) {
                if (desiredBucket != activePerBucketLimit) {
                    activePerBucketLimit = desiredBucket
                    bucketSemaphores.clear()
                }
            }
        }
        val bSem = bucketSemaphores.computeIfAbsent(bucketKey) {
            Semaphore(desiredBucket)
        }

        return gSem.withPermit {
            bSem.withPermit {
                block()
            }
        }
    }

    fun recordCooldown(proxyIdentity: String, targetHost: String, durationMs: Long) {
        val bucketKey = RateLimitBucketKey(proxyIdentity, targetHost.lowercase())
        val targetUntil = System.currentTimeMillis() + durationMs.coerceAtLeast(0L)
        cooldownUntilMs.merge(bucketKey, targetUntil) { old, new -> maxOf(old, new) }
    }

    fun clearCooldown(proxyIdentity: String, targetHost: String) {
        cooldownUntilMs.remove(RateLimitBucketKey(proxyIdentity, targetHost.lowercase()))
    }

    private suspend fun getOrRebuildGlobalSemaphore(): Semaphore {
        val desired = maxGlobalConcurrency.coerceAtLeast(1)
        if (desired == activeGlobalLimit) return globalSemaphore
        return globalLock.withLock {
            if (desired != activeGlobalLimit) {
                activeGlobalLimit = desired
                globalSemaphore = Semaphore(desired)
            }
            globalSemaphore
        }
    }
}

class RateLimitCooldownException(
    val bucketKey: RateLimitBucketKey,
    val remainingMs: Long
) : RuntimeException("通道冷却中 (${bucketKey.targetHost})，请 ${remainingMs / 1000 + 1}s 后重试")
