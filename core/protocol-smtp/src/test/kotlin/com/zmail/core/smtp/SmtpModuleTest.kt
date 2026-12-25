package com.zmail.core.smtp

import com.zmail.core.model.AccountCredentials
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.MailAccount
import com.zmail.core.model.MailAddress
import com.zmail.core.model.MailProtocol
import com.zmail.core.model.OutgoingAttachment
import com.zmail.core.model.OutgoingMessage
import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.SendOutcome
import com.zmail.core.model.SyncTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import kotlin.concurrent.thread

class SmtpModuleTest {
    @Test
    fun `mime builder creates utf8 headers and multipart attachments`() {
        val msg = OutgoingMessage(
            from = MailAddress("张三", "alice@example.com"),
            to = listOf(MailAddress("", "bob@example.com")),
            subject = "测试邮件主题",
            plainBody = "正文第一行\n.单独一点",
            inReplyTo = "orig-123@example.com",
            attachments = listOf(
                OutgoingAttachment("note.txt", "text/plain", "hello".toByteArray())
            )
        )
        val mime = String(MimeBuilder.build(msg))
        assertTrue(mime.contains("Subject: =?UTF-8?B?"))
        assertTrue(mime.contains("In-Reply-To: <orig-123@example.com>"))
        assertTrue(mime.contains("multipart/mixed"))
        assertTrue(mime.contains("note.txt"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `mime builder rejects attachments over 20 MiB`() {
        val tooBig = ByteArray((MimeBuilder.MAX_TOTAL_ATTACHMENTS_BYTES + 1).toInt())
        MimeBuilder.build(
            OutgoingMessage(
                from = MailAddress("", "a@b.com"),
                to = listOf(MailAddress("", "c@d.com")),
                subject = "big",
                plainBody = "hi",
                attachments = listOf(OutgoingAttachment("big.bin", "application/octet-stream", tooBig))
            )
        )
    }

    @Test
    fun `smtp client accepts 250 ok with dot stuffing`() {
        val server = ServerSocket(0)
        var sawDotStuffed = false
        val t = thread {
            server.accept().use { sock ->
                val r = BufferedReader(InputStreamReader(sock.getInputStream()))
                val w = OutputStreamWriter(sock.getOutputStream())
                fun send(s: String) { w.write("$s\r\n"); w.flush() }
                send("220 fake.smtp ESMTP")
                while (true) {
                    val line = r.readLine() ?: break
                    when {
                        line.startsWith("EHLO") -> {
                            send("250-fake.smtp")
                            send("250 AUTH PLAIN")
                        }
                        line.startsWith("AUTH PLAIN") -> send("235 OK")
                        line.startsWith("MAIL FROM") -> send("250 OK")
                        line.startsWith("RCPT TO") -> send("250 OK")
                        line == "DATA" -> {
                            send("354 End data with <CR><LF>.<CR><LF>")
                            while (true) {
                                val dataLine = r.readLine() ?: break
                                if (dataLine == ".") break
                                if (dataLine == "..hello") sawDotStuffed = true
                            }
                            send("250 2.0.0 Queued")
                        }
                        line == "QUIT" -> {
                            send("221 Bye")
                            break
                        }
                    }
                }
            }
        }

        val client = SmtpClient()
        val outcome = client.sendBlocking(
            account = fakeAccount(server.localPort),
            credentials = AccountCredentials("alice@example.com", password = "pw"),
            effectiveProxy = ProxyConfig.DIRECT,
            recipients = listOf("bob@example.com"),
            mimeBytes = "Subject: test\r\n\r\n.hello\r\n".toByteArray()
        )
        t.join(2000)
        server.close()

        assertTrue(outcome is SendOutcome.Accepted)
        assertTrue(sawDotStuffed)
    }

    @Test
    fun `smtp client maps 550 reject to non retryable failure`() {
        val server = ServerSocket(0)
        val t = thread {
            server.accept().use { sock ->
                val r = BufferedReader(InputStreamReader(sock.getInputStream()))
                val w = OutputStreamWriter(sock.getOutputStream())
                fun send(s: String) { w.write("$s\r\n"); w.flush() }
                send("220 fake.smtp ESMTP")
                while (true) {
                    val line = r.readLine() ?: break
                    when {
                        line.startsWith("EHLO") -> send("250 AUTH PLAIN")
                        line.startsWith("AUTH PLAIN") -> send("235 OK")
                        line.startsWith("MAIL FROM") -> send("250 OK")
                        line.startsWith("RCPT TO") -> {
                            send("550 5.1.1 User unknown")
                            break
                        }
                    }
                }
            }
        }

        val outcome = SmtpClient().sendBlocking(
            account = fakeAccount(server.localPort),
            credentials = AccountCredentials("alice@example.com", password = "pw"),
            effectiveProxy = ProxyConfig.DIRECT,
            recipients = listOf("nobody@example.com"),
            mimeBytes = "Subject: test\r\n\r\nhi\r\n".toByteArray()
        )
        t.join(2000)
        server.close()

        assertTrue(outcome is SendOutcome.Failed)
        assertFalse((outcome as SendOutcome.Failed).retryable)
    }

    @Test
    fun `smtp client returns Unknown when connection drops after data terminator`() {
        val server = ServerSocket(0)
        val t = thread {
            server.accept().use { sock ->
                val r = BufferedReader(InputStreamReader(sock.getInputStream()))
                val w = OutputStreamWriter(sock.getOutputStream())
                fun send(s: String) { w.write("$s\r\n"); w.flush() }
                send("220 fake.smtp ESMTP")
                while (true) {
                    val line = r.readLine() ?: break
                    when {
                        line.startsWith("EHLO") -> send("250 AUTH PLAIN")
                        line.startsWith("AUTH PLAIN") -> send("235 OK")
                        line.startsWith("MAIL FROM") -> send("250 OK")
                        line.startsWith("RCPT TO") -> send("250 OK")
                        line == "DATA" -> {
                            send("354 go ahead")
                            while (true) {
                                val d = r.readLine() ?: break
                                if (d == ".") {
                                    // Simulate abrupt disconnect immediately after "." before 250 ACK
                                    return@use
                                }
                            }
                        }
                    }
                }
            }
        }

        val outcome = SmtpClient().sendBlocking(
            account = fakeAccount(server.localPort),
            credentials = AccountCredentials("alice@example.com", password = "pw"),
            effectiveProxy = ProxyConfig.DIRECT,
            recipients = listOf("bob@example.com"),
            mimeBytes = "Subject: test\r\n\r\nhi\r\n".toByteArray()
        )
        t.join(2000)
        server.close()

        assertTrue("Expected Unknown but got $outcome", outcome is SendOutcome.Unknown)
        assertEquals(SendOutcome.Unknown::class, outcome::class)
    }

    @Test
    fun `smtp client maps 451 after data to retryable failure`() {
        val server = ServerSocket(0)
        val t = thread {
            server.accept().use { sock ->
                val r = BufferedReader(InputStreamReader(sock.getInputStream()))
                val w = OutputStreamWriter(sock.getOutputStream())
                fun send(s: String) { w.write("$s\r\n"); w.flush() }
                send("220 fake.smtp ESMTP")
                while (true) {
                    val line = r.readLine() ?: break
                    when {
                        line.startsWith("EHLO") -> send("250 AUTH PLAIN")
                        line.startsWith("AUTH PLAIN") -> send("235 OK")
                        line.startsWith("MAIL FROM") -> send("250 OK")
                        line.startsWith("RCPT TO") -> send("250 OK")
                        line == "DATA" -> {
                            send("354 go ahead")
                            while (true) {
                                val d = r.readLine() ?: break
                                if (d == ".") break
                            }
                            send("451 4.3.0 Temporary server error")
                        }
                        line == "QUIT" -> {
                            send("221 bye")
                            break
                        }
                    }
                }
            }
        }
        val outcome = SmtpClient().sendBlocking(
            account = fakeAccount(server.localPort),
            credentials = AccountCredentials("alice@example.com", password = "pw"),
            effectiveProxy = ProxyConfig.DIRECT,
            recipients = listOf("bob@example.com"),
            mimeBytes = "Subject: test\r\n\r\nhi\r\n".toByteArray()
        )
        t.join(2000)
        server.close()

        assertTrue(outcome is SendOutcome.Failed)
        assertTrue((outcome as SendOutcome.Failed).retryable)
    }

    @Test
    fun `mime builder strips crlf and escapes quotes in attachment filename`() {
        val msg = OutgoingMessage(
            from = MailAddress("Alice", "alice@example.com\r\nBcc: evil@example.com"),
            to = listOf(MailAddress("", "bob@example.com")),
            subject = "Line1\r\nLine2",
            plainBody = "body",
            inReplyTo = "id-1@example.com\r\nX-Injected: 1",
            attachments = listOf(
                OutgoingAttachment("a\"b\\c.txt", "text/plain", "hi".toByteArray())
            )
        )
        val mime = String(MimeBuilder.build(msg))
        assertFalse(mime.contains("\r\nBcc:"))
        assertFalse(mime.contains("\r\nX-Injected:"))
        assertTrue(mime.contains("filename=\"a\\\"b\\\\c.txt\""))
    }

    @Test
    fun `smtp verifyAuth succeeds by falling back from AUTH PLAIN to AUTH LOGIN`() = kotlinx.coroutines.test.runTest {
        val server = ServerSocket(0)
        var sawLoginSuccess = false
        val t = thread {
            server.accept().use { sock ->
                val r = BufferedReader(InputStreamReader(sock.getInputStream()))
                val w = OutputStreamWriter(sock.getOutputStream())
                fun send(s: String) { w.write("$s\r\n"); w.flush() }
                send("220 fake.smtp ESMTP")
                while (true) {
                    val line = r.readLine() ?: break
                    when {
                        line.startsWith("EHLO") -> send("250 AUTH PLAIN LOGIN")
                        line.startsWith("AUTH PLAIN") -> send("535 plain rejected")
                        line == "AUTH LOGIN" -> {
                            send("334 VXNlcm5hbWU6")
                            r.readLine() // user
                            send("334 UGFzc3dvcmQ6")
                            r.readLine() // pass
                            sawLoginSuccess = true
                            send("235 OK authenticated")
                        }
                        line == "QUIT" -> {
                            send("221 bye")
                            break
                        }
                    }
                }
            }
        }

        val res = SmtpClient().verifyAuth(
            account = fakeAccount(server.localPort),
            credentials = AccountCredentials("alice@example.com", password = "pw"),
            effectiveProxy = ProxyConfig.DIRECT
        )
        t.join(2000)
        server.close()

        assertTrue(res.isSuccess)
        assertTrue(sawLoginSuccess)
    }

    @Test
    fun `smtp client sanitizes okio eof fragment in unknown send outcome`() {
        val server = ServerSocket(0)
        val t = thread {
            server.accept().use { sock ->
                val r = BufferedReader(InputStreamReader(sock.getInputStream()))
                val w = OutputStreamWriter(sock.getOutputStream())
                fun send(s: String) { w.write("$s\r\n"); w.flush() }
                send("220 fake.smtp ESMTP")
                while (true) {
                    val line = r.readLine() ?: break
                    when {
                        line.startsWith("EHLO") -> send("250 AUTH PLAIN")
                        line.startsWith("AUTH PLAIN") -> send("235 OK")
                        line.startsWith("MAIL FROM") -> send("250 OK")
                        line.startsWith("RCPT TO") -> send("250 OK")
                        line == "DATA" -> {
                            send("354 End data with <CR><LF>.<CR><LF>")
                            while (true) {
                                val dataLine = r.readLine() ?: break
                                if (dataLine == ".") break
                            }
                            return@use // drop immediately before 250 reply
                        }
                    }
                }
            }
        }

        val outcome = SmtpClient().sendBlocking(
            account = fakeAccount(server.localPort),
            credentials = AccountCredentials("alice@example.com", password = "pw"),
            effectiveProxy = ProxyConfig.DIRECT,
            recipients = listOf("bob@example.com"),
            mimeBytes = "Subject: drop\r\n\r\nhello\r\n".toByteArray()
        )
        t.join(2000)
        server.close()

        assertTrue(outcome is SendOutcome.Unknown)
        val reason = (outcome as SendOutcome.Unknown).reason
        assertFalse(reason.contains("limit="))
        assertFalse(reason.contains("content="))
        assertTrue(reason.contains("连接提前断开"))
    }

    private fun fakeAccount(port: Int) = MailAccount(
        id = 1L,
        groupId = 1L,
        email = "alice@example.com",
        displayName = "Alice",
        providerPreset = "custom",
        protocol = MailProtocol.IMAP_SMTP,
        syncTier = SyncTier.P0_PINNED,
        status = AccountStatus.ACTIVE,
        imapHost = "127.0.0.1",
        imapPort = 993,
        smtpHost = "127.0.0.1",
        smtpPort = port,
        smtpUseTls = false
    )
}
