package com.zmail.core.storage

import com.zmail.core.model.mailPreview
import com.zmail.core.model.readTextPrefix
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BlobCommitTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun failureAtEitherStageLeavesNoFiles() = runTest {
        val store = BlobStore(temp.root)
        val file = BlobWrite(byteArrayOf(1, 2), "draft_att")
        assertTrue(runCatching { store.saveBatch(listOf(file)) { error("database failure") } }.isFailure)
        assertTrue(runCatching {
            store.saveBatch(listOf(file, BlobWrite(byteArrayOf(2), "../invalid"))) { fail("bad prefix") }
        }.isFailure)
        assertTrue(temp.root.listFiles()!!.isEmpty())
    }

    @Test fun accountingTracksCommitRollbackDeletionAndStagedWrites() = runBlocking {
        val store = BlobStore(temp.root)
        val file = BlobWrite("txt") { out ->
            out.write(ByteArray(18_000))
            out.flush()
            assertEquals(0L, store.totalBytes())
        }
        val key = store.saveBatch(listOf(file)) { it.single() }
        assertNull(store.inventoryIfOverQuota(18_000L))
        assertEquals(key, store.inventoryIfOverQuota(17_999L)!!.single().key)
        assertTrue(runCatching {
            store.saveBatch(listOf(BlobWrite(ByteArray(8), "att"))) { error("rollback") }
        }.isFailure)
        assertNull(store.inventoryIfOverQuota(18_000L))
        val other = store.write(ByteArray(100), "att")
        assertEquals(2, store.inventoryIfOverQuota(18_000L)!!.size)
        store.delete(other)
        store.delete(other)
        assertNotNull(store.inventoryIfOverQuota(17_999L))
        store.delete(key)
        assertNull(store.inventoryIfOverQuota(0))
    }

    @Test fun textStreamsRoundTripUtf8AndHandleEviction() = runTest {
        val store = BlobStore(temp.root)
        val body = "  回复📬\r\n".repeat(25_000)
        val key = store.saveBatch(listOf(BlobWrite(body, "txt"))) { it.single() }
        assertEquals(body, store.read(key)?.decodeToString())
        assertEquals(body.encodeToByteArray().size.toLong(), store.totalBytes())
        assertEquals("回复📬", store.withTextReader(key) { mailPreview(it, 4) })
        assertEquals(body.take(4000), store.withTextReader(key) { it.readTextPrefix(4000) })
        store.delete(key)
        assertNull(store.withTextReader(key) { it.read() })
        assertNull(store.withTextReader("../escape") { it.read() })
    }

    @Test fun evictionWaitsUntilNewKeysAreProtected() = runBlocking {
        val store = BlobStore(temp.root)
        val staged = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val protected = mutableSetOf<String>()
        val commit = launch {
            store.saveBatch(listOf(BlobWrite(byteArrayOf(1, 2), "draft_att"))) {
                staged.complete(Unit)
                release.await()
                protected.addAll(it)
            }
        }
        staged.await()
        val clear = async(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            store.withExclusiveAccess { store.deleteUnprotected(protected) }
        }
        assertFalse(clear.isCompleted)
        release.complete(Unit)
        commit.join()
        assertEquals(0L, clear.await())
        assertArrayEquals(byteArrayOf(1, 2), store.read(protected.single()))
    }
}
