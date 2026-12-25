package com.zmail.core.sync

import com.zmail.core.model.MailProtocol
import com.zmail.core.storage.AccountEntity

private const val DELIMITER = "----"

internal sealed interface AccountTextExportLine {
    data class Exported(val line: String) : AccountTextExportLine
    data class Skipped(val email: String, val reason: String) : AccountTextExportLine
}

internal fun sanitizeExportField(name: String, value: String): String {
    require(DELIMITER !in value) { "${name}包含分隔符「----」，无法安全导出为文本，请改用 .zmailbak 加密备份" }
    require('\n' !in value && '\r' !in value) { "${name}包含换行符，无法安全导出为文本，请改用 .zmailbak 加密备份" }
    return value
}

internal fun AccountEntity.customImportLine(password: String): String {
    val safeEmail = sanitizeExportField("邮箱", email)
    val safePassword = sanitizeExportField("密码", password)
    val safeImapHost = sanitizeExportField("IMAP 主机", imapHost)
    val incoming = "$safeEmail$DELIMITER$safePassword$DELIMITER$safeImapHost$DELIMITER$imapPort"
    // Older accounts may not have a configured outgoing server.
    if (smtpHost.isBlank()) return incoming
    val safeSmtpHost = sanitizeExportField("SMTP 主机", smtpHost)
    return "$incoming$DELIMITER$safeSmtpHost$DELIMITER$smtpPort"
}

internal fun exportAccountSecretLine(
    account: AccountEntity,
    password: String,
    refreshToken: String?
): AccountTextExportLine = runCatching {
    when {
        account.protocol == MailProtocol.OUTLOOK_GRAPH.name && !refreshToken.isNullOrBlank() -> {
            val safeEmail = sanitizeExportField("邮箱", account.email)
            val safePassword = sanitizeExportField("密码", password)
            val safeClientId = sanitizeExportField("Client ID", account.clientId.orEmpty())
            val safeRt = sanitizeExportField("Refresh Token", refreshToken)
            AccountTextExportLine.Exported("$safeEmail$DELIMITER$safePassword$DELIMITER$safeClientId$DELIMITER$safeRt")
        }
        account.protocol == MailProtocol.OUTLOOK_GRAPH.name -> {
            AccountTextExportLine.Skipped(account.email, "缺少 Refresh Token，未导出可重导文本")
        }
        account.providerPreset == "custom" -> {
            AccountTextExportLine.Exported(account.customImportLine(password))
        }
        else -> {
            val safeEmail = sanitizeExportField("邮箱", account.email)
            val safePassword = sanitizeExportField("密码", password)
            AccountTextExportLine.Exported("$safeEmail$DELIMITER$safePassword")
        }
    }
}.getOrElse { err ->
    AccountTextExportLine.Skipped(account.email, err.message ?: "包含不支持的分隔符")
}
