package com.zmail.core.otp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OtpExtractorTest {
    @Test
    fun `extracts Chinese verification codes`() {
        assertEquals("482910", OtpExtractor.extract("安全验证", "【GitHub】您的验证码为：482910，5分钟内有效。"))
        assertEquals("839201", OtpExtractor.extract(null, "您的动态码是 839201，请勿泄露给他人。"))
        assertEquals("667788", OtpExtractor.extract("登录校验码: 667788", "请使用以上校验码完成登录。"))
    }

    @Test
    fun `extracts English verification codes`() {
        assertEquals("193847", OtpExtractor.extract("Your verification code", "Use verification code: 193847 to sign in."))
        assertEquals("G-559201", OtpExtractor.extract(null, "Your Google verification code is G-559201."))
        assertEquals("904122", OtpExtractor.extract("OTP is 904122", "Expires in 10 minutes."))
        assertEquals("818283", OtpExtractor.extract("Duck Login", "Your code is 818283"))
        assertEquals("554433", OtpExtractor.extract("Sign in", "Use code 554433 to continue."))
    }

    @Test
    fun `rejects years, prices, and order numbers`() {
        assertNull(OtpExtractor.extract("2026 年度账单", "订单号: 98765432，总金额 ￥1299。"))
        assertNull(OtpExtractor.extract("Newsletter 2025", "Thank you for subscribing in 2025!"))
    }
}
