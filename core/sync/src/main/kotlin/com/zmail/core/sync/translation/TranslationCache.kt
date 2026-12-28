package com.zmail.core.sync.translation

import com.zmail.core.model.TranslationEngine
import com.zmail.core.model.TranslationResult
import java.util.LinkedHashMap

/**
 * Bounded in-memory LRU translation cache.
 * Strictly isolated by messageId, contentHash, sourceLanguage, targetLanguage, engine, and configFingerprint.
 * Plaintext translations are never written to disk.
 */
class TranslationCache(
    private val maxEntries: Int = 48,
    private val maxChars: Int = 400_000
) {
    data class Key(
        val messageId: Long,
        val contentHash: String,
        val sourceLanguage: String,
        val targetLanguage: String,
        val engine: TranslationEngine,
        val configFingerprint: String
    )

    private val lock = Any()
    private val map = LinkedHashMap<Key, TranslationResult>(16, 0.75f, true)
    private var totalChars: Int = 0

    private fun TranslationResult.charCount(): Int {
        var c = translatedSubject?.length ?: 0
        for (p in paragraphs) {
            c += p.original.length + p.translated.length
        }
        return c
    }

    fun get(key: Key): TranslationResult? = synchronized(lock) {
        map[key]?.copy(fromCache = true)
    }

    fun put(key: Key, value: TranslationResult) = synchronized(lock) {
        val prev = map.remove(key)
        if (prev != null) {
            totalChars -= prev.charCount()
        }
        val entrySize = value.charCount()
        if (entrySize > maxChars) {
            // Do not evict everything for a single giant email.
            return@synchronized
        }
        map[key] = value.copy(fromCache = false)
        totalChars += entrySize

        val iter = map.entries.iterator()
        while (iter.hasNext() && (map.size > maxEntries || totalChars > maxChars)) {
            val eldest = iter.next()
            totalChars -= eldest.value.charCount()
            iter.remove()
        }
        if (totalChars < 0) totalChars = 0
    }

    fun clear() = synchronized(lock) {
        map.clear()
        totalChars = 0
    }

    fun stats(): CacheStats = synchronized(lock) {
        CacheStats(entryCount = map.size, totalChars = totalChars)
    }

    data class CacheStats(
        val entryCount: Int,
        val totalChars: Int
    )
}
