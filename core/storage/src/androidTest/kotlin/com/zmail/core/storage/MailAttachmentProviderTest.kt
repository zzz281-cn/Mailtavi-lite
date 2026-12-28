package com.zmail.core.storage

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MailAttachmentProviderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val blobs = BlobStore(BlobStore.directory(context.filesDir))

    @Test fun opensOnlyTheOriginalFileReadOnlyAndHandlesConcurrentEviction() {
        val bytes = "回执📬".encodeToByteArray()
        val key = blobs.write(bytes, "att")
        val name = "回执 1.txt"
        try {
            val intent = requireNotNull(MailAttachmentProvider.viewIntent(context, key, name, "Text/Plain; charset=UTF-8"))
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
            val uri = requireNotNull(intent.data)
            assertEquals(uri, intent.clipData!!.getItemAt(0).uri)
            assertEquals("text/plain", resolver.getType(uri))
            val info = context.packageManager.resolveContentProvider(uri.authority!!, 0)!!
            assertFalse(info.exported)
            assertTrue(info.grantUriPermissions)
            val projection = arrayOf(OpenableColumns.SIZE, "unknown", OpenableColumns.DISPLAY_NAME)
            resolver.query(uri, projection, null, null, null)!!.use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(2, cursor.columnCount)
                assertEquals(bytes.size.toLong(), cursor.getLong(0))
                assertEquals(name, cursor.getString(1))
            }
            for (mode in listOf("w", "rw", "wa", "rwt")) {
                assertTrue(runCatching { resolver.openFileDescriptor(uri, mode)?.close() }.isFailure)
            }
            val input = requireNotNull(resolver.openInputStream(uri))
            blobs.delete(key)
            // An already opened descriptor remains readable, but no new one may be opened.
            assertArrayEquals(bytes, input.use { it.readBytes() })
            assertTrue(runCatching { resolver.openInputStream(uri)?.close() }.exceptionOrNull() is FileNotFoundException)
            assertNull(MailAttachmentProvider.viewIntent(context, key, name, "text/plain"))
            assertFalse(File(context.cacheDir, "shared_attachments").exists())
        } finally { blobs.delete(key) }
    }

    @Test fun bodyInlineAndUnsentMailAreNeverShareable() {
        for (prefix in listOf("txt", "html", "cid", "draft_att", "outbox_smtp", "outbox_graph")) {
            val key = blobs.write(byteArrayOf(1, 2, 3), prefix)
            try {
                assertNull(MailAttachmentProvider.viewIntent(context, key, "mail.txt", "text/plain"))
                val uri = Uri.parse("content://${context.packageName}.mailattachment/$key/mail.txt")
                assertTrue(runCatching { resolver.openInputStream(uri)?.close() }.isFailure)
            } finally { blobs.delete(key) }
        }
        assertNull(MailAttachmentProvider.viewIntent(context, "../unsafe", "text", "text/plain"))
    }

    @Test fun emptyAttachmentCanBeReadAndSavedWithoutASecondCacheFile() {
        val key = blobs.write(byteArrayOf(), "att")
        try {
            val intent = MailAttachmentProvider.viewIntent(context, key, "empty.bin", "bad\nvalue")!!
            assertEquals("application/octet-stream", intent.type)
            resolver.openInputStream(intent.data!!)!!.use { assertEquals(-1, it.read()) }
            val bytes = ByteArrayOutputStream()
            assertTrue(blobs.copyTo(key) { bytes })
            assertEquals(0, bytes.size())
            assertFalse(blobs.copyTo(key) { null })
        } finally { blobs.delete(key) }
        assertFalse(blobs.copyTo(key) { error("missing files must not open a destination") })
    }

    @Test fun legacyViewerCleanupLeavesOtherCacheEntriesUntouched() {
        val cache = File(context.cacheDir, "old-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val legacy = File(cache, "shared_attachments/41/test.txt").apply {
                parentFile!!.mkdirs()
                writeText("old")
            }
            val unrelated = File(cache, "updates/example.apk").apply {
                parentFile!!.mkdirs()
                writeText("keep")
            }
            MailAttachmentProvider.removeLegacyCopies(cache)
            MailAttachmentProvider.removeLegacyCopies(cache)
            assertFalse(legacy.exists())
            assertEquals("keep", unrelated.readText())
        } finally { cache.deleteRecursively() }
    }
}
