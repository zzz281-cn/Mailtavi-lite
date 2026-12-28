package com.zmail.core.imap

import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ImapSnapshotTest {
    @Test fun incompleteResponsesAreNeverAuthoritativeEmptyFolders() {
        assertNull(ImapResponseParser.parseStatus(listOf(ImapLine("* STATUS INBOX (UIDVALIDITY 2 UIDNEXT 1)"))))
        assertNull(ImapResponseParser.parseStatus(listOf(ImapLine("* STATUS INBOX (UIDVALIDITY 2 UIDNEXT 1 MESSAGES 0 UNSEEN 2)"))))
        assertEquals(0, ImapResponseParser.parseStatus(listOf(
            ImapLine("* STATUS INBOX (UIDVALIDITY 2 UIDNEXT 1 MESSAGES 0 UNSEEN 0)")))!!.messages)
        assertTrue(runCatching { ImapResponseParser.parseExamine(listOf(ImapLine("* OK [UIDVALIDITY 1] valid"))) }.isFailure)
        assertTrue(runCatching { ImapResponseParser.parseExamine(listOf(ImapLine("* 0 EXISTS"))) }.isFailure)
        assertEquals(Triple(0, 7L, 0L), ImapResponseParser.parseExamine(
            listOf(ImapLine("* 0 EXISTS"), ImapLine("* OK [UIDVALIDITY 7] valid"))))
    }

    @Test fun searchMustMatchSelectedMailboxBeforeTheWindowIsTruncated() {
        val expected = listOf(9L, 5L)
        assertEquals(expected, ImapMailBackend.latestUids(listOf(3, 5, 9), 3, 10, 2))
        assertEquals(expected, ImapMailBackend.latestUids(listOf(5, 3, 9), 3, 0, 2))
        assertTrue(ImapMailBackend.latestUids(emptyList(), 0, 1, 50).isEmpty())
        listOf(listOf(2L, 3L), listOf(2L, 2L, 3L), listOf(0L, 2L, 3L), listOf(1L, 2L, 10L)).forEach {
            assertTrue(runCatching { ImapMailBackend.latestUids(it, 3, 10, 1) }.isFailure)
        }
    }

    @Test fun invalidQuotedParametersAreRejectedLocally() {
        listOf("first\rsecond", "first\nsecond", "name\u0000").forEach { value ->
            assertTrue(runCatching { ImapResponseParser.quoteImapString(value) }.isFailure)
        }
    }

    @Test fun overBudgetLiteralIsRejectedBeforeAllocation() {
        val source = Buffer().writeUtf8("* 1 FETCH (BODY[] {9223372036854775807}\r\n")
        val failure = runCatching { ImapResponseParser.readLineWithLiterals(source, 4096, longArrayOf(0L)) }
        assertTrue(failure.exceptionOrNull() is IOException)
    }
}
