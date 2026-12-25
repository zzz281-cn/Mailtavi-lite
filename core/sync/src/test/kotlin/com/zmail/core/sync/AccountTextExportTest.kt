package com.zmail.core.sync

import com.zmail.core.model.BatchImportParser
import com.zmail.core.model.MailProtocol
import com.zmail.core.storage.AccountEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountTextExportTest {
    private val account = AccountEntity(
        email = "test@example.invalid", displayName = "Test", providerPreset = "custom",
        imapHost = "read.example.invalid", imapPort = 21143,
        smtpHost = "send.example.invalid", smtpPort = 21025
    )

    @Test fun preservesIndependentIncomingAndOutgoingServers() {
        val parsed = BatchImportParser.parse(account.customImportLine("demo")).parsed.single()
        assertEquals(account.imapHost, parsed.imapHost)
        assertEquals(account.imapPort, parsed.imapPort)
        assertEquals(account.smtpHost, parsed.smtpHost)
        assertEquals(account.smtpPort, parsed.smtpPort)
    }

    @Test fun missingOutgoingServerUsesLegacyFormat() {
        val line = account.copy(smtpHost = "").customImportLine("demo")
        assertEquals(4, line.split("----").size)
        assertEquals(1, BatchImportParser.parse(line).parsed.size)
    }

    @Test fun rejectsDelimiterAndNewlineInSecrets() {
        val delimRes = exportAccountSecretLine(account, "bad----pw", null)
        assertTrue(delimRes is AccountTextExportLine.Skipped)
        assertTrue((delimRes as AccountTextExportLine.Skipped).reason.contains("----"))

        val nlRes = exportAccountSecretLine(account, "bad\npw", null)
        assertTrue(nlRes is AccountTextExportLine.Skipped)
        assertTrue((nlRes as AccountTextExportLine.Skipped).reason.contains("换行符"))
    }

    @Test fun outlookGraphWithoutRefreshTokenIsExplicitlySkipped() {
        val outlook = account.copy(
            email = "user@outlook.invalid",
            providerPreset = "outlook",
            protocol = MailProtocol.OUTLOOK_GRAPH.name,
            clientId = "cid-1"
        )
        val skipped = exportAccountSecretLine(outlook, "pw", null)
        assertTrue(skipped is AccountTextExportLine.Skipped)
        assertTrue((skipped as AccountTextExportLine.Skipped).reason.contains("Refresh Token"))

        val exported = exportAccountSecretLine(outlook, "pw", "rt-demo-1")
        assertTrue(exported is AccountTextExportLine.Exported)
        assertEquals(
            "user@outlook.invalid----pw----cid-1----rt-demo-1",
            (exported as AccountTextExportLine.Exported).line
        )
    }
}
