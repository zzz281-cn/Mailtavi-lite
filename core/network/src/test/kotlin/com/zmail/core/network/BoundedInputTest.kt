package com.zmail.core.network

import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class BoundedInputTest {
    @Test fun limitIsInclusiveAndCountsBytesRatherThanCharacters() {
        assertEquals("邮件", Buffer().writeUtf8("邮件").readBoundedUtf8(6))
        assertTrue(runCatching { Buffer().writeUtf8("邮件").readBoundedUtf8(5) }.exceptionOrNull() is IOException)
        val bytes = ByteArray(8193) { it.toByte() }
        assertArrayEquals(bytes, bytes.inputStream().readBoundedBytes(bytes.size.toLong()))
        assertTrue(runCatching { bytes.inputStream().readBoundedBytes(8192) }.exceptionOrNull() is IOException)
    }
}
