package com.zmail.core.sync

import com.zmail.core.otp.OtpExtractor
import com.zmail.core.storage.MailRuleEntity
import com.zmail.core.storage.MessageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies consistency between OtpExtractor, MailRuleEngine, display helpers,
 * and hidden-HTML protection using synthetic fixtures only.
 */
class OtpRuleConsistencyTest {

    @Test
    fun `rules and display helper agree with extracted otp for korean and false positives`() {
        val rule = MailRuleEntity(
            id = 1L,
            name = "OTP Only",
            enabled = true,
            accountId = null,
            senderContains = "",
            subjectContains = "",
            requireOtpOnly = true,
            actionType = MailRuleAction.WEBHOOK.name,
            target = "https://mock.example.invalid/hook"
        )

        val koreanSubject = "062714 코드를 사용하여 로그인하세요"
        val koreanOtp = OtpExtractor.extract(koreanSubject, "안녕하세요.")
        assertEquals("062714", koreanOtp)
        val koreanMsg = MessageEntity(
            accountId = 1L,
            folderId = 1L,
            uid = 1L,
            uidValidity = 1L,
            fromAddr = "noreply@example.invalid",
            subject = koreanSubject,
            dateUtc = 1_700_000_000_000L,
            extractedOtp = koreanOtp
        )
        assertEquals("062714", OtpExtractor.forDisplay(koreanMsg.extractedOtp))
        assertTrue(MailRuleEngine.matchesRule(rule, 1L, koreanMsg))

        val promoSubject = "Use code 123456 to save 20% on your order"
        val promoOtp = OtpExtractor.extract(promoSubject, "Limited offer!")
        assertNull(promoOtp)
        val promoMsg = koreanMsg.copy(uid = 2L, subject = promoSubject, extractedOtp = promoOtp)
        assertNull(OtpExtractor.forDisplay(promoMsg.extractedOtp))
        assertFalse(MailRuleEngine.matchesRule(rule, 1L, promoMsg))
    }

    @Test
    fun `hidden html otp is ignored across extractor paths`() {
        val html = """
            <html><body>
              <div style="display:none">Your verification code is 999888</div>
              <p>Order #123456 confirmed. Thank you for shopping.</p>
            </body></html>
        """.trimIndent()
        assertNull(OtpExtractor.extractFromHtml("Order update", html, null))
        assertNull(OtpExtractor.extractDetailed("Order update", null, html))
    }
}
