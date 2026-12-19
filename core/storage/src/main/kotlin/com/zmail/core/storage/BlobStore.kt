package com.zmail.core.storage

import java.io.File
import java.security.MessageDigest
import java.util.UUID

data class BlobEvictionResult(
    val freedBytes: Long,
    val evictedKeys: List<String>
)

/**
 * File-backed blob storage under app private directory (`filesDir/blobs`).
 * Keeps large email HTML, raw text, and attachments out of SQLite to prevent WAL bloat and lock contention.
 */
class BlobStore(private val rootDir: File) {
    init {
        if (!rootDir.exists()) rootDir.mkdirs()
    }

    fun write(bytes: ByteArray, prefix: String = "blob"): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hex = digest.take(12).joinToString("") { "%02x".format(it) }
        val key = "${prefix}_${hex}_${UUID.randomUUID().toString().take(8)}"
        val file = File(rootDir, key)
        file.writeBytes(bytes)
        return key
    }

    fun read(key: String?): ByteArray? {
        if (key.isNullOrBlank()) return null
        val file = safeFile(key) ?: return null
        if (!file.exists()) return null
        val now = System.currentTimeMillis()
        if (now - file.lastModified() > LAST_MODIFIED_TOUCH_INTERVAL_MS) {
            file.setLastModified(now)
        }
        return file.readBytes()
    }

    fun fileFor(key: String): File? = safeFile(key)?.takeIf { it.exists() }

    fun delete(key: String?) {
        if (key.isNullOrBlank()) return
        safeFile(key)?.delete()
    }

    fun totalBytes(): Long {
        if (!rootDir.exists()) return 0L
        return rootDir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L
    }

    /**
     * Evicts oldest unprotected blobs until total disk usage fits within `maxBytes`.
     */
    fun enforceQuota(maxBytes: Long, protectedKeys: Set<String>): Long =
        enforceQuotaWithKeys(maxBytes, protectedKeys).freedBytes

    fun enforceQuotaWithKeys(maxBytes: Long, protectedKeys: Set<String>): BlobEvictionResult {
        val files = rootDir.listFiles()?.filter { it.isFile } ?: return BlobEvictionResult(0L, emptyList())
        var currentSize = files.sumOf { it.length() }
        if (currentSize <= maxBytes) return BlobEvictionResult(0L, emptyList())

        var evicted = 0L
        val evictedKeys = mutableListOf<String>()
        val candidates = files
            .filter { it.name !in protectedKeys }
            .sortedBy { it.lastModified() }

        for (file in candidates) {
            if (currentSize <= maxBytes) break
            val len = file.length()
            if (file.delete()) {
                currentSize -= len
                evicted += len
                evictedKeys += file.name
            }
        }
        return BlobEvictionResult(evicted, evictedKeys)
    }

    fun deleteUnprotected(protectedKeys: Set<String>): Long {
        val files = rootDir.listFiles()?.filter { it.isFile } ?: return 0L
        var evicted = 0L
        for (file in files) {
            if (file.name !in protectedKeys) {
                val len = file.length()
                if (file.delete()) evicted += len
            }
        }
        return evicted
    }

    private fun safeFile(key: String): File? {
        if ('/' in key || '\\' in key || ".." in key) return null
        return File(rootDir, key)
    }

    companion object {
        private const val LAST_MODIFIED_TOUCH_INTERVAL_MS = 5L * 60L * 1000L
    }
}
