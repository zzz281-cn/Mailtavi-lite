package com.zmail.feature.composer

import com.zmail.core.storage.DraftEntity
import org.junit.Assert.*
import org.junit.Test

class DraftStateTest {
    @Test fun blankWithSenderIsStillEmpty() {
        val blank = ComposerSnapshot(sender = 1, subject = " ", body = "\n")
        assertFalse(blank.hasContent)
        assertFalse(blank.changedFrom(ComposerSnapshot()))
    }

    @Test fun removedDraftAndClearedEditorBothNeedProtection() {
        val saved = ComposerSnapshot(body = "keep")
        assertTrue(saved.changedFrom(ComposerSnapshot()))
        assertTrue(ComposerSnapshot().changedFrom(saved))
        assertFalse(saved.changedFrom(saved))
    }

    @Test fun accountSwitchCountsAsAnEdit() {
        val saved = ComposerSnapshot(sender = 1, subject = "meeting")
        assertTrue(saved.copy(sender = 2).changedFrom(saved))
    }

    @Test fun replacingSameSizeFileCountsAsAnEdit() {
        val file = ComposerAttachmentItem("note", "text/plain", byteArrayOf(1))
        val saved = ComposerSnapshot(attachments = listOf(file))
        assertTrue(saved.hasContent)
        assertTrue(saved.copy(attachments = listOf(file.copy(bytes = byteArrayOf(2)))).changedFrom(saved))
    }

    @Test fun draftTitleFallsBackToFirstNonblankLineOrAttachment() {
        val draft = DraftEntity(accountId = 1, bodyText = "\n First line\nsecond")
        assertEquals("First line", draft.previewTitle())
        assertEquals("附件草稿", draft.copy(bodyText = "", attachmentsJson = "[{}]").previewTitle())
        assertEquals("Meeting", draft.copy(subject = "Meeting").previewTitle())
    }
}
