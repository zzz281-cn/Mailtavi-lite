package com.zmail.core.sync

import com.zmail.core.graph.OAuthInvalidGrantException
import com.zmail.core.model.OutlookGrant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class RefreshChannelTest {
    @Test fun autoReusesLastWorkingResource() = runTest {
        assertEquals("IMAP" to true, refreshChannel("AUTO", "IMAP") { it })
        assertEquals("GRAPH" to false, refreshChannel("GRAPH", "IMAP") { it })
    }

    @Test fun autoRetriesOnlyOnExplicitScopeFailure() = runTest {
        val calls = mutableListOf<Boolean>()
        val result = refreshChannel("AUTO", "AUTO") { imap ->
            calls.add(imap)
            if (!imap) throw OAuthInvalidGrantException("scope", true)
            "success"
        }
        assertEquals(listOf(false, true), calls)
        assertEquals("IMAP" to "success", result)
    }

    @Test fun fixedResourceAndRevokedTokenDoNotRetry() = runTest {
        for ((channel, error) in listOf(
            "AUTO" to OAuthInvalidGrantException("expired"), "AUTO" to IOException("network"),
            "GRAPH" to OAuthInvalidGrantException("scope", true), "IMAP" to OAuthInvalidGrantException("scope", true)
        )) {
            var calls = 0
            val result = runCatching { refreshChannel<Unit>(channel, "AUTO") { calls++; throw error } }
            assertSame(error, result.exceptionOrNull())
            assertEquals(1, calls)
        }
    }

    @Test fun oldStoredMessagesAreReadableWithoutGuessingFromCodeAlone() {
        val old = "授权失效 (invalid_grant): AADSTS70000: The request was denied because one or more scopes requested are unauthorized or expired."
        assertTrue(OutlookGrant.scopeDenied(old))
        assertEquals(OutlookGrant.SCOPE_HINT, OutlookGrant.displayError(old))
        assertFalse(OutlookGrant.scopeDenied("invalid_grant AADSTS70000"))
    }

    @Test fun mismatchedBrowserAccountCannotOverwriteAuthorization() {
        assertTrue(runCatching { resolveAuthorizedEmail("a@example.invalid", "b@example.invalid", false) }.isFailure)
        assertTrue(runCatching { resolveAuthorizedEmail("a@example.invalid", null, false) }.isFailure)
        assertEquals("a@example.invalid", resolveAuthorizedEmail(" A@example.invalid ", "a@example.invalid", false))
    }
}
