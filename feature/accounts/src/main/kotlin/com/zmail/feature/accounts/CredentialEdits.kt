package com.zmail.feature.accounts

import com.zmail.core.model.BatchImportParser
import com.zmail.core.model.ImportedAccountDraft

// Empty means leave the stored secret alone. A background refresh may have rotated it
// while the user was editing a name, group or other unrelated field.
internal fun changedSecret(input: String, initial: String): String =
    input.trim().takeUnless { it == initial.trim() }.orEmpty()

internal fun outlookLineForMailbox(input: String, mailbox: String): Result<ImportedAccountDraft?> {
    val text = input.trim()
    if ('\n' in text || '\r' in text) {
        return Result.failure(IllegalArgumentException("请只粘贴当前邮箱的一行授权信息"))
    }
    if ("----" !in text || '@' !in text.substringBefore("----")) return Result.success(null)
    val imported = BatchImportParser.parseSingleOutlookLine(text)
        ?: return Result.failure(IllegalArgumentException("授权信息不完整，已保留原有设置"))
    if (!imported.email.equals(mailbox.trim(), ignoreCase = true)) {
        return Result.failure(IllegalArgumentException("邮箱地址不匹配，已忽略此次粘贴"))
    }
    return Result.success(imported)
}
