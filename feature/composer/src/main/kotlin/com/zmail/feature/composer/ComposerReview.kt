package com.zmail.feature.composer

import com.zmail.core.model.ComposeMode
import com.zmail.core.storage.DraftEntity

private val attachmentHint = Regex(
    """见附件|查收附件|随信附|已附上|附上了|附件中|附件请查收|\b(?:please see attached|see the attachment|attached (?:is|are|the)|i(?:'ve| have) attached)\b""",
    RegexOption.IGNORE_CASE
)

internal fun ComposerSnapshot.sendWarnings(mode: ComposeMode): List<String> = buildList {
    if (subject.isBlank()) add("没有填写主题，收件人将看到「(无主题)」。")
    if (attachments.isNotEmpty()) return@buildList
    val written = if (mode == ComposeMode.NEW) body else body.substringBefore("--- 原始邮件 ---")
    if (written.isBlank() && mode != ComposeMode.FORWARD) {
        add(if (mode == ComposeMode.NEW) "没有填写正文，也没有添加附件。" else "还没有填写回复内容。")
    }
    if (attachmentHint.containsMatchIn(written) ||
        (mode == ComposeMode.NEW && attachmentHint.containsMatchIn(subject))) {
        add("邮件提到了附件，但还没有添加文件。")
    }
}

internal fun List<DraftEntity>.matchingDrafts(query: String): List<DraftEntity> {
    val term = query.trim()
    if (term.isEmpty()) return this
    return filter { draft ->
        draft.subject.contains(term, ignoreCase = true) ||
            draft.toJson.contains(term, ignoreCase = true) ||
            draft.ccJson.contains(term, ignoreCase = true) ||
            draft.bodyText.contains(term, ignoreCase = true)
    }
}
