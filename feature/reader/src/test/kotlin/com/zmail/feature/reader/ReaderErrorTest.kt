package com.zmail.feature.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderErrorTest {
    @Test
    fun `sanitizes raw okio eof fragment for reader body load`() {
        val msg = formatReaderLoadError("\\n not found: limit=0 content=...")
        assertFalse(msg.contains("limit="))
        assertFalse(msg.contains("content="))
        assertTrue(msg.contains("连接提前断开"))
    }

    @Test
    fun `handles empty error and network timeout cleanly`() {
        assertEquals("读取邮件正文失败，请检查网络或代理后重试", formatReaderLoadError("   "))
        assertTrue(formatReaderLoadError("java.net.SocketTimeoutException: timeout").contains("无法连接服务器"))
        assertTrue(formatReaderLoadError("Unexpected end of stream on http").contains("连接提前断开"))
    }
}
