package com.zmail.feature.composer

import com.zmail.core.model.ComposeMode
import com.zmail.core.storage.DraftEntity
import com.zmail.core.storage.MessageEntity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ComposerThreadTest {
    private val parent = MessageEntity(id = 8, accountId = 1, folderId = 2, uid = 3, uidValidity = 4,
        messageId = "p@example.invalid", conversationId = "root@example.invalid",
        fromAddr = "a@example.invalid", subject = "Re: title", dateUtc = 1)
    private val draft = DraftEntity(accountId = 1, replyToMessageId = 8, mode = "REPLY")

    @Test fun replyAndReplyAllSurviveRepeatedDraftSaves() = runTest {
        for (mode in listOf(ComposeMode.REPLY, ComposeMode.REPLY_ALL)) {
            val direct = ComposerThread(mode, parent.id).withSource(parent)
            val restored = ComposerThread.restore(draft.copy(mode = mode.name)) { assertEquals(parent.id, it); parent }
            assertEquals(direct, restored)
            val saved = draft.copy(mode = restored.mode.name, replyToMessageId = restored.sourceId)
            val again = ComposerThread.restore(saved) { parent }
            assertEquals(direct, again)
            assertEquals("p@example.invalid", again.inReplyTo)
            assertEquals("<root@example.invalid> <p@example.invalid>", again.references)
        }
    }

    @Test fun newAndForwardDraftsNeverReuseReplyHeaders() = runTest {
        for (mode in listOf("NEW", "FORWARD", "unknown")) {
            val restored = ComposerThread.restore(draft.copy(mode = mode)) { error("unexpected lookup") }
            assertNull(restored.inReplyTo)
            assertNull(restored.references)
        }
    }

    @Test fun missingOriginalDoesNotInventThreadHeaders() = runTest {
        val restored = ComposerThread.restore(draft) { null }
        assertEquals(ComposeMode.REPLY, restored.mode)
        assertNull(restored.inReplyTo)
        assertNull(restored.references)
    }
}
