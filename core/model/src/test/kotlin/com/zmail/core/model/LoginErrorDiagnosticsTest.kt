package com.zmail.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginErrorDiagnosticsTest {

    @Test
    fun interruptedConnectionHidesRawServerFragment() {
        val message = LoginErrorDiagnostics.diagnose(
            "\\n not found: limit=0 content=private-fragment", ProviderPreset.CUSTOM_IMAP
        )
        assertTrue(message.contains("连接提前断开"))
        assertTrue("private-fragment" !in message)
    }

    @Test
    fun detectsNewPresetsByEmail() {
        assertEquals(ProviderPreset.SOHU, ProviderPreset.detectByEmail("a@sohu.com"))
        assertEquals(ProviderPreset.GMX, ProviderPreset.detectByEmail("a@gmx.de"))
        assertEquals(ProviderPreset.MAIL_RU, ProviderPreset.detectByEmail("a@bk.ru"))
        assertTrue(ProviderPreset.byCategory(ProviderCategory.ENTERPRISE_CUSTOM).contains(ProviderPreset.EXMAIL_263))
        assertEquals(25, ProviderPreset.entries.size)
    }

    @Test
    fun parseSingleLineSupportsMultipleDelimitersAndRejectsMultiline() {
        val qq = BatchImportParser.parseSingleLine("12345@qq.com----abcd efgh ijkl mnop")
        assertNotNull(qq)
        assertEquals("12345@qq.com", qq!!.email)
        assertEquals("abcdefghijklmnop", qq.password)
        assertEquals(ProviderPreset.QQ, qq.preset)

        val colon = BatchImportParser.parseSingleLine("user@gmail.com:aaaa bbbb cccc dddd")
        assertNotNull(colon)
        assertEquals(ProviderPreset.GMAIL, colon!!.preset)
        assertEquals("aaaabbbbccccdddd", colon.password)

        val sixCol = BatchImportParser.parseSingleLine("u@corp.io----secret----imap.corp.io----993----smtp.corp.io----587")
        assertNotNull(sixCol)
        assertEquals("imap.corp.io", sixCol!!.imapHost)
        assertEquals(587, sixCol.smtpPort)
        assertEquals(false, sixCol.smtpUseTls)

        val outlook = BatchImportParser.parseSingleLine("a@outlook.com|pw|24d9a0ed-8787-4584-883c-2fd79308940a|M.C123_long_refresh_token")
        assertNotNull(outlook)
        assertEquals(MailProtocol.OUTLOOK_GRAPH, outlook!!.protocol)

        assertNull(BatchImportParser.parseSingleLine("a@qq.com----1\nb@qq.com----2"))
        assertNull(BatchImportParser.parseSingleLine("https://example.com:8443/path"))
    }

    @Test
    fun diagnosesCommonFailuresWithActionableHints() {
        assertTrue(LoginErrorDiagnostics.diagnose("Wrong version number", ProviderPreset.CUSTOM_IMAP).contains("SSL/TLS"))
        assertTrue(LoginErrorDiagnostics.diagnose("Proxy connection failed: 407", ProviderPreset.GMAIL).contains("代理"))
        assertTrue(LoginErrorDiagnostics.diagnose("UnknownHostException: imap.bad", ProviderPreset.CUSTOM_IMAP).contains("无法连接服务器"))
        assertTrue(LoginErrorDiagnostics.diagnose("invalid_grant: expired", ProviderPreset.OUTLOOK).contains("OAuth"))
        assertTrue(LoginErrorDiagnostics.diagnose("IMAP 登录失败: NO auth failed", ProviderPreset.QQ).contains("16 位客户端授权码"))
        assertTrue(LoginErrorDiagnostics.diagnose("535 5.7.8 BadCredentials", ProviderPreset.GMAIL).contains("两步验证"))
        assertTrue(LoginErrorDiagnostics.diagnose("535 auth error", ProviderPreset.ICLOUD).contains("App 专用密码"))
        assertTrue(LoginErrorDiagnostics.diagnose("535 auth failed", ProviderPreset.NETEASE_163).contains("网易客户端授权密码"))
    }
}
