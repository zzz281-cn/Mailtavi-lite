package com.zmail.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class MailSizeTest {
    @Test fun smallFilesNeverDisplayAsEmpty() {
        assertEquals("大小未知", formatMailSize(-1L))
        assertEquals("0 B", formatMailSize(0L))
        assertEquals("349 B", formatMailSize(349L))
        assertEquals("1023 B", formatMailSize(1023L))
        assertEquals("1.0 KB", formatMailSize(1024L))
        assertEquals("1.5 KB", formatMailSize(1536L))
        assertEquals("1.0 MB", formatMailSize(1024L * 1024))
        assertEquals("110.0 MB", formatMailSize(110L * 1024 * 1024))
    }
}
