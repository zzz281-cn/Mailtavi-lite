package com.zmail.core.sync

import org.junit.Assert.assertEquals
import org.junit.Test

class OutboxBackoffPolicyTest {
    @Test
    fun `exponential backoff scales from 15s and caps at 5 minutes`() {
        assertEquals(15_000L, OutboxCoordinator.backoffDelayMs(0))
        assertEquals(30_000L, OutboxCoordinator.backoffDelayMs(1))
        assertEquals(60_000L, OutboxCoordinator.backoffDelayMs(2))
        assertEquals(120_000L, OutboxCoordinator.backoffDelayMs(3))
        assertEquals(240_000L, OutboxCoordinator.backoffDelayMs(4))
        assertEquals(300_000L, OutboxCoordinator.backoffDelayMs(5))
        assertEquals(300_000L, OutboxCoordinator.backoffDelayMs(10))
    }
}
