package com.zmail.core.sync

import com.zmail.core.model.ProxyConfig
import com.zmail.core.storage.MailRuleEntity
import com.zmail.core.storage.MessageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

class HighValueFeaturesTest {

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
}
