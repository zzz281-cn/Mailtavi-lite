package com.zmail.core.graph

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets

class OutlookOAuthErrorTest {
    private fun withMockServer(
        statusLine: String,
        headers: Map<String, String> = emptyMap(),
        body: String,
        block: suspend (String) -> Unit
    ) = runTest {
        ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { ss ->
            val t = Thread {
                runCatching {
                    ss.accept().use { sock ->
                        val r = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
                        var len = 0
                        while (true) {
                            val line = r.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:", true)) {
                                len = line.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                        }
                        if (len > 0) r.read(CharArray(len))
                        val bytes = body.toByteArray(StandardCharsets.UTF_8)
                        val resp = buildString {
                            append("HTTP/1.1 $statusLine\r\n")
                            append("Content-Type: application/json\r\n")
                            append("Content-Length: ${bytes.size}\r\n")
                            headers.forEach { (k, v) -> append("$k: $v\r\n") }
                            append("Connection: close\r\n\r\n")
                        }
                        sock.getOutputStream().write(resp.toByteArray(StandardCharsets.UTF_8))
                        sock.getOutputStream().write(bytes)
                        sock.getOutputStream().flush()
                    }
                }
            }
            t.start()
            try {
                block("http://127.0.0.1:${ss.localPort}/token")
            } finally {
                t.join(2000)
            }
        }
    }

    @Test
    fun http429ParsesRetryAfterAndMarksRateLimited() = withMockServer(
        statusLine = "429 Too Many Requests",
        headers = mapOf("Retry-After" to "95"),
        body = """{"error":"temporarily_unavailable","error_description":"rate limit"}"""
    ) { url ->
        val client = OutlookOAuthClient(tokenEndpoint = url)
        val ex = runCatching { client.refreshToken(null, "rt-demo") }.exceptionOrNull()
        assertTrue(ex is OAuthHttpException)
        ex as OAuthHttpException
        assertEquals(429, ex.httpStatus)
        assertTrue(ex.isRateLimited)
        assertTrue(ex.isTransient)
        assertEquals(95_000L, ex.retryAfterMs)
    }

    @Test
    fun invalidGrantThrowsOAuthInvalidGrantWithoutLeakingTokens() = withMockServer(
        statusLine = "400 Bad Request",
        body = """{"error":"invalid_grant","error_description":"AADSTS700082 token expired refresh_token=superSecret"}"""
    ) { url ->
        val client = OutlookOAuthClient(tokenEndpoint = url)
        val ex = runCatching { client.refreshToken(null, "rt-demo") }.exceptionOrNull()
        assertTrue(ex is OAuthInvalidGrantException)
        ex as OAuthInvalidGrantException
        assertEquals("invalid_grant", ex.errorCode)
        assertFalse(ex.message.orEmpty().contains("superSecret"))
    }
}
