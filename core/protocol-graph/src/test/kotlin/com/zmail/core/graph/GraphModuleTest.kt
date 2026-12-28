package com.zmail.core.graph

import com.zmail.core.model.MailAddress
import com.zmail.core.model.OutgoingMessage
import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.SendOutcome
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import kotlin.concurrent.thread

class GraphModuleTest {
    @Test
    fun `authorize url keeps graph and imap scopes strictly separated`() {
        val oauth = OutlookOAuthClient()
        val pkce = oauth.generatePkce()
        assertTrue(pkce.codeVerifier.length >= 43)
        assertTrue(pkce.codeChallenge.isNotBlank())

        val graphUrl = oauth.buildAuthorizeUrl(codeChallenge = pkce.codeChallenge, state = "s1", imapScopeMode = false)
        assertTrue(graphUrl.contains("Mail.Send"))
        assertFalse(graphUrl.contains("IMAP.AccessAsUser.All"))

        val imapUrl = oauth.buildAuthorizeUrl(codeChallenge = pkce.codeChallenge, state = "s2", imapScopeMode = true)
        assertTrue(imapUrl.contains("IMAP.AccessAsUser.All"))
        assertFalse(imapUrl.contains("Mail.ReadWrite"))
    }

    @Test
    fun `oauth refresh detects rotated and unrotated tokens and invalid grant`() = runTest {
        val server = ServerSocket(0)
        var callNum = 0
        val t = thread {
            repeat(4) {
                server.accept().use { sock ->
                    val r = BufferedReader(InputStreamReader(sock.getInputStream()))
                    var contentLen = 0
                    while (true) {
                        val line = r.readLine() ?: break
                        if (line.startsWith("Content-Length:", ignoreCase = true)) {
                            contentLen = line.substringAfter(':').trim().toInt()
                        }
                        if (line.isEmpty()) break
                    }
                    if (contentLen > 0) r.read(CharArray(contentLen))

                    callNum++
                    val (status, body) = when (callNum) {
                        1 -> "200 OK" to """{"access_token":"at1","refresh_token":"rt_new","expires_in":3600}"""
                        2 -> "200 OK" to """{"access_token":"at2","expires_in":3600}"""
                        3 -> "400 Bad Request" to """{"error":"invalid_grant","error_description":"expired"}"""
                        else -> "400 Bad Request" to """{"error":"invalid_grant","error_description":"AADSTS70000: The request was denied because one or more scopes requested are unauthorized or expired. private-data"}"""
                    }
                    val w = OutputStreamWriter(sock.getOutputStream())
                    w.write("HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body")
                    w.flush()
                }
            }
        }

        val client = OutlookOAuthClient(tokenEndpoint = "http://127.0.0.1:${server.localPort}/token")
        val r1 = client.refreshToken("cid", "rt_old", proxy = ProxyConfig.DIRECT)
        assertTrue(r1.rotated)
        assertEquals("rt_new", r1.newRefreshToken)

        val r2 = client.refreshToken("cid", "rt_same", proxy = ProxyConfig.DIRECT)
        assertFalse(r2.rotated)
        assertEquals("rt_same", r2.newRefreshToken)

        var threwInvalidGrant = false
        try {
            client.refreshToken("cid", "rt_dead", proxy = ProxyConfig.DIRECT)
        } catch (_: OAuthInvalidGrantException) {
            threwInvalidGrant = true
        }
        assertTrue(threwInvalidGrant)
        val denied = runCatching { client.refreshToken("cid", "rt_scope") }.exceptionOrNull()
        assertTrue(denied is OAuthInvalidGrantException && denied.scopeDenied)
        assertFalse(denied?.message.orEmpty().contains("private-data"))

        t.join(2000)
        server.close()
    }

