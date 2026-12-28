package com.zmail.core.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class StorageUnitTest {
    @Test
    fun syncRetriesErrorsButSkipsDisabledAndExpiredAccounts() {
        assertEquals(setOf("ACTIVE", "ERROR"), SYNC_STATUSES.toSet())
    }

    @Test
    fun undoSendWindowDefaultsTo5AndNormalizesOptions() {
        assertEquals(5, ZmailSettingsSnapshot().undoSendWindowSeconds)
        assertEquals(0, ZmailSettingsSnapshot.normalizeUndoSendSeconds(0))
        assertEquals(5, ZmailSettingsSnapshot.normalizeUndoSendSeconds(5))
        assertEquals(10, ZmailSettingsSnapshot.normalizeUndoSendSeconds(10))
        assertEquals(30, ZmailSettingsSnapshot.normalizeUndoSendSeconds(30))
        assertEquals(5, ZmailSettingsSnapshot.normalizeUndoSendSeconds(-1))
        assertEquals(5, ZmailSettingsSnapshot.normalizeUndoSendSeconds(15))
        assertEquals(5, ZmailSettingsSnapshot.normalizeUndoSendSeconds(99))
    }

    @Test
    fun `cjk tokenizer creates overlapping bigrams and preserves ascii`() {
        val tokens = CjkFtsTokenizer.tokenizeForIndex("GitHub 安全验证码 482910")
        assertTrue("github" in tokens)
        assertTrue("安全" in tokens)
        assertTrue("全验" in tokens)
        assertTrue("验证" in tokens)
        assertTrue("证码" in tokens)
        assertTrue("482910" in tokens)

        val fts = CjkFtsTokenizer.buildFtsQuery("验证码 GitHub")
        assertEquals("\"验证*\" \"证码*\" \"github*\"", fts)
        assertNull(CjkFtsTokenizer.buildFtsQuery("码"))
        assertEquals("github 验证 证码 482910", CjkFtsTokenizer.tokenizeForIndex("GitHub验证码482910"))
    }

    @Test
    fun `blob store enforces quota while sparing protected keys`() {
        val dir = Files.createTempDirectory("zmail-blob-test").toFile()
        try {
            val store = BlobStore(dir)
            val kProtected = store.write(ByteArray(1000) { 1 }, "p0")
            val kOld = store.write(ByteArray(1000) { 2 }, "p2")
            val kNew = store.write(ByteArray(1000) { 3 }, "p1")
            val older = System.currentTimeMillis() - 60_000L
            assertTrue(store.fileFor(kProtected)!!.setLastModified(older - 60_000L))
            assertTrue(store.fileFor(kOld)!!.setLastModified(older))

            assertEquals(3000L, store.totalBytes())
            val files = requireNotNull(store.inventoryIfOverQuota(2000L))
            val plan = planEviction(files, emptyList(), setOf(kProtected), 2000L)
            assertEquals(listOf(kOld), plan.keys)
            assertEquals(1000L, store.deleteKeys(plan.keys))
            assertNull(store.inventoryIfOverQuota(2000L))
            assertTrue(store.fileFor(kProtected) != null)
            assertTrue(store.fileFor(kOld) == null)
            assertTrue(store.fileFor(kNew) != null)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `scale test tokenizes 10000 mixed subjects and evicts 500 blobs`() {
        val t0 = System.currentTimeMillis()
        var nonEmpty = 0
        for (i in 1..10_000) {
            val idx = CjkFtsTokenizer.tokenizeForIndex("GitHub 安全登录验证码 #$i", "user$i@outlook.com")
            if (idx.isNotEmpty()) nonEmpty++
        }
        val tokMs = System.currentTimeMillis() - t0
        assertEquals(10_000, nonEmpty)
        assertTrue("Tokenizing 10,000 subjects took ${tokMs}ms", tokMs < 3_000L)

        val dir = Files.createTempDirectory("zmail-blob-scale").toFile()
        try {
            val store = BlobStore(dir)
            val protected = mutableSetOf<String>()
            val payload = ByteArray(1024) { 7 }
            for (i in 1..500) {
                val key = store.write(payload, if (i <= 20) "p0" else "p2")
                if (i <= 20) protected += key
            }
            val quota = 100 * 1024L
            val files = requireNotNull(store.inventoryIfOverQuota(quota))
            val plan = planEviction(files, emptyList(), protected, quota)
            assertEquals(400 * 1024L, store.deleteKeys(plan.keys))
            assertEquals(quota, store.totalBytes())
            assertTrue(protected.all { store.fileFor(it) != null })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `app lock pin hasher verifies correct pin and rejects wrong pin`() {
        val (hash1, salt1) = AppLockPinHasher.hashPin("258019")
        val (hash2, salt2) = AppLockPinHasher.hashPin("258019")
        assertNotEquals(salt1, salt2)
        assertNotEquals(hash1, hash2)
        assertTrue(AppLockPinHasher.verifyPin("258019", hash1, salt1))
        assertTrue(AppLockPinHasher.verifyPin("258019", hash2, salt2))
        assertFalse(AppLockPinHasher.verifyPin("258018", hash1, salt1))
        assertFalse(AppLockPinHasher.verifyPin("258019", "", salt1))
        assertFalse(AppLockPinHasher.verifyPin("258019", hash1, ""))
        assertFalse(AppLockPinHasher.verifyPin("258019", "not-base64!!!", salt1))

        val (h4, s4) = AppLockPinHasher.hashPin("1234")
        assertTrue(AppLockPinHasher.verifyPin("1234", h4, s4))
        assertFalse(AppLockPinHasher.verifyPin("12345", h4, s4))
        assertFalse(AppLockPinHasher.verifyPin("9999", h4, s4))
    }

    @Test
    fun `temp mailbox equality compares encryptedAuthToken bytes and writeback defaults are non-failed`() {
        val a = TempMailboxEntity(
            id = 1L, provider = "CLOUDFLARE", address = "a@temp.invalid",
            encryptedAuthToken = byteArrayOf(1, 2, 3), createdAt = 10L
        )
        val b = TempMailboxEntity(
            id = 1L, provider = "CLOUDFLARE", address = "a@temp.invalid",
            encryptedAuthToken = byteArrayOf(1, 2, 3), createdAt = 10L
        )
        val c = TempMailboxEntity(
            id = 1L, provider = "CLOUDFLARE", address = "a@temp.invalid",
            encryptedAuthToken = byteArrayOf(1, 2, 4), createdAt = 10L
        )
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, c)

        val wb = WritebackQueueEntity(
            accountId = 1L, messageId = 2L, action = "SET_SEEN", executeAfterUtc = 100L
        )
        assertFalse(wb.failed)
        assertNull(wb.lastError)
    }
}
