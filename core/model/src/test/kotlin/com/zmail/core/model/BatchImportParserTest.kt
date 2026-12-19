package com.zmail.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchImportParserTest {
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
}
