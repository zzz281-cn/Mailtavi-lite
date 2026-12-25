package com.zmail.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchImportParserTest {
    @Test
    fun outlookImportPreservesLiteralPunctuation() {
        val client = "00000000-0000-4000-8000-000000000000"
        val samples = listOf("placeholder*value", "placeholder\\*value")
        for (sample in samples) {
            val result = BatchImportParser.parse("demo@outlook.com----dummy----$client----$sample")
            assertEquals(sample, result.parsed.single().refreshToken)
        }
    }

    @Test
    fun `parses outlook 4-column formats in either token order`() {
        val input = """
            # comment line
            alice@outlook.com----pass123----24d9a0ed-8787-4584-883c-2fd79308940a----0.AXEA_LONG_REFRESH_TOKEN_1
            bob@hotmail.com----pass456----0.AXEA_LONG_REFRESH_TOKEN_2----24d9a0ed-8787-4584-883c-2fd79308940b
        """.trimIndent()

        val result = BatchImportParser.parse(input)
        assertEquals(0, result.errors.size)
        assertEquals(2, result.parsed.size)

        val alice = result.parsed[0]
        assertEquals("alice@outlook.com", alice.email)
        assertEquals("24d9a0ed-8787-4584-883c-2fd79308940a", alice.clientId)
        assertEquals("0.AXEA_LONG_REFRESH_TOKEN_1", alice.refreshToken)
        assertEquals(MailProtocol.OUTLOOK_GRAPH, alice.protocol)

        val bob = result.parsed[1]
        assertEquals("bob@hotmail.com", bob.email)
        assertEquals("24d9a0ed-8787-4584-883c-2fd79308940b", bob.clientId)
        assertEquals("0.AXEA_LONG_REFRESH_TOKEN_2", bob.refreshToken)
    }

    @Test
    fun `parses standard and custom imap formats`() {
        val input = """
            user1@qq.com----authcode123
            user2@163.com----neteasecode
            custom@corp.io----secret----imap.corp.io----993
            badline
        """.trimIndent()

        val result = BatchImportParser.parse(input)
        assertEquals(3, result.parsed.size)
        assertEquals(1, result.errors.size)

        assertEquals("imap.qq.com", result.parsed[0].imapHost)
        assertTrue(result.parsed[1].preset.requiresImapId)
        assertEquals("imap.corp.io", result.parsed[2].imapHost)
        assertEquals(993, result.parsed[2].imapPort)
    }

    @Test
    fun `covers all 25 provider presets with complete metadata and smart detection`() {
        assertEquals(25, ProviderPreset.entries.size)
        assertEquals(10, ProviderPreset.byCategory(ProviderCategory.CN_PERSONAL).size)
        assertEquals(9, ProviderPreset.byCategory(ProviderCategory.INTERNATIONAL).size)
        assertEquals(6, ProviderPreset.byCategory(ProviderCategory.ENTERPRISE_CUSTOM).size)

        for (preset in ProviderPreset.entries) {
            assertTrue("${preset.name} missing setupHint", preset.setupHint.isNotBlank())
            assertTrue("${preset.name} missing setupSteps", preset.setupSteps.size >= 2)
            assertTrue("${preset.name} missing credentialLabel", preset.credentialLabel.isNotBlank())
            assertTrue("${preset.name} invalid imapPort", preset.imapPort in 1..65535)
            assertTrue("${preset.name} invalid smtpPort", preset.smtpPort in 1..65535)
            if (preset != ProviderPreset.CUSTOM_IMAP) {
                assertTrue("${preset.name} missing imapHost", preset.imapHost.isNotBlank())
                assertTrue("${preset.name} missing smtpHost", preset.smtpHost.isNotBlank())
            }
        }

        // Domain & regional auto-detection
        assertEquals(ProviderPreset.QQ, ProviderPreset.detectByEmail("a@qq.com"))
        assertEquals(ProviderPreset.FOXMAIL, ProviderPreset.detectByEmail("a@foxmail.com"))
        assertEquals(ProviderPreset.NETEASE_163, ProviderPreset.detectByEmail("a@163.com"))
        assertEquals(ProviderPreset.NETEASE_126, ProviderPreset.detectByEmail("a@126.com"))
        assertEquals(ProviderPreset.NETEASE_YEAH, ProviderPreset.detectByEmail("a@yeah.net"))
        assertEquals(ProviderPreset.MAIL_139, ProviderPreset.detectByEmail("a@139.com"))
        assertEquals(ProviderPreset.MAIL_189, ProviderPreset.detectByEmail("a@189.cn"))
        assertEquals(ProviderPreset.SINA, ProviderPreset.detectByEmail("a@sina.cn"))
        assertEquals(ProviderPreset.ALIMAIL, ProviderPreset.detectByEmail("a@aliyun.com"))
        assertEquals(ProviderPreset.GMAIL, ProviderPreset.detectByEmail("a@googlemail.com"))
        assertEquals(ProviderPreset.OUTLOOK, ProviderPreset.detectByEmail("a@outlook.jp"))
        assertEquals(ProviderPreset.OUTLOOK, ProviderPreset.detectByEmail("a@hotmail.de"))
        assertEquals(ProviderPreset.OUTLOOK, ProviderPreset.detectByEmail("a@live.cn"))
        assertEquals(ProviderPreset.ICLOUD, ProviderPreset.detectByEmail("a@me.com"))
        assertEquals(ProviderPreset.YAHOO, ProviderPreset.detectByEmail("a@yahoo.co.jp"))
        assertEquals(ProviderPreset.ZOHO, ProviderPreset.detectByEmail("a@zoho.com.cn"))
        assertEquals(ProviderPreset.FASTMAIL, ProviderPreset.detectByEmail("a@fastmail.fm"))
        assertEquals(ProviderPreset.YANDEX, ProviderPreset.detectByEmail("a@yandex.ru"))
        assertEquals(ProviderPreset.CUSTOM_IMAP, ProviderPreset.detectByEmail("a@mycompany.example"))

        // Regional & custom host suggestions
        assertEquals("imap.zoho.com.cn" to "smtp.zoho.com.cn", ProviderPreset.ZOHO.suggestedHostsForEmail("u@zoho.com.cn"))
        assertEquals("imap.zoho.com" to "smtp.zoho.com", ProviderPreset.ZOHO.suggestedHostsForEmail("u@zoho.com"))
        assertEquals("imap.acme.io" to "smtp.acme.io", ProviderPreset.CUSTOM_IMAP.suggestedHostsForEmail("u@acme.io"))

        // Space stripping only where safe (auth codes / app passwords)
        assertEquals("abcd1234efgh5678", ProviderPreset.GMAIL.normalizeCredential(" abcd 1234 efgh 5678 "))
        assertEquals("abcd1234efgh5678", ProviderPreset.QQ.normalizeCredential("abcd 1234 efgh 5678"))
        assertEquals("my pass word", ProviderPreset.CUSTOM_IMAP.normalizeCredential(" my pass word "))
    }

    @Test
    fun `parses 6-column custom smtp, alternate delimiters, space-stripped codes, and outlook 1-line helper`() {
        val sixCol = BatchImportParser.parse(
            """
            alice@corp.io----p w----imap.corp.io----143----smtp.corp.io----587
            badport@corp.io----pw----imap.corp.io----99999----smtp.corp.io----587
            """.trimIndent()
        )
        assertEquals(1, sixCol.parsed.size)
        assertEquals(1, sixCol.errors.size)
        assertEquals("imap.corp.io", sixCol.parsed[0].imapHost)
        assertEquals(143, sixCol.parsed[0].imapPort)
        assertEquals(false, sixCol.parsed[0].imapUseTls)
        assertEquals("smtp.corp.io", sixCol.parsed[0].smtpHost)
        assertEquals(587, sixCol.parsed[0].smtpPort)
        assertEquals(false, sixCol.parsed[0].smtpUseTls)

        // Alternate delimiters & Zoho CN auto-host & Gmail space-stripped password
        val csv = BatchImportParser.parse("g@gmail.com, abcd efgh ijkl mnop \nz@zoho.com.cn,pw123", delimiter = ",")
        assertEquals(0, csv.errors.size)
        assertEquals("abcdefghijklmnop", csv.parsed[0].password)
        assertEquals("imap.zoho.com.cn", csv.parsed[1].imapHost)
        assertEquals("smtp.zoho.com.cn", csv.parsed[1].smtpHost)

        val pipe = BatchImportParser.parse("u@189.cn|1122 3344", delimiter = "|")
        assertEquals(1, pipe.parsed.size)
        assertEquals("11223344", pipe.parsed[0].password)
        assertEquals("imap.189.cn", pipe.parsed[0].imapHost)

        // Tab & colon delimiters
        val tab = BatchImportParser.parse("u@sina.cn\t9988 7766", delimiter = "\t")
        assertEquals(1, tab.parsed.size)
        assertEquals("99887766", tab.parsed[0].password)

        val colon = BatchImportParser.parse("u@yandex.ru:aa bb cc", delimiter = ":")
        assertEquals(1, colon.parsed.size)
        assertEquals("aabbcc", colon.parsed[0].password)

        // Single Outlook line auto-parse helper
        val oneLine = BatchImportParser.parseSingleOutlookLine(
            "demo@outlook.com----pw----24d9a0ed-8787-4584-883c-2fd79308940a----0.AXEA_RT_SAMPLE"
        )
        assertTrue(oneLine != null)
        assertEquals("demo@outlook.com", oneLine?.email)
        assertEquals("0.AXEA_RT_SAMPLE", oneLine?.refreshToken)
        assertEquals(null, BatchImportParser.parseSingleOutlookLine("just@qq.com----auth"))
    }
}
