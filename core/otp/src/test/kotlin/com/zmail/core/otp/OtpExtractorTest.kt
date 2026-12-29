package com.zmail.core.otp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OtpExtractorTest {
    @Test fun koreanLoginCodesInCachedRowsAndNewMail() {
        assertEquals("062714", OtpExtractor.forList(null, "062714 코드를 사용하여 로그인하세요", "안녕하세요."))
        assertEquals("847219", OtpExtractor.extract("847219 코드로 로그인", null))
        assertEquals("082315", OtpExtractor.forList("", "이메일 확인", "인증 코드는 082315입니다."))
        assertEquals("7391", OtpExtractor.extract(null, "인증번호: 7391"))
        assertNull(OtpExtractor.extract("주문번호 123456", "상품 코드를 사용하여 할인받으세요"))
        assertNull(OtpExtractor.extract("Meta 계정에 조치가 필요합니다", "30일 이내에 조치를 취하세요"))
        assertNull(OtpExtractor.extract("123456789 코드를 사용하여 로그인", null))
    }

    @Test fun traditionalAndCachedCodes() {
        assertEquals("083719", OtpExtractor.forList(null, "確認您的電子郵件地址", "請輸入以下確認碼，確認碼 083719 如果你…"))
        assertEquals("739102", OtpExtractor.extract("", "驗證碼為 739102"))
        assertEquals("183710", OtpExtractor.forList("183710", "", "登入碼 843219"))
        assertNull(OtpExtractor.forList(null, "訂單", "訂單號 123456"))
    }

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
