package com.zmail.core.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Keep a bounded number of workers busy without waiting for the slowest member of a batch. */
internal suspend fun <T> runRefreshQueue(items: List<T>, limit: Int, process: suspend (T) -> Unit) {
    val next = AtomicInteger()
    coroutineScope {
        List(minOf(items.size, limit.coerceAtLeast(1))) {
            async {
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val index = next.getAndIncrement()
                    if (index >= items.size) break
                    process(items[index])
                }
            }
        }.awaitAll()
    }
}

/** Only share in-flight work. Cancelling a waiter never cancels the owner. */
internal class SharedRefresh<K : Any, V> {
    private val pending = ConcurrentHashMap<K, CompletableDeferred<V>>()

    suspend fun run(key: K, load: suspend () -> V): V {
        while (true) {
            currentCoroutineContext().ensureActive()
            val mine = CompletableDeferred<V>()
            val existing = pending.putIfAbsent(key, mine)
            if (existing != null) {
                try {
                    return existing.await()
                } catch (cancel: CancellationException) {
                    // An active caller takes over if the original owner went away.
                    currentCoroutineContext().ensureActive()
                    pending.remove(key, existing)
                    continue
                }
            }
            try {
                val result = load()
                mine.complete(result)
                return result
            } catch (error: Throwable) {
                mine.completeExceptionally(error)
                throw error
            } finally {
                pending.remove(key, mine)
            }
        }
    }
}
