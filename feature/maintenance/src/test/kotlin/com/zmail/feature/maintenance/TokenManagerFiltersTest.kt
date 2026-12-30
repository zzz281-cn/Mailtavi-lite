package com.zmail.feature.maintenance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TokenManagerFiltersTest {
    @Test
    fun accountFiltersMapToExpectedSqlModes() {
        assertEquals("ALL", TokenAccountFilter.ALL.sqlMode)
        assertEquals("HEALTHY", TokenAccountFilter.HEALTHY.sqlMode)
        assertEquals("EXPIRING", TokenAccountFilter.EXPIRING.sqlMode)
        assertEquals("UNKNOWN", TokenAccountFilter.UNKNOWN.sqlMode)
        assertEquals("FAILED", TokenAccountFilter.FAILED.sqlMode)
        assertEquals("NEEDS_AUTH", TokenAccountFilter.NEEDS_AUTH.sqlMode)
        assertEquals("DISABLED", TokenAccountFilter.DISABLED.sqlMode)
    }

    @Test
    fun historyOutcomeFiltersMapToExpectedSqlModes() {
        assertNull(TokenHistoryOutcomeFilter.ALL.sqlMode)
        assertEquals("SUCCESS", TokenHistoryOutcomeFilter.SUCCESS.sqlMode)
        assertEquals("FAILED", TokenHistoryOutcomeFilter.FAILED.sqlMode)
        assertEquals("AUTH_INVALID", TokenHistoryOutcomeFilter.AUTH_INVALID.sqlMode)
        assertEquals("SKIPPED", TokenHistoryOutcomeFilter.SKIPPED.sqlMode)
    }
}
