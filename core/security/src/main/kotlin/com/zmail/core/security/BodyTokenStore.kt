package com.zmail.core.security

import java.security.SecureRandom
import java.util.LinkedHashMap

data class BodyResourceBinding(
    val token: String,
    val messageId: Long,
    val htmlBytes: ByteArray,
    val allowedLinks: List<String>,
    val cidResources: Map<String, Pair<String, ByteArray>>,
    val remoteImageUrls: List<String>,
    val createdAtMs: Long = System.currentTimeMillis()
)

/**
 * Bounded, expiring capability-token registry for isolated email WebView serving.
 * No email HTML or attachment bytes ever cross a JS bridge or JSON IPC.
 */
class BodyTokenStore(
    private val maxEntries: Int = 64,
    private val ttlMs: Long = 30 * 60 * 1000L
) {
    private val random = SecureRandom()
    private val lock = Any()
    private val entries = object : LinkedHashMap<String, BodyResourceBinding>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, BodyResourceBinding>): Boolean =
            size > maxEntries
    }

    fun generateToken(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun put(binding: BodyResourceBinding) {
        synchronized(lock) {
            pruneExpiredLocked()
            entries[binding.token] = binding
        }
    }

    fun get(token: String): BodyResourceBinding? {
        synchronized(lock) {
            val binding = entries[token] ?: return null
            if (System.currentTimeMillis() - binding.createdAtMs > ttlMs) {
                entries.remove(token)
                return null
            }
            return binding
        }
    }

    fun resolveLink(token: String, index: Int): String? {
        val binding = get(token) ?: return null
        return binding.allowedLinks.getOrNull(index)
    }

    fun remove(token: String) {
        synchronized(lock) {
            entries.remove(token)
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
        }
    }

    private fun pruneExpiredLocked() {
        val now = System.currentTimeMillis()
        val iter = entries.entries.iterator()
        while (iter.hasNext()) {
            val e = iter.next()
            if (now - e.value.createdAtMs > ttlMs) {
                iter.remove()
            }
        }
    }
}
