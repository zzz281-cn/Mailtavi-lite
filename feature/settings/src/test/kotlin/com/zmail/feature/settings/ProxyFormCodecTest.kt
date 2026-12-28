package com.zmail.feature.settings

import com.zmail.core.model.ProxyType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyFormCodecTest {

    @Test
    fun `round trips socks5h socks5 and http with mail placeholder and special chars`() {
        val socks5h = ProxyFormState(
            protocol = ProxyType.SOCKS5H,
            host = "proxy.example.com",
            port = "2260",
            username = "user.{mail}",
            password = "p@ss:word%1"
        )
        val url = ProxyFormCodec.formatToUrl(socks5h).getOrThrow()
        assertTrue(url.startsWith("socks5h://"))
        assertTrue("{mail}" in url)
        val parsed = ProxyFormCodec.parseToForm(url).getOrThrow()
        assertEquals(socks5h, parsed)

        val socks5 = ProxyFormState(ProxyType.SOCKS5, "127.0.0.1", "1080", "", "")
        assertEquals("socks5://127.0.0.1:1080", ProxyFormCodec.formatToUrl(socks5).getOrThrow())
        assertEquals(socks5, ProxyFormCodec.parseToForm("socks5://127.0.0.1:1080").getOrThrow())

        val http = ProxyFormState(ProxyType.HTTP, "10.0.0.2", "8080", "alice", "sec ret")
        val httpUrl = ProxyFormCodec.formatToUrl(http).getOrThrow()
        assertEquals("http://alice:sec%20ret@10.0.0.2:8080", httpUrl)
        assertEquals(http, ProxyFormCodec.parseToForm(httpUrl).getOrThrow())
    }

    @Test
    fun httpsProxyRetainsTlsAndLiteralPlusInPassword() {
        val raw = "https://user:a+b@proxy.example.invalid"
        val parsed = ProxyFormCodec.parseToForm(raw).getOrThrow()
        assertEquals(ProxyType.HTTPS, parsed.protocol)
        assertEquals("443", parsed.port)
        assertEquals("a+b", parsed.password)
        assertEquals("https://user:a%2Bb@proxy.example.invalid:443", ProxyFormCodec.formatToUrl(parsed).getOrThrow())
        assertEquals("HTTPS · proxy.example.invalid:443 · 已含认证", ProxyFormCodec.maskedSummary(raw))
    }

    @Test
    fun `handles ipv6 hosts and rejects invalid host or port`() {
        val ipv6 = ProxyFormState(ProxyType.SOCKS5H, "2001:db8::1", "1080")
        val url = ProxyFormCodec.formatToUrl(ipv6).getOrThrow()
        assertEquals("socks5h://[2001:db8::1]:1080", url)
        val parsed = ProxyFormCodec.parseToForm(url).getOrThrow()
        assertEquals("[2001:db8::1]", parsed.host)
        assertEquals("1080", parsed.port)

        assertTrue(ProxyFormCodec.formatToUrl(ProxyFormState(host = "")).isFailure)
        assertTrue(ProxyFormCodec.formatToUrl(ProxyFormState(host = "bad host")).isFailure)
        assertTrue(ProxyFormCodec.formatToUrl(ProxyFormState(host = "127.0.0.1", port = "0")).isFailure)
        assertTrue(ProxyFormCodec.formatToUrl(ProxyFormState(host = "127.0.0.1", port = "70000")).isFailure)
        assertTrue(ProxyFormCodec.formatToUrl(ProxyFormState(protocol = ProxyType.DIRECT, host = "127.0.0.1", port = "1080")).isFailure)
    }

    @Test
    fun `maskedSummary never exposes password`() {
        assertEquals("默认直连", ProxyFormCodec.maskedSummary(""))
        val summary = ProxyFormCodec.maskedSummary("socks5h://lin.{mail}:SuperSecret99@127.0.0.1:2260")
        assertEquals("SOCKS5H · 127.0.0.1:2260 · 已含认证", summary)
        assertFalse(summary.contains("SuperSecret99"))
    }
}
