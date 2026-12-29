package com.zmail.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityModuleTest {
    @Test fun largeInlineImagesEvictOldestResourcesWithoutLosingCurrentPage() {
        val store = BodyTokenStore(maxEntries = 4, maxResourceBytes = 10)
        fun page(id: String, size: Int) = BodyResourceBinding(id, 1L, ByteArray(1), emptyList(),
            mapOf("image" to ("image/png" to ByteArray(size))), emptyList())
        store.put(page("a", 4))
        store.put(page("b", 4))
        assertNotNull(store.get("a"))
        store.put(page("c", 4))
        assertNull(store.get("b"))
        assertNotNull(store.get("a"))
        store.put(page("current", 20))
        assertNull(store.get("a"))
        assertNull(store.get("c"))
        assertNotNull(store.get("current"))
    }

    @Test
    fun `strips xss scripts, event handlers, and blocks remote images`() {
        val raw = """
            <div>
              <script>alert(1)</script>
              <p onclick="evil()">Hello</p>
              <iframe src="https://evil.com"></iframe>
              <img src="https://tracker.example.com/pixel.png" />
              <a href="https://github.com">GitHub</a>
              <a href="javascript:alert(2)">Bad</a>
            </div>
        """.trimIndent()

        val result = HtmlSanitizer.sanitize(raw, token = "tok123", allowRemoteImages = false)
        assertFalse(result.html.contains("<script", ignoreCase = true))
        assertFalse(result.html.contains("<iframe", ignoreCase = true))
        assertFalse(result.html.contains("onclick", ignoreCase = true))
        assertFalse(result.html.contains("javascript:", ignoreCase = true))
        assertTrue(result.hasBlockedRemoteImages)
        assertTrue(result.html.contains("data-zmail-remote-src=\"https://tracker.example.com/pixel.png\""))
        assertEquals(listOf("https://github.com"), result.allowedLinks)
        assertTrue(result.html.contains("${HtmlSanitizer.BODY_ORIGIN}/link/tok123/0"))
    }

    @Test
    fun `folds trailing reply quotes without js`() {
        val raw = """
            <p>Sounds great, let's ship it.</p>
            <div class="gmail_quote">Previous message content here</div>
        """.trimIndent()

        val result = HtmlSanitizer.sanitize(raw, token = "tok456", subject = "Re: Launch")
        assertTrue(result.html.contains("<details class=\"zmail-quote\">"))
        assertTrue(result.html.contains("<summary>显示引用内容</summary>"))
    }

    @Test
    fun `does not fold forwarded emails`() {
        val raw = """
            <p>FYI</p>
            <div class="gmail_quote">Forwarded content</div>
        """.trimIndent()

        val result = HtmlSanitizer.sanitize(raw, token = "tok789", subject = "Fwd: Launch")
        assertFalse(result.html.contains("<details class=\"zmail-quote\">"))
    }

    @Test
    fun `body token store resolves links and respects removal`() {
        val store = BodyTokenStore(maxEntries = 2)
        val token = store.generateToken()
        store.put(
            BodyResourceBinding(
                token = token,
                messageId = 42L,
                htmlBytes = "<p>ok</p>".toByteArray(),
                allowedLinks = listOf("https://example.org"),
                cidResources = emptyMap(),
                remoteImageUrls = emptyList()
            )
        )
        assertNotNull(store.get(token))
        assertEquals("https://example.org", store.resolveLink(token, 0))
        assertNull(store.resolveLink(token, 1))
        store.remove(token)
        assertNull(store.get(token))
    }

    @Test
    fun `preserves style combinators and strips spaced url inline style`() {
        val raw = """
            <style>div > p { color: red; }</style>
            <div style="background: url (https://evil.com/pixel.png)">hi</div>
            <p style="color: blue;">ok</p>
        """.trimIndent()

        val result = HtmlSanitizer.sanitize(raw, token = "tok_css")
        assertTrue("Expected '>' combinator to remain unescaped", result.html.contains("div > p"))
        assertFalse(result.html.contains("evil.com"))
        assertTrue(result.html.contains("color: blue"))
    }

    @Test
    fun `derived plainText strips hidden html decoys`() {
        val raw = """
            <html><body>
              <div style="display:none">Your verification code: 498735</div>
              <span style="visibility:hidden">OTP: 888777</span>
              <p style="opacity:0">Login code: 666555</p>
              <!-- Auth code: 111222 -->
              <p>Welcome to the newsletter.</p>
            </body></html>
        """.trimIndent()
        val result = HtmlSanitizer.sanitize(raw, token = "tok_hidden", subject = "Login")
        assertEquals("Welcome to the newsletter.", result.plainText)
        assertFalse(result.plainText.contains("498735"))
        assertFalse(result.plainText.contains("888777"))
        assertFalse(result.plainText.contains("666555"))
        assertFalse(result.plainText.contains("111222"))

        val hiddenOnly = "<div style='display:none'>Your verification code: 498735</div>"
        assertEquals("", HtmlSanitizer.sanitize(hiddenOnly, token = "tok_hidden_only", subject = "Login").plainText)
    }
}
