package com.zmail.core.sync

import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.mailPreview
import com.zmail.core.storage.MailRuleEntity
import com.zmail.core.storage.MessageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Base64
import kotlin.concurrent.thread

class HighValueFeaturesTest {
    @Test
    fun cachedBodyPreviewCollapsesLineBreaksAndBoundsLongText() {
        assertEquals("Reply934 原始邮件", mailPreview("  Reply934\r\n\n 原始邮件  "))
        assertEquals("a".repeat(160), mailPreview("a".repeat(200)))
    }

    @Test
    fun `conversation thread normalizer prioritizes references then inReplyTo then messageId then subject`() {
        assertEquals(
            "root@example.com",
            ConversationThreadNormalizer.normalizeConversationId(
                references = "<root@example.com> <mid@example.com>",
                inReplyTo = "<mid@example.com>",
                messageId = "<leaf@example.com>",
                subject = "Re: Hello"
            )
        )
        assertEquals(
            "mid@example.com",
            ConversationThreadNormalizer.normalizeConversationId(
                references = null,
                inReplyTo = "<mid@example.com>",
                messageId = "<leaf@example.com>",
                subject = "Re: Hello"
            )
        )
        assertEquals(
            "leaf@example.com",
            ConversationThreadNormalizer.normalizeConversationId(
                references = "   ",
                inReplyTo = "",
                messageId = "<leaf@example.com>",
                subject = "Hello"
            )
        )
        assertEquals(
            "subj:security alert",
            ConversationThreadNormalizer.normalizeConversationId(
                references = null,
                inReplyTo = null,
                messageId = null,
                subject = "Re: Fwd: 回复：转发: Security Alert  "
            )
        )
    }

    @Test
    fun `mail rule matcher enforces enabled account scope sender subject and otp`() {
        val msg = MessageEntity(
            accountId = 7L,
            folderId = 1L,
            uid = 42L,
            uidValidity = 100L,
            fromAddr = "noreply@github.com",
            fromName = "GitHub Auth",
            subject = "Your verification code is 654321",
            dateUtc = 1_700_000_000_000L,
            extractedOtp = "654321"
        )
        val baseRule = MailRuleEntity(
            id = 1L,
            name = "GitHub OTP",
            enabled = true,
            accountId = 7L,
            senderContains = "GITHUB",
            subjectContains = "verification",
            requireOtpOnly = true,
            actionType = MailRuleAction.TELEGRAM.name,
            target = "12345"
        )

        assertTrue(MailRuleEngine.matchesRule(baseRule, 7L, msg))
        assertFalse(MailRuleEngine.matchesRule(baseRule.copy(enabled = false), 7L, msg))
        assertFalse(MailRuleEngine.matchesRule(baseRule.copy(accountId = 99L), 7L, msg))
        assertTrue(MailRuleEngine.matchesRule(baseRule.copy(accountId = null), 7L, msg))
        assertFalse(MailRuleEngine.matchesRule(baseRule.copy(senderContains = "gitlab"), 7L, msg))
        assertFalse(MailRuleEngine.matchesRule(baseRule.copy(subjectContains = "invoice"), 7L, msg))
        assertFalse(MailRuleEngine.matchesRule(baseRule, 7L, msg.copy(extractedOtp = null)))
    }

