package com.zmail.feature.accounts

import org.junit.Assert.*
import org.junit.Test

class CredentialEditsTest {
    private val mailbox = "one@outlook.invalid"
    private val line = "$mailbox----fixture----00000000-0000-0000-0000-000000000001----M.C123_fake_refresh_token"

    @Test fun untouchedSecretsDoNotOverwriteConcurrentRotation() {
        assertEquals("", changedSecret("fixture ", "fixture"))
        assertEquals("", changedSecret("", "fixture"))
        assertEquals("fresh", changedSecret(" fresh ", "fixture"))
    }

    @Test fun wrongMailboxAndMultipleLinesNeverReplaceFields() {
        assertTrue(outlookLineForMailbox(line, "two@outlook.invalid").isFailure)
        assertTrue(outlookLineForMailbox("$line\n$line", mailbox).isFailure)
        assertTrue(outlookLineForMailbox("$mailbox----invalid", mailbox).isFailure)
        assertEquals(mailbox, outlookLineForMailbox(line, mailbox.uppercase()).getOrThrow()!!.email)
        assertNull(outlookLineForMailbox("opaque-token", mailbox).getOrThrow())
    }
}
