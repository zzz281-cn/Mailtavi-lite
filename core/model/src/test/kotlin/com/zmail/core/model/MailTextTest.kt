package com.zmail.core.model

import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Test

class MailTextTest {
    @Test fun previewStopsBeforeLargeTailAndNormalizesWhitespace() {
        val reader = StringReader(" \t核对\r\n\u00a0订单" + "x".repeat(1_000_000))
        assertEquals("核对 订单", mailPreview(reader, 5))
        assertEquals('x'.code, reader.read())
        assertEquals("已收件", mailPreview("  已收件  ", 3, ellipsis = true))
        assertEquals("已收件…", mailPreview("已收件  明日送达", 4, ellipsis = true))
        assertEquals("", mailPreview(" \n  ", 5))
    }

    @Test fun neitherPreviewNorQuoteSplitsAnEmoji() {
        assertEquals("信", mailPreview("信 📬 123", 3))
        assertEquals("信…", mailPreview("信 📬 123", 3, ellipsis = true))
        assertEquals("信 📬", mailPreview("信 📬", 4))
        assertEquals("📬", "📬📬".reader().readTextPrefix(3))
        assertEquals("", "abc".reader().readTextPrefix(0))
    }

    @Test fun quotesPreserveLineBreaksAndStopAtTheLimitEvenWithShortReads() {
        val source = object : StringReader("a\r\nb".repeat(100_000)) {
            override fun read(cbuf: CharArray, off: Int, len: Int): Int =
                super.read(cbuf, off, minOf(3, len))
        }
        assertEquals("a\r\nb".repeat(1_000), source.readTextPrefix(4000))
        assertEquals('a'.code, source.read())
        assertEquals("短邮件", "短邮件".reader().readTextPrefix(4000))
    }
}