    @Test
    fun `temp mail client parses gptmail generate and fetch otp over loopback`() {
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val worker = thread(isDaemon = true) {
            repeat(2) {
                server.accept().use { sock ->
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                    val reqLine = reader.readLine().orEmpty()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val body = if (reqLine.contains("/api/generate-email")) {
                        """{"success":true,"data":{"email":"zm123@gptmail.local"}}"""
                    } else {
                        """{"success":true,"data":{"emails":[{"id":"m1","from":"otp@demo.io","subject":"Login Code","content":"Your verification code is 908172","timestamp":"2026-12-01T10:00:00Z"}]}}"""
                    }
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    val out = sock.getOutputStream()
                    out.write(
                        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.UTF_8)
                    )
                    out.write(bytes)
                    out.flush()
                }
            }
        }
        try {
            val baseUrl = "http://127.0.0.1:$port"
            val box = TempMailClient.companionCreateGptMailBox(baseUrl, "k1", ProxyConfig.DIRECT)
            assertEquals("zm123@gptmail.local", box.address)
            val msgs = TempMailClient.companionFetchGptMailMessages(box.copy(id = 10L), ProxyConfig.DIRECT)
            assertEquals(1, msgs.size)
            assertEquals("908172", msgs.first().extractedOtp)
            assertEquals("otp@demo.io", msgs.first().fromAddr)
        } finally {
            server.close()
            worker.join(2000L)
        }
    }

    @Test
    fun `temp mail client parses cloudflare create and fetch otp over loopback`() {
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val worker = thread(isDaemon = true) {
            repeat(2) {
                server.accept().use { sock ->
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                    val reqLine = reader.readLine().orEmpty()
                    var contentLen = 0
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Content-Length:", ignoreCase = true)) {
                            contentLen = line.substringAfter(':').trim().toIntOrNull() ?: 0
                        }
                    }
                    if (contentLen > 0) {
                        val buf = CharArray(contentLen)
                        reader.read(buf, 0, contentLen)
                    }
                    val body = if (reqLine.contains("/admin/new_address")) {
                        """{"address":"cf01@example.workers.dev","jwt":"jwt-token-xyz"}"""
                    } else {
                        """{"results":[{"id":"cf-m1","source":"noreply@service.io","created_at":1733000000,"raw":"From: noreply@service.io\r\nSubject: Verify your account\r\n\r\nYour verification code is 445566."}]}"""
                    }
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    val out = sock.getOutputStream()
                    out.write(
                        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.UTF_8)
                    )
                    out.write(bytes)
                    out.flush()
                }
            }
        }
        try {
            val baseUrl = "http://127.0.0.1:$port"
            val box = TempMailClient.companionCreateCloudflareBox(baseUrl, "admin-pwd", ProxyConfig.DIRECT)
            assertEquals("cf01@example.workers.dev", box.address)
            assertEquals("jwt-token-xyz", box.authToken)
            val msgs = TempMailClient.companionFetchCloudflareMessages(box.copy(id = 11L), ProxyConfig.DIRECT)
            assertEquals(1, msgs.size)
            assertEquals("445566", msgs.first().extractedOtp)
            assertEquals("Verify your account", msgs.first().subject)
        } finally {
            server.close()
            worker.join(2000L)
        }
    }

    @Test
    fun `cloudflare temp mail decodes rfc2047 subject and base64 multipart body`() {
        val subjRaw = "安全登录验证码通知"
        val subjB64 = Base64.getEncoder().encodeToString(subjRaw.toByteArray(Charsets.UTF_8))
        val plainRaw = "您好，本次登录验证码为 739154，请在5分钟内使用。"
        val plainB64 = Base64.getEncoder().encodeToString(plainRaw.toByteArray(Charsets.UTF_8))
        val htmlRaw = "<html><body><p>验证码：<b>739154</b></p></body></html>"
        val htmlB64 = Base64.getEncoder().encodeToString(htmlRaw.toByteArray(Charsets.UTF_8))
        val rawMime = buildString {
            append("From: Security <sec@example.org>\r\n")
            append("Subject: =?UTF-8?B?").append(subjB64).append("?=\r\n")
            append("MIME-Version: 1.0\r\n")
            append("Content-Type: multipart/alternative; boundary=\"zm-bnd\"\r\n\r\n")
            append("--zm-bnd\r\n")
            append("Content-Type: text/plain; charset=UTF-8\r\n")
            append("Content-Transfer-Encoding: base64\r\n\r\n")
            append(plainB64).append("\r\n")
            append("--zm-bnd\r\n")
            append("Content-Type: text/html; charset=UTF-8\r\n")
            append("Content-Transfer-Encoding: base64\r\n\r\n")
            append(htmlB64).append("\r\n")
            append("--zm-bnd--\r\n")
        }
        val escapedRaw = rawMime
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\r", "\\r")
            .replace("\n", "\\n")

        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val worker = thread(isDaemon = true) {
            server.accept().use { sock ->
                val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }
                val body = """{"results":[{"id":"cf-mime-1","source":"sec@example.org","created_at":1733000100,"raw":"$escapedRaw"}]}"""
                val bytes = body.toByteArray(Charsets.UTF_8)
                val out = sock.getOutputStream()
                out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.UTF_8))
                out.write(bytes)
                out.flush()
            }
        }
        try {
            val box = com.zmail.core.storage.TempMailboxEntity(
                id = 12L,
                provider = TempMailProvider.CLOUDFLARE.name,
                address = "cf02@example.workers.dev",
                baseUrl = "http://127.0.0.1:$port",
                authToken = "jwt-2"
            )
            val msgs = TempMailClient.companionFetchCloudflareMessages(box, ProxyConfig.DIRECT)
            assertEquals(1, msgs.size)
            val m = msgs.first()
            assertEquals(subjRaw, m.subject)
            assertEquals("sec@example.org", m.fromAddr)
            assertEquals("739154", m.extractedOtp)
            assertTrue(m.bodyHtml.contains("<b>739154</b>"))
            assertTrue(m.bodyText.contains("739154"))
        } finally {
            server.close()
            worker.join(2000L)
        }
    }

    @Test
    fun `duckmail loopback creates account and fetches encoded message id with otp`() {
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val seenPaths = mutableListOf<String>()
        val worker = thread(isDaemon = true) {
            repeat(5) {
                server.accept().use { sock ->
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                    val reqLine = reader.readLine().orEmpty()
                    val path = reqLine.split(' ').getOrNull(1).orEmpty()
                    seenPaths += path
                    var contentLen = 0
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Content-Length:", ignoreCase = true)) {
                            contentLen = line.substringAfter(':').trim().toIntOrNull() ?: 0
                        }
                    }
                    if (contentLen > 0) reader.read(CharArray(contentLen), 0, contentLen)
                    val (status, body) = when {
                        path == "/domains" -> "200 OK" to """{"hydra:member":[{"domain":"duck.local","isActive":true}]}"""
                        path == "/accounts" -> "201 Created" to """{"id":"acc-1"}"""
                        path == "/token" -> "200 OK" to """{"token":"duck-jwt"}"""
                        path == "/messages" -> "200 OK" to """{"hydra:member":[{"id":"msg/1 2"}]}"""
                        path.startsWith("/messages/") -> "200 OK" to """{"id":"msg/1 2","from":"otp@duck.io","subject":"Duck Login","text":["Your code is 818283"],"createdAt":"2026-12-01T12:00:00Z"}"""
                        else -> "404 Not Found" to """{}"""
                    }
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    val out = sock.getOutputStream()
                    out.write("HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.UTF_8))
                    out.write(bytes)
                    out.flush()
                }
            }
        }
        try {
            val box = TempMailClient.companionCreateDuckMailBox("http://127.0.0.1:$port", ProxyConfig.DIRECT)
            assertTrue(box.address.endsWith("@duck.local"))
            assertEquals("duck-jwt", box.authToken)
            val msgs = TempMailClient.companionFetchDuckMailMessages(box.copy(id = 13L), ProxyConfig.DIRECT)
            assertEquals(1, msgs.size)
            assertEquals("otp@duck.io", msgs.first().fromAddr)
            assertEquals("818283", msgs.first().extractedOtp)
            assertTrue(seenPaths.any { it == "/messages/msg%2F1+2" })
        } finally {
            server.close()
            worker.join(2000L)
        }
    }

    @Test
    fun `mail rule webhook sends bearer header and surfaces http errors`() {
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        var receivedAuth = ""
        var receivedBody = ""
        val worker = thread(isDaemon = true) {
            repeat(2) { idx ->
                server.accept().use { sock ->
                    val input = sock.getInputStream()
                    fun readHttpLine(): String? {
                        val sb = StringBuilder()
                        while (true) {
                            val b = input.read()
                            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
                            if (b == '\n'.code) return sb.toString().trimEnd('\r')
                            sb.append(b.toChar())
                        }
                    }
                    readHttpLine()
                    var contentLen = 0
                    while (true) {
                        val line = readHttpLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Authorization:", ignoreCase = true) && idx == 0) {
                            receivedAuth = line.substringAfter(':').trim()
                        }
                        if (line.startsWith("Content-Length:", ignoreCase = true)) {
                            contentLen = line.substringAfter(':').trim().toIntOrNull() ?: 0
                        }
                    }
                    if (contentLen > 0) {
                        val buf = ByteArray(contentLen)
                        var read = 0
                        while (read < contentLen) {
                            val n = input.read(buf, read, contentLen - read)
                            if (n <= 0) break
                            read += n
                        }
                        if (idx == 0) receivedBody = String(buf, 0, read, Charsets.UTF_8)
                    }
                    val status = if (idx == 0) "200 OK" else "500 Internal Server Error"
                    val out = sock.getOutputStream()
                    out.write("HTTP/1.1 $status\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}".toByteArray(Charsets.UTF_8))
                    out.flush()
                }
            }
        }
        try {
            val msg = MessageEntity(
                accountId = 1L,
                folderId = 1L,
                uid = 1L,
                uidValidity = 1L,
                fromAddr = "noreply@github.com",
                fromName = "GitHub",
                subject = "OTP 334455",
                previewText = "Your code is 334455",
                dateUtc = 1_700_000_000_000L,
                extractedOtp = "334455"
            )
            val url = "http://127.0.0.1:$port/hook"
            MailRuleEngine.sendWebhookRequest(url, "sec-token-1", "me@outlook.com", msg, ProxyConfig.DIRECT)
            assertEquals("Bearer sec-token-1", receivedAuth)
            assertTrue(receivedBody.contains("\"otp\":\"334455\""))
            assertTrue(receivedBody.contains("\"msg_type\":\"text\""))

            var failed = false
            try {
                MailRuleEngine.sendWebhookRequest(url, "", "me@outlook.com", msg, ProxyConfig.DIRECT)
            } catch (_: IOException) {
                failed = true
            }
            assertTrue("Expected IOException on HTTP 500", failed)
        } finally {
            server.close()
            worker.join(2000L)
        }
    }

    @Test
    fun `mail rule forward loop guard and thread normalizer edge cases`() {
        val msg = MessageEntity(
            accountId = 1L,
            folderId = 1L,
            uid = 1L,
            uidValidity = 1L,
            fromAddr = "alice@example.com",
            subject = "Invoice",
            dateUtc = 1_700_000_000_000L
        )
        assertTrue(MailRuleEngine.shouldForward("me@outlook.com", msg, "backup@gmail.com"))
        assertFalse(MailRuleEngine.shouldForward("me@outlook.com", msg, "me@outlook.com"))
        assertFalse(MailRuleEngine.shouldForward("me@outlook.com", msg, "alice@example.com"))
        assertFalse(MailRuleEngine.shouldForward("me@outlook.com", msg.copy(subject = "[Fwd] Invoice"), "backup@gmail.com"))
        assertFalse(MailRuleEngine.shouldForward("me@outlook.com", msg, "invalid-email"))

        assertEquals(
            "subj:empty",
            ConversationThreadNormalizer.normalizeConversationId(null, null, null, "Re: Fwd:   ")
        )
        assertEquals(
            "root-1@x.com",
            ConversationThreadNormalizer.normalizeConversationId("  <root-1@x.com>\n\t<child@x.com> ", "<child@x.com>", "<m@x.com>", "S")
        )
    }
}