    @Test
    fun `graph sendMail returns Accepted on HTTP 202`() = runTest {
        val server = ServerSocket(0)
        val t = thread {
            server.accept().use { sock ->
                val r = BufferedReader(InputStreamReader(sock.getInputStream()))
                var len = 0
                while (true) {
                    val line = r.readLine() ?: break
                    if (line.startsWith("Content-Length:", ignoreCase = true)) len = line.substringAfter(':').trim().toInt()
                    if (line.isEmpty()) break
                }
                if (len > 0) r.read(CharArray(len))
                val w = OutputStreamWriter(sock.getOutputStream())
                w.write("HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                w.flush()
            }
        }

        val graph = OutlookGraphClient(graphBaseUrl = "http://127.0.0.1:${server.localPort}")
        val outcome = graph.sendMail(
            accessToken = "tok",
            proxy = ProxyConfig.DIRECT,
            outgoing = OutgoingMessage(
                from = MailAddress("", "a@outlook.com"),
                to = listOf(MailAddress("", "b@example.com")),
                subject = "Hello Graph",
                plainBody = "test body"
            )
        )
        t.join(2000)
        server.close()
        assertTrue(outcome is SendOutcome.Accepted)
    }

    @Test
    fun `okHttp pool reuses client per proxy config and clamps Retry-After`() {
        val c1 = RoutedOkHttpFactory.getOrCreate(ProxyConfig.DIRECT)
        val c2 = RoutedOkHttpFactory.getOrCreate(ProxyConfig.DIRECT)
        assertTrue(c1 === c2)

        val graph = OutlookGraphClient()
        assertEquals(30_000L, graph.parseRetryAfterMs(null))
        assertEquals(5_000L, graph.parseRetryAfterMs(1L))
        assertEquals(45_000L, graph.parseRetryAfterMs(45L))
        assertEquals(300_000L, graph.parseRetryAfterMs(999L))
    }

    @Test
    fun `graph permanent delete uses DELETE verb and rejects over 3MiB attachments`() = runTest {
        val server = ServerSocket(0)
        var capturedRequestLine = ""
        val t = thread {
            server.accept().use { sock ->
                val r = BufferedReader(InputStreamReader(sock.getInputStream()))
                capturedRequestLine = r.readLine().orEmpty()
                while (true) {
                    val line = r.readLine() ?: break
                    if (line.isEmpty()) break
                }
                val w = OutputStreamWriter(sock.getOutputStream())
                w.write("HTTP/1.1 204 No Content\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                w.flush()
            }
        }

        val graph = OutlookGraphClient(graphBaseUrl = "http://127.0.0.1:${server.localPort}")
        graph.deleteMessage("tok", ProxyConfig.DIRECT, "msg-123", permanent = true)
        t.join(2000)
        server.close()

        assertTrue("Expected DELETE request, got: $capturedRequestLine", capturedRequestLine.startsWith("DELETE /me/messages/msg-123"))

        val bigOutcome = graph.sendMail(
            accessToken = "tok",
            proxy = ProxyConfig.DIRECT,
            outgoing = OutgoingMessage(
                from = MailAddress("", "a@outlook.com"),
                to = listOf(MailAddress("", "b@example.com")),
                subject = "Too big",
                plainBody = "test",
                attachments = listOf(
                    com.zmail.core.model.OutgoingAttachment(
                        "big.bin",
                        "application/octet-stream",
                        ByteArray((OutlookGraphClient.MAX_GRAPH_INLINE_ATTACHMENT_BYTES + 1).toInt())
                    )
                )
            )
        )
        assertTrue(bigOutcome is SendOutcome.Failed)
        assertFalse((bigOutcome as SendOutcome.Failed).retryable)
    }

    @Test
    fun `oauth authorize url includes login_hint and jwt email extraction works`() = runTest {
        val oauth = OutlookOAuthClient()
        val url = oauth.buildAuthorizeUrl(
            codeChallenge = "chal",
            state = "st",
            loginHint = "alice@outlook.com"
        )
        assertTrue(url.contains("login_hint=alice%40outlook.com"))

        val payloadJson = """{"preferred_username":"Bob@Hotmail.com","sub":"123"}"""
        val payloadB64 = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(payloadJson.toByteArray())
        assertEquals("bob@hotmail.com", OutlookOAuthClient.extractEmailFromJwt("hdr.$payloadB64.sig"))

        val server = ServerSocket(0)
        val t = thread {
            server.accept().use { sock ->
                val r = BufferedReader(InputStreamReader(sock.getInputStream()))
                while (true) {
                    val line = r.readLine() ?: break
                    if (line.isEmpty()) break
                }
                val body = """{"mail":"carol@outlook.com","userPrincipalName":"carol@live.com"}"""
                val w = OutputStreamWriter(sock.getOutputStream())
                w.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body")
                w.flush()
            }
        }
        val graph = OutlookGraphClient(graphBaseUrl = "http://127.0.0.1:${server.localPort}")
        val email = graph.fetchUserEmail("tok", ProxyConfig.DIRECT)
        t.join(2000)
        server.close()
        assertEquals("carol@outlook.com", email)
    }

    @Test
    fun `graph sendMail distinguishes rejection cooldown and ambiguous delivery`() = runTest {
        val server = ServerSocket(0)
        var call = 0
        val t = thread {
            repeat(4) {
                server.accept().use { sock ->
                    val r = BufferedReader(InputStreamReader(sock.getInputStream()))
                    var len = 0
                    while (true) {
                        val line = r.readLine() ?: break
                        if (line.startsWith("Content-Length:", ignoreCase = true)) {
                            len = line.substringAfter(':').trim().toInt()
                        }
                        if (line.isEmpty()) break
                    }
                    if (len > 0) r.read(CharArray(len))
                    call++
                    if (call == 1) {
                        return@use // Drop TCP connection before HTTP response
                    }
                    val body = """{"error":{"code":"ErrorInvalidRecipients","message":"bad"}}"""
                    val w = OutputStreamWriter(sock.getOutputStream())
                    val status = when (call) {
                        2 -> "400 Bad Request"
                        3 -> "504 Gateway Timeout"
                        else -> "429 Too Many Requests"
                    }
                    w.write("HTTP/1.1 $status\r\nRetry-After: 120\r\nContent-Type: application/json\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body")
                    w.flush()
                }
            }
        }
        val graph = OutlookGraphClient(graphBaseUrl = "http://127.0.0.1:${server.localPort}")
        val msg = OutgoingMessage(
            from = MailAddress("", "a@outlook.com"),
            to = listOf(MailAddress("", "b@example.com")),
            subject = "Reliability",
            plainBody = "test"
        )
        val unknownOutcome = graph.sendMail("tok", ProxyConfig.DIRECT, msg)
        val failedOutcome = graph.sendMail("tok", ProxyConfig.DIRECT, msg)
        val timeout = graph.sendMail("tok", ProxyConfig.DIRECT, msg)
        val limited = graph.sendMail("tok", ProxyConfig.DIRECT, msg)
        t.join(2000)
        server.close()

        assertTrue("Expected Unknown on drop, got $unknownOutcome", unknownOutcome is SendOutcome.Unknown)
        assertTrue("Expected Failed on 400, got $failedOutcome", failedOutcome is SendOutcome.Failed)
        assertFalse((failedOutcome as SendOutcome.Failed).retryable)
        assertTrue(timeout is SendOutcome.Unknown)
        assertTrue(limited is SendOutcome.Failed && limited.retryable && limited.retryAfterMs == 120_000L)
    }
}
