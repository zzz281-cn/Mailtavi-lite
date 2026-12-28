package com.zmail.core.smtp

import com.zmail.core.model.MailAddress
import com.zmail.core.model.OutgoingAttachment
import com.zmail.core.model.OutgoingMessage
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.Base64

class StreamingMailTest {
    private fun message(data: ByteArray) = OutgoingMessage(
        from = MailAddress("Sender", "from@example.invalid"),
        to = listOf(MailAddress("Receiver", "to@example.invalid")),
        subject = "测试", plainBody = "body", htmlBody = "<p>body</p>",
        attachments = listOf(OutgoingAttachment("sample.bin", "application/octet-stream", data))
    )

    @Test fun streamingMimeDoesNotCloseSinkAndRoundTripsAcrossChunks() {
        val data = ByteArray(3 * 8192 + 7) { it.toByte() }
        val output = object : ByteArrayOutputStream() {
            override fun close() = fail("caller owns the sink")
        }
        MimeBuilder.writeTo(message(data), output)
        val mime = output.toString(Charsets.UTF_8.name())
        val attachment = mime.substringAfterLast("Content-Transfer-Encoding: base64\r\n\r\n")
            .substringBefore("\r\n--")
        assertTrue(attachment.lines().all { it.length <= 76 })
        assertArrayEquals(data, Base64.getMimeDecoder().decode(attachment))
    }

    @Test fun maximumAttachmentUsesBoundedWrites() {
        var total = 0L
        var max = 0
        val sink = object : OutputStream() {
            override fun write(b: Int) { total++ }
            override fun write(data: ByteArray, offset: Int, length: Int) {
                total += length
                max = maxOf(max, length)
            }
        }
        MimeBuilder.writeTo(message(ByteArray(MimeBuilder.MAX_TOTAL_ATTACHMENTS_BYTES.toInt())), sink)
        assertTrue(total > 27L * 1024 * 1024)
        assertTrue(max <= 16384)
    }

    @Test fun dotStuffingHandlesSplitNewlinesAndPreservesData() {
        val client = SmtpClient()
        val text = ".x\r\n.\r..y\nline\n\n.末尾"
        val sink = Buffer()
        client.writeSmtpData(text.byteInputStream(), sink)
        assertEquals("..x\r\n..\r\n...y\r\nline\r\n\r\n..末尾\r\n", sink.readUtf8())
        val prefix = "x".repeat(8191)
        client.writeSmtpData("$prefix\r\n.\r\n".byteInputStream(), sink)
        assertEquals("$prefix\r\n..\r\n", sink.readUtf8())
        client.writeSmtpData(byteArrayOf(0xff.toByte(), 0x0a, 0x2e).inputStream(), sink)
        assertArrayEquals(byteArrayOf(-1, 13, 10, 46, 46, 13, 10), sink.readByteArray())
    }
}
