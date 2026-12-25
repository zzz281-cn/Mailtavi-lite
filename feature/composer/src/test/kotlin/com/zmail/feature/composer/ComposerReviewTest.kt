package com.zmail.feature.composer

import com.zmail.core.model.ComposeMode
import com.zmail.core.storage.DraftEntity
import org.junit.Assert.*
import org.junit.Test

class ComposerReviewTest {
    @Test fun emptyMailCombinesWarnings() {
        assertEquals(2, ComposerSnapshot().sendWarnings(ComposeMode.NEW).size)
    }

    @Test fun missingFileReminderHonorsAttachments() {
        for (text in listOf("报价请见附件", "Please see attached")) {
            val mail = ComposerSnapshot(subject = "报价", body = text)
            assertEquals(1, mail.sendWarnings(ComposeMode.NEW).size)
            val file = ComposerAttachmentItem("报价", "text/plain", byteArrayOf(1))
            assertTrue(mail.copy(attachments = listOf(file)).sendWarnings(ComposeMode.NEW).isEmpty())
        }
    }

    @Test fun quotedTextAndSubjectAreNotAttachmentPromises() {
        val reply = ComposerSnapshot(subject = "Re: 见附件", body = "收到\n--- 原始邮件 ---\n请查收附件")
        assertTrue(reply.sendWarnings(ComposeMode.REPLY_ALL).isEmpty())
        val quotedOnly = reply.copy(body = "\n--- 原始邮件 ---\n请查收附件")
        assertEquals(1, quotedOnly.sendWarnings(ComposeMode.REPLY).size)
        assertTrue(quotedOnly.sendWarnings(ComposeMode.FORWARD).isEmpty())
    }

    @Test fun draftSearchMatchesAllFieldsAndKeepsOrder() {
        val items = listOf(
            DraftEntity(accountId = 1, subject = "Review"),
            DraftEntity(accountId = 2, bodyText = "稿件 review"),
            DraftEntity(accountId = 3, ccJson = "REVIEW@example.invalid"),
            DraftEntity(accountId = 4, toJson = "review@example.invalid"),
            DraftEntity(accountId = 5, subject = "Other")
        )
        assertEquals(items.take(4), items.matchingDrafts(" Review "))
        assertEquals(items, items.matchingDrafts(" "))
        assertTrue(items.matchingDrafts("不存在").isEmpty())
    }
}
