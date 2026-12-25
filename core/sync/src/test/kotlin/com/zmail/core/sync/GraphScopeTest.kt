package com.zmail.core.sync

import com.zmail.core.graph.OAuthInvalidGrantException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class GraphScopeTest {
    @Test fun autoRemembersAndFallsBackOnlyForDeniedPermissions() = runTest {
        val attempted = mutableListOf<String?>()
        val result = requestGraphScope("AUTO", "READ") { value ->
            attempted.add(value)
            if (value?.endsWith(".default") != true) throw OAuthInvalidGrantException("denied", true)
            "ok"
        }
        assertEquals(listOf("offline_access Mail.Read", null, "https://graph.microsoft.com/.default"), attempted)
        assertEquals("DEFAULT" to "ok", result)
    }

    @Test fun revokedGrantIsNotRetried() = runTest {
        var calls = 0
        val result = runCatching {
            requestGraphScope<Unit>("AUTO", "FULL") { calls++; throw OAuthInvalidGrantException("expired") }
        }
        assertTrue(result.isFailure)
        assertEquals(1, calls)
    }

    @Test fun explicitReadNeverEscalates() = runTest {
        val attempted = mutableListOf<String?>()
        runCatching {
            requestGraphScope<Unit>("READ", "FULL") {
                attempted.add(it)
                throw OAuthInvalidGrantException("denied", true)
            }
        }
        assertEquals(listOf("offline_access Mail.Read"), attempted)
    }
}
