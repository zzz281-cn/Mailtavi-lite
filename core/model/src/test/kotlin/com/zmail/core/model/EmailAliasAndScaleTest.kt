package com.zmail.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailAliasAndScaleTest {
    @Test
    fun `normalizes plus subaddresses and gmail equivalence`() {
        assertEquals("alice@gmail.com", EmailAliasResolver.normalizeBaseAddress("Alice+github@googlemail.com"))
        assertEquals("bob@outlook.com", EmailAliasResolver.normalizeBaseAddress("bob+shop@outlook.com"))

        assertTrue(
            EmailAliasResolver.matchesAddress(
                queryEmail = "alice+verify@googlemail.com",
                primaryEmail = "alice@gmail.com"
            )
        )
        assertTrue(
            EmailAliasResolver.matchesAddress(
                queryEmail = "billing+2026@corp.io",
                primaryEmail = "main@outlook.com",
                aliases = listOf("billing@corp.io")
            )
        )
        assertFalse(
            EmailAliasResolver.matchesAddress(
                queryEmail = "charlie@gmail.com",
                primaryEmail = "alice@gmail.com",
                aliases = listOf("bob@gmail.com")
            )
        )
    }

    @Test
    fun `batch import parser handles 1000 mixed accounts within budget`() {
        val text = buildString {
            for (i in 1..1000) {
                if (i % 2 == 0) {
                    appendLine("user$i@outlook.com----pass$i----24d9a0ed-8787-4584-883c-2fd79308940a----0.AXEA_TOKEN_$i")
                } else {
                    appendLine("user$i@qq.com----authcode$i")
                }
            }
        }
        val startMs = System.currentTimeMillis()
        val result = BatchImportParser.parse(text)
        val elapsedMs = System.currentTimeMillis() - startMs

        assertEquals(0, result.errors.size)
        assertEquals(1000, result.parsed.size)
        assertTrue("Expected parsing 1,000 accounts < 1500ms, took ${elapsedMs}ms", elapsedMs < 1500L)
    }
}
