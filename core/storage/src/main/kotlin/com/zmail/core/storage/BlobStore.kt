package com.zmail.core.storage

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.util.UUID

class BlobWrite(val prefix: String, val writeTo: (OutputStream) -> Unit) {
    constructor(bytes: ByteArray, prefix: String) : this(prefix, { it.write(bytes) })

    // Encode directly to the staging file without another whole-body byte array.
    constructor(text: String, prefix: String) : this(prefix, { out ->
        val writer = out.writer(Charsets.UTF_8)
        writer.write(text)
        writer.flush()
    })
}

data class BlobEntry(val key: String, val bytes: Long, val lastUse: Long)

/**
 * File-backed blob storage under app private directory (`filesDir/blobs`).
 * Keeps large email HTML, raw text, and attachments out of SQLite to prevent WAL bloat and lock contention.
 */
class BlobStore(private val rootDir: File) {
    private val mutation = Mutex()
    // All permanent files live in this private directory and are created by rename.
    // Track those changes so a reader under quota does not stat every cached file.
    private val accounting = Any()
    private var knownBytes: Long? = null
    private val staging = mutableSetOf<String>()

    init {
        if (!rootDir.isDirectory && !rootDir.mkdirs() && !rootDir.isDirectory) {
            throw IOException("无法创建邮件缓存目录")
        }
    }

    /** Serialize eviction snapshots with the short file-to-Room commit window, never with network IO. */
    suspend fun <T> withExclusiveAccess(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        mutation.withLock { block() }
    }

    /**
     * Persist the new keys in one DB transaction. The caller must only do the commit in [persist].
     * Roll back staged files on failure, but never delete files after a successful commit.
     */
    suspend fun <T> saveBatch(files: List<BlobWrite>, persist: suspend (List<String>) -> T): T =
        withExclusiveAccess {
            val keys = ArrayList<String>(files.size)
            try {
                for (file in files) {
                    currentCoroutineContext().ensureActive()
                    keys += write(file)
                }
                currentCoroutineContext().ensureActive()
                withContext(NonCancellable) { persist(keys) }
            } catch (error: Throwable) {
                keys.forEach(::delete)
                throw error
            }
        }

    fun write(bytes: ByteArray, prefix: String = "blob"): String = write(BlobWrite(bytes, prefix))

    private fun write(file: BlobWrite): String {
        val prefix = file.prefix
        require(prefix.matches(SAFE_PREFIX)) { "无效缓存类型" }
        val key = "${prefix}_${UUID.randomUUID()}"
        val temporary = File(rootDir, "$key.part")
        synchronized(accounting) { staging.add(temporary.name) }
        try {
            temporary.outputStream().use { out ->
                val buffer = out.buffered()
                file.writeTo(buffer)
                buffer.flush()
                // These two types may be the only copy of a user's unsent message.
                if (prefix == "draft_att" || prefix.startsWith("outbox_")) out.fd.sync()
            }
            val length = temporary.length()
            synchronized(accounting) {
                if (!temporary.renameTo(File(rootDir, key))) throw IOException("邮件缓存写入失败")
                knownBytes = knownBytes?.plus(length)
            }
            return key
        } finally {
            temporary.delete()
            synchronized(accounting) { staging.remove(temporary.name) }
        }
    }

    fun read(key: String?): ByteArray? = readFile(key) { it.readBytes() }

