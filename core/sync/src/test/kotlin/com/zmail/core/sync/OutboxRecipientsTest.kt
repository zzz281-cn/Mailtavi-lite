package com.zmail.core.sync

import com.zmail.core.storage.OutboxQueueEntity
import org.junit.Assert.*
import org.junit.Test

class OutboxRecipientsTest {
    private val item = OutboxQueueEntity(accountId = 1, idempotencyKey = "test", mimeBlobKey = "test",
        state = "QUEUED", createdAt = 100, toSummary = "a@example.invalid, b@example.invalid")

    @Test fun neverFallBackToPossiblyTruncatedAddresses() {
        assertTrue(runCatching { item.copy(toSummary = "a".repeat(120)).smtpRecipients() }.isFailure)
        assertTrue(runCatching { item.copy(recipientsJson = "[").smtpRecipients() }.isFailure)
        assertEquals(listOf("a@example.invalid", "b@example.invalid"), item.smtpRecipients())
        assertEquals(listOf("c@example.invalid"),
            item.copy(recipientsJson = """["c@example.invalid"]""").smtpRecipients())
    }
}
