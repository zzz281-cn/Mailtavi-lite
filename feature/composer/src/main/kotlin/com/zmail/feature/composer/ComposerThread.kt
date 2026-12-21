package com.zmail.feature.composer

import com.zmail.core.model.ComposeMode
import com.zmail.core.storage.DraftEntity
import com.zmail.core.storage.MessageEntity

internal data class ComposerThread(
    val mode: ComposeMode,
    val sourceId: Long?,
    val inReplyTo: String? = null,
    val references: String? = null
) {
    fun withSource(source: MessageEntity?): ComposerThread {
        if (mode != ComposeMode.REPLY && mode != ComposeMode.REPLY_ALL) return this
        val parent = source?.messageId?.trim()?.trim('<', '>')?.takeIf { it.isNotBlank() } ?: return this
        val root = source.conversationId?.trim()?.trim('<', '>')
            ?.takeIf { '@' in it && !it.startsWith("subj:") && it != parent }
        val refs = listOfNotNull(root, parent).joinToString(" ") { "<$it>" }
        return copy(inReplyTo = parent, references = refs)
    }

    companion object {
        suspend fun restore(draft: DraftEntity, find: suspend (Long) -> MessageEntity?): ComposerThread {
            val mode = ComposeMode.entries.firstOrNull { it.name == draft.mode } ?: ComposeMode.NEW
            val id = draft.replyToMessageId?.takeIf { it > 0 && mode != ComposeMode.NEW }
            val thread = ComposerThread(mode, id)
            return if (id != null && mode != ComposeMode.FORWARD) thread.withSource(find(id)) else thread
        }
    }
}
