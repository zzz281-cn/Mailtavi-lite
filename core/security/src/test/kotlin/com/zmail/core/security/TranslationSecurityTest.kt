package com.zmail.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationSecurityTest {

    @Test
    fun extractorStripsHiddenNodesScriptsStylesAndComments() {
        val html = """
            <html>
              <head><title>Secret Header</title><style>.x{color:red}</style></head>
              <body>
                <div class="preheader" style="display:none">Hidden preheader token</div>
                <span style="visibility:hidden">Invisible span</span>
                <span style="opacity:0">Zero opacity secret</span>
                <span style="font-size:0px">Tiny tracking text</span>
                <div aria-hidden="true">Screenreader hidden</div>
                <div hidden>HTML hidden attr</div>
                <!-- HTML comment secret -->
                <script>alert('xss')</script>
                <p>Hello, your order ORD-98765 is confirmed.</p>
                <p>Visit <a href="https://example.com/track">tracking page</a> for details.</p>
                <details><summary>Hidden quote</summary><p>Collapsed old message</p></details>
              </body>
            </html>
        """.trimIndent()

        val source = TranslationTextExtractor.extractFromHtml(html, subject = "  Order   Update  ")
        assertEquals("Order Update", source.subject)
        val joined = source.paragraphs.joinToString("\n")
        assertTrue(joined.contains("Hello, your order ORD-98765 is confirmed."))
        assertTrue(joined.contains("Visit tracking page for details."))
        assertFalse(joined.contains("Secret Header"))
        assertFalse(joined.contains("Hidden preheader"))
        assertFalse(joined.contains("Invisible span"))
        assertFalse(joined.contains("Zero opacity"))
        assertFalse(joined.contains("Tiny tracking"))
        assertFalse(joined.contains("Screenreader hidden"))
        assertFalse(joined.contains("HTML hidden attr"))
        assertFalse(joined.contains("comment secret"))
        assertFalse(joined.contains("alert"))
        assertFalse(joined.contains("Collapsed old message"))
        assertFalse(joined.contains("<p>"))
    }

    @Test
    fun extractorProducesDistinctHashAndMarksTruncationPartial() {
        val a = TranslationTextExtractor.extractFromPlainText("First paragraph.\n\nSecond paragraph.", "Subj")
        val b = TranslationTextExtractor.extractFromPlainText("First paragraph.\n\nChanged.", "Subj")
        assertNotEquals(a.contentHash, b.contentHash)
        assertFalse(a.isPartial)

        val giant = (1..150).joinToString("\n\n") { "Paragraph number $it with content." }
        val truncated = TranslationTextExtractor.extractFromPlainText(giant, "Big")
        assertTrue(truncated.isPartial)
        assertTrue(truncated.paragraphs.size <= TranslationTextExtractor.MAX_PARAGRAPHS)
    }

    @Test
    fun protectorRoundTripsSensitiveTokensAndDetectsCorruption() {
        val original = "Hi alice@example.com, your verification code is 482910. " +
            "Order ORD-2026-8812 (#99887) is ready at https://shop.example.com/order?id=1. " +
            "Ref: 550e8400-e29b-41d4-a716-446655440000."
        val protected = SensitiveTokenProtector.protect(original, explicitOtp = "482910")

        assertFalse(protected.text.contains("alice@example.com"))
        assertFalse(protected.text.contains("482910"))
        assertFalse(protected.text.contains("ORD-2026-8812"))
        assertFalse(protected.text.contains("#99887"))
        assertFalse(protected.text.contains("https://shop.example.com/order?id=1"))
        assertFalse(protected.text.contains("550e8400-e29b-41d4-a716-446655440000"))
        assertTrue(protected.text.contains("[[ZM_0]]"))

        val restored = SensitiveTokenProtector.restore(protected.text, protected)
        assertTrue(restored.ok)
        assertEquals(original, restored.text)

        // Missing token must fail cleanly
        val dropped = protected.text.replace("[[ZM_0]]", "")
        val droppedRes = SensitiveTokenProtector.restore(dropped, protected)
        assertFalse(droppedRes.ok)
        assertTrue(droppedRes.missingTokens.contains("[[ZM_0]]"))

        // Duplicated token must fail cleanly
        val dup = protected.text + " [[ZM_0]]"
        val dupRes = SensitiveTokenProtector.restore(dup, protected)
        assertFalse(dupRes.ok)
        assertTrue(dupRes.duplicatedTokens.contains("[[ZM_0]]"))

        // Mutated placeholder must fail cleanly
        val mutated = protected.text.replace("[[ZM_0]]", "[[ZM_ZERO]]")
        val mutRes = SensitiveTokenProtector.restore(mutated, protected)
        assertFalse(mutRes.ok)
        assertTrue(mutRes.unexpectedTokens.isNotEmpty())
    }

    @Test
    fun protectorAvoidsPrefixCollisionWithExistingText() {
        val original = "Literal [[ZM_0]] and email bob@example.org"
        val protected = SensitiveTokenProtector.protect(original)
        assertNotEquals("ZM", protected.tokenPrefix)
        val restored = SensitiveTokenProtector.restore(protected.text, protected)
        assertTrue(restored.ok)
        assertEquals(original, restored.text)
    }

    @Test
    fun chunkerRespectsMaxCharsAndSplitsLongParagraphs() {
        val short = listOf("Para one.", "Para two.")
        val shortChunks = TranslationChunker.chunk(short, maxChars = 200)
        assertEquals(1, shortChunks.size)
        assertEquals(2, shortChunks[0].units.size)

        val longPara = (1..40).joinToString(" ") { "This is sentence number $it with enough words." }
        val longChunks = TranslationChunker.chunk(listOf(longPara), maxChars = 300)
        assertTrue(longChunks.size >= 4)
        assertTrue(longChunks.all { c -> c.units.all { it.paragraphIndex == 0 && it.text.length <= 300 } })
    }

    @Test
    fun extractorStripsCssClassAndIdHiddenNodesWithoutDroppingMediaVisibleText() {
        val html = """
            <html>
              <head>
                <style>
                  /* comment */
                  .secret-note { display: none !important; }
                  #tracking-box { visibility: hidden; }
                  .tiny { font-size: 0px; }
                  .clipped { max-height: 0; overflow: hidden; }
                  @media print { .keep-on-screen { display: none; } }
                </style>
              </head>
              <body>
                <div class="secret-note">CSS class hidden secret</div>
                <span id="tracking-box">CSS id hidden secret</span>
                <p class="tiny">Zero font class secret</p>
                <div class="clipped">Clipped zero height secret</div>
                <span class="sr-only">Screen reader only secret</span>
                <div class="visually-hidden">Visually hidden secret</div>
                <p class="keep-on-screen">Visible email content stays intact.</p>
                <div style="text-indent: -9999px">Offscreen indented secret</div>
              </body>
            </html>
        """.trimIndent()
        val src = TranslationTextExtractor.extractFromHtml(html, "Subject")
        val text = src.paragraphs.joinToString("\n")
        assertTrue(text.contains("Visible email content stays intact."))
        assertFalse(text.contains("CSS class hidden secret"))
        assertFalse(text.contains("CSS id hidden secret"))
        assertFalse(text.contains("Zero font class secret"))
        assertFalse(text.contains("Clipped zero height secret"))
        assertFalse(text.contains("Screen reader only secret"))
        assertFalse(text.contains("Visually hidden secret"))
        assertFalse(text.contains("Offscreen indented secret"))
    }

    @Test
    fun splitPreservingTokensIsolatesSensitiveLiteralsVerbatim() {
        val input = "Code 482910 for order ORD-2026-8812. Track https://shop.example.invalid/track/8812, email ops@example.invalid."
        val segments = SensitiveTokenProtector.splitPreservingTokens(input, explicitOtp = "482910")
        assertEquals(input, segments.joinToString("") { it.text })
        val protectedTexts = segments.filter { it.isProtected }.map { it.text }.toSet()
        assertTrue("482910" in protectedTexts)
        assertTrue("ORD-2026-8812" in protectedTexts)
        assertTrue("https://shop.example.invalid/track/8812" in protectedTexts)
        assertTrue("ops@example.invalid" in protectedTexts)
        val unprotected = segments.filterNot { it.isProtected }.joinToString(" ") { it.text }
        assertFalse(unprotected.contains("https://"))
        assertFalse(unprotected.contains("482910"))
        assertFalse(unprotected.contains("ORD-2026-8812"))
        assertFalse(unprotected.contains("ops@example.invalid"))
    }
}
