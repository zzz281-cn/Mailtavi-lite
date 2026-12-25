package com.zmail.core.sync

import com.zmail.core.storage.AccountEntity
import org.junit.Assert.*
import org.junit.Test

class AttachmentPolicyTest {
    @Test fun autoUsesTheRenewedImapGrantForSending() {
        val renewed = outlook.copy(preferredChannel = "AUTO", tokenScopePref = "IMAP")
        assertEquals(AttachmentPolicy.SMTP, AttachmentPolicy.forAccount(renewed))
        assertEquals(AttachmentPolicy.GRAPH, AttachmentPolicy.forAccount(renewed.copy(preferredChannel = "GRAPH")))
    }

    private val outlook = AccountEntity(email = "test@example.com", displayName = "Test",
        providerPreset = "OUTLOOK", protocol = "OUTLOOK_GRAPH", imapHost = "example.com")

    @Test fun graphRejectsOversizeBeforeEnqueueIncludingAutoChannel() {
        for (channel in listOf("AUTO", "GRAPH")) {
            val policy = AttachmentPolicy.forAccount(outlook.copy(preferredChannel = channel))
            assertEquals(AttachmentPolicy.GRAPH, policy)
            policy.validate(3L * 1024 * 1024)
            assertThrows(IllegalArgumentException::class.java) { policy.validate(3L * 1024 * 1024 + 1) }
        }
    }

    @Test fun smtpAndOutlookFallbackAllowTwentyMegabytes() {
        for (account in listOf(outlook.copy(preferredChannel = "IMAP"), outlook.copy(protocol = "IMAP_SMTP"))) {
            val policy = AttachmentPolicy.forAccount(account)
            assertEquals(AttachmentPolicy.SMTP, policy)
            policy.validate(20L * 1024 * 1024)
            assertThrows(IllegalArgumentException::class.java) { policy.validate(20L * 1024 * 1024 + 1) }
        }
    }
}
