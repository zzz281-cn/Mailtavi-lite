package com.zmail.feature.inbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InboxBackTest {
    private val mailbox = InboxScope.Account(7, "test@example.invalid", 1, "INBOX")

    @Test fun libraryOriginSurvivesChangingFolders() {
        val account = mailbox.copy(fromLibrary = true)
        assertEquals(InboxBackTarget.LIBRARY, account.backTarget())
        assertEquals(InboxBackTarget.LIBRARY, account.copy(folderId = 2, folderName = "Sent").backTarget())
    }

    @Test fun drawerReturnsToUnifiedInbox() {
        assertEquals(InboxBackTarget.UNIFIED, mailbox.backTarget())
        assertEquals(InboxBackTarget.UNIFIED, InboxScope.Group(7, "Test").backTarget())
    }

    @Test fun unifiedRootLetsAndroidHandleBack() {
        assertNull(InboxScope.UnifiedP0.backTarget())
    }
}
