package com.zmail.feature.reader

import org.junit.Assert.*
import org.junit.Test

class AttachmentFilesTest {
    @Test fun keepsReadableName() {
        assertEquals("会议记录 01.pdf", attachmentName(" 会议记录 01.pdf ", 12))
    }

    @Test fun neverUsesDirectoriesOrBlankNames() {
        val name = attachmentName("../x\\path:abc\n.txt", 8)
        assertFalse(name.any { it == '/' || it == '\\' || it.isISOControl() })
        assertEquals("attachment_8", attachmentName(" ... ", 8))
    }

    @Test fun longNamesKeepExtensionWithinFilesystemLimit() {
        val name = attachmentName("信".repeat(230) + ".pdf", 3)
        assertTrue(name.endsWith(".pdf"))
        assertTrue(name.toByteArray().size <= 240)
    }
}
