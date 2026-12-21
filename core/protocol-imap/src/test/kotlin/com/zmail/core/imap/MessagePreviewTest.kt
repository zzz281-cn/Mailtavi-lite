package com.zmail.core.imap

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Test

class MessagePreviewTest {
    private fun preview(vararg lines: String) = MimeParser.extractPreview(lines.joinToString("\r\n").toByteArray())

    @Test fun base64UsesDeclaredCharsetAndPreservesPlainText() {
        val value = "中文验证码 637215 <123>"
        val encoded = Base64.getEncoder().encodeToString(value.toByteArray(charset("GB18030")))
        assertEquals(value, preview("Content-Type: text/plain; charset=gbk",
            "Content-Transfer-Encoding: base64", "", encoded))
    }

    @Test fun quotedPrintableHtmlOmitsStylesAndScripts() {
        assertEquals("A & B", preview("Content-Type: text/html; charset=utf-8",
            "Content-Transfer-Encoding: quoted-printable", "",
            "<style>hidden</style><p>A=20&amp;=20B</p><script>hidden</script>"))
    }

    @Test fun textAttachmentsAndInlineImagesNeverBecomePreview() {
        assertEquals("Hello", preview("MIME-Version: 1.0", "Content-Type: multipart/mixed; boundary=X", "",
            "--X", "Content-Type: text/plain", "", "Hello",
            "--X", "Content-Type: text/plain; name=private.txt", "Content-Disposition: attachment", "", "private",
            "--X", "Content-Type: image/png", "Content-Transfer-Encoding: base64", "", "YWJj", "--X--"))
    }

    @Test fun partialFetchMayEndInAttachmentOrBeforeBody() {
        assertEquals("", preview("Content-Type: multipart/mixed; boundary=X", "Subject: not body"))
        val raw = listOf("Content-Type: multipart/mixed; boundary=X", "", "--X", "Content-Type: text/plain",
            "", "Readable", "--X", "Content-Type: application/octet-stream", "Content-Disposition: attachment",
            "Content-Transfer-Encoding: base64", "", "YWJj".repeat(5000)).joinToString("\r\n")
        assertEquals("Readable", MimeParser.extractPreview(raw.toByteArray().copyOf(16384)))
    }
}
