package com.zmail.core.network

import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.ProxyType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import kotlin.concurrent.thread

class NetworkModuleTest {
    @Test
    fun `resolves 3-level proxy hierarchy and expands mail placeholder`() {
        val cfg = ProxyTemplateResolver.resolveProxyUrl(
            email = "John.Doe+tag@Outlook.com",
            accountProxyOverride = null,
            groupChainUrls = listOf(null, "socks5h://outlook.{mail}:tok@127.0.0.1:2260", "http://127.0.0.1:8080"),
            globalDefaultProxy = null
        )

        assertEquals(ProxyType.SOCKS5H, cfg.type)
        assertEquals("127.0.0.1", cfg.host)
        assertEquals(2260, cfg.port)
        assertEquals("outlook.johndoetag", cfg.username)
        assertEquals("tok", cfg.password)
    }

    @Test
    fun `socks5h fails closed and sends domain name ATYP 0x03`() {
        val server = ServerSocket(0)
        val port = server.localPort
        var receivedDomain = ""

        val t = thread {
            server.accept().use { client ->
                val inp = client.getInputStream()
                val out = client.getOutputStream()
                // greeting
                val ver = inp.read()
                val nmethods = inp.read()
                repeat(nmethods) { inp.read() }
                assertEquals(5, ver)
                out.write(byteArrayOf(0x05, 0x00))
                out.flush()

                // connect request
                val hdr = ByteArray(4)
                inp.read(hdr)
                assertEquals(0x03, hdr[3].toInt() and 0xFF) // ATYP_DOMAIN
                val len = inp.read()
                val domainBytes = ByteArray(len)
                inp.read(domainBytes)
                receivedDomain = String(domainBytes)
                inp.read(); inp.read() // port

                // reply success
                out.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0, 80))
                out.flush()
            }
        }

        val factory = RoutedSocketFactory(connectTimeoutMs = 3000, readTimeoutMs = 3000)
        val stream = factory.openTcp(
            targetHost = "imap.qq.com",
            targetPort = 993,
            proxy = ProxyConfig.parse("socks5h://127.0.0.1:$port")
        )
        stream.closeQuietly()
        t.join(2000)
        server.close()

        assertEquals("imap.qq.com", receivedDomain)
    }

    @Test
    fun `unreachable proxy fails closed without direct fallback`() {
        val closedPort = ServerSocket(0).use { it.localPort }
        val factory = RoutedSocketFactory(connectTimeoutMs = 1000, readTimeoutMs = 1000)
        var threwProxyError = false
        try {
            factory.openTcp(
                targetHost = "example.com",
                targetPort = 80,
                proxy = ProxyConfig.parse("socks5h://127.0.0.1:$closedPort")
            )
        } catch (_: ProxyConnectionException) {
            threwProxyError = true
        }
        assertTrue(threwProxyError)
    }

    @Test
    fun `rate limiter enforces cooldown`() = runTest {
        val limiter = BucketedRateLimiter(maxGlobalConcurrency = 4, maxPerBucketConcurrency = 2)
        limiter.recordCooldown("direct", "imap.qq.com", 5_000)
        var blocked = false
        try {
            limiter.withPermit("direct", "imap.qq.com") { Unit }
        } catch (_: RateLimitCooldownException) {
            blocked = true
        }
        assertTrue(blocked)
    }

    @Test
    fun `http connect tunnel preserves pipelined bytes after header terminator`() {
        val server = ServerSocket(0)
        val port = server.localPort
        val t = thread {
            server.accept().use { client ->
                val inp = client.getInputStream()
                val reqBuf = ByteArray(1024)
                inp.read(reqBuf)
                val out = client.getOutputStream()
                // Send 200 Connection Established immediately followed by pipelined server greeting bytes
                out.write("HTTP/1.1 200 Connection Established\r\nProxy-Agent: test\r\n\r\n* OK IMAP ready\r\n".toByteArray(Charsets.ISO_8859_1))
                out.flush()
            }
        }

        val factory = RoutedSocketFactory(connectTimeoutMs = 3000, readTimeoutMs = 3000)
        val stream = factory.openTcp(
            targetHost = "imap.example.com",
            targetPort = 143,
            proxy = ProxyConfig.parse("http://127.0.0.1:$port")
        )
        val greeting = stream.source.readUtf8LineStrict()
        stream.closeQuietly()
        t.join(2000)
        server.close()

        assertEquals("* OK IMAP ready", greeting)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects out of range explicit proxy port`() {
        ProxyConfig.parse("socks5h://127.0.0.1:99999")
    }
}