    /**
     * Reads at most [headChars] + [tailChars] UTF-8 characters from a blob without loading
     * multi-megabyte cached emails entirely into memory.
     */
    fun readHeadAndTailText(key: String?, headChars: Int = 32_768, tailChars: Int = 32_768): String? =
        readFile(key) { file ->
            val maxBytes = (headChars.toLong() + tailChars.toLong()) * 4L
            if (file.length() <= maxBytes) {
                return@readFile file.readText(Charsets.UTF_8)
            }
            val head = file.bufferedReader(Charsets.UTF_8).use { reader ->
                val buf = CharArray(headChars)
                var read = 0
                while (read < headChars) {
                    val n = reader.read(buf, read, headChars - read)
                    if (n <= 0) break
                    read += n
                }
                if (read > 0 && buf[read - 1].isHighSurrogate()) read--
                String(buf, 0, read)
            }
            val tailByteWindow = (tailChars.toLong() * 4L).coerceAtMost(file.length())
            val tailBytes = java.io.RandomAccessFile(file, "r").use { raf ->
                val start = (raf.length() - tailByteWindow).coerceAtLeast(0L)
                raf.seek(start)
                val out = ByteArray((raf.length() - start).toInt())
                raf.readFully(out)
                out
            }
            val tail = tailBytes.toString(Charsets.UTF_8).let {
                if (it.length > tailChars) it.substring(it.length - tailChars) else it
            }
            "$head\n\n$tail"
        }

    fun <T> withTextReader(key: String?, read: (BufferedReader) -> T): T? =
        readFile(key) { it.bufferedReader(Charsets.UTF_8).use(read) }

    fun copyTo(key: String, destination: () -> OutputStream?): Boolean = readFile(key) { file ->
        file.inputStream().use { input ->
            destination()?.use { input.copyTo(it) } != null
        }
    } ?: false

    private inline fun <T> readFile(key: String?, read: (File) -> T): T? {
        if (key.isNullOrBlank()) return null
        val file = safeFile(key) ?: return null
        if (!file.isFile) return null
        recordAccess(file)
        return try {
            read(file)
        } catch (e: FileNotFoundException) {
            // A cache eviction between the stat and the open is a cache miss.
            if (!file.exists()) null else throw e
        }
    }

    fun fileFor(key: String): File? = safeFile(key)?.takeIf { it.isFile }

    fun delete(key: String?) {
        if (key != null) deleteAndMeasure(key)
    }

    private fun deleteAndMeasure(key: String): Long? = synchronized(accounting) {
        if (key in staging) return@synchronized null
        val file = safeFile(key) ?: return@synchronized null
        val bytes = file.length()
        if (!file.isFile || !file.delete()) return@synchronized null
        knownBytes = knownBytes?.let { (it - bytes).coerceAtLeast(0L) }
        bytes
    }

    fun deleteKeys(keys: Collection<String>): Long = keys.sumOf { deleteAndMeasure(it) ?: 0L }

    /** Explicit measurements also reconcile stale files left behind by a previous process. */
    fun totalBytes(): Long = synchronized(accounting) {
        val files = rootDir.listFiles() ?: return@synchronized 0L
        files.sumOf { if (it.name !in staging && it.isFile) it.length() else 0L }.also { knownBytes = it }
    }

    /** Call under withExclusiveAccess, outside the database transaction. */
    fun inventoryIfOverQuota(maxBytes: Long): List<BlobEntry>? = synchronized(accounting) {
        if (knownBytes?.let { it <= maxBytes } == true) return@synchronized null
        val files = rootDir.listFiles() ?: return@synchronized null
        val entries = files.mapNotNull { file ->
            if (file.name !in staging && file.isFile) BlobEntry(file.name, file.length(), file.lastModified()) else null
        }
        val actual = entries.sumOf { it.bytes }
        knownBytes = actual
        entries.takeIf { actual > maxBytes }
    }

    fun deleteUnprotected(protectedKeys: Set<String>): Long {
        val files = rootDir.list() ?: return 0L
        return deleteKeys(files.filterNot { it in protectedKeys })
    }

    private fun safeFile(key: String): File? {
        if (key.isBlank() || key == "." || '/' in key || '\\' in key || ".." in key) return null
        return File(rootDir, key)
    }

    companion object {
        fun directory(filesDir: File): File = File(filesDir, "blobs")

        internal fun recordAccess(file: File) {
            val now = System.currentTimeMillis()
            if (now - file.lastModified() > LAST_MODIFIED_TOUCH_INTERVAL_MS) file.setLastModified(now)
        }

        private val SAFE_PREFIX = Regex("[A-Za-z0-9_-]{1,48}")
        private const val LAST_MODIFIED_TOUCH_INTERVAL_MS = 5L * 60L * 1000L
    }
}
