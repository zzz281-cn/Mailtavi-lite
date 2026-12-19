package com.zmail.core.model

data class ImportedAccountDraft(
    val email: String,
    val password: String?,
    val clientId: String?,
    val refreshToken: String?,
    val preset: ProviderPreset,
    val imapHost: String,
    val imapPort: Int,
    val imapUseTls: Boolean,
    val smtpHost: String,
    val smtpPort: Int,
    val smtpUseTls: Boolean,
    val protocol: MailProtocol
)

data class ImportLineError(
    val lineNumber: Int,
    val rawLine: String,
    val reason: String
)

data class BatchImportResult(
    val parsed: List<ImportedAccountDraft>,
    val errors: List<ImportLineError>
)

/**
 * Parses bulk account imports compatible with `outlookEmail` and standard IMAP formats:
 * 1) email----password----client_id----refresh_token
 * 2) email----password----refresh_token----client_id
 * 3) email----password_or_auth_code
 * 4) email----password----imap_host----imap_port
 */
object BatchImportParser {
    private val EMAIL_REGEX = Regex("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}$")
    private val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    fun parse(rawText: String, delimiter: String = "----"): BatchImportResult {
        val parsed = mutableListOf<ImportedAccountDraft>()
        val errors = mutableListOf<ImportLineError>()

        rawText.lineSequence().forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEachIndexed
            val lineNum = idx + 1

            val parts = trimmed.split(delimiter).map { it.trim() }
            if (parts.size < 2) {
                errors += ImportLineError(lineNum, trimmed, "格式不正确，至少需要 邮箱${delimiter}密码或令牌")
                return@forEachIndexed
            }

            val email = parts[0]
            if (!EMAIL_REGEX.matches(email)) {
                errors += ImportLineError(lineNum, trimmed, "邮箱地址格式无效: $email")
                return@forEachIndexed
            }

            val preset = ProviderPreset.detectByEmail(email)
            val password = parts[1].ifEmpty { null }

            when (parts.size) {
                2 -> {
                    if (password == null) {
                        errors += ImportLineError(lineNum, trimmed, "密码/授权码为空")
                        return@forEachIndexed
                    }
                    if (preset == ProviderPreset.CUSTOM_IMAP) {
                        val domain = email.substringAfter('@')
                        parsed += ImportedAccountDraft(
                            email = email,
                            password = password,
                            clientId = null,
                            refreshToken = null,
                            preset = preset,
                            imapHost = "imap.$domain",
                            imapPort = 993,
                            imapUseTls = true,
                            smtpHost = "smtp.$domain",
                            smtpPort = 465,
                            smtpUseTls = true,
                            protocol = MailProtocol.IMAP_SMTP
                        )
                    } else {
                        parsed += ImportedAccountDraft(
                            email = email,
                            password = password,
                            clientId = null,
                            refreshToken = null,
                            preset = preset,
                            imapHost = preset.imapHost,
                            imapPort = preset.imapPort,
                            imapUseTls = preset.imapUseTls,
                            smtpHost = preset.smtpHost,
                            smtpPort = preset.smtpPort,
                            smtpUseTls = preset.smtpUseTls,
                            protocol = MailProtocol.IMAP_SMTP
                        )
                    }
                }

                4 -> {
                    val col3 = parts[2]
                    val col4 = parts[3]
                    val portCandidate = col4.toIntOrNull()
                    if (portCandidate != null && portCandidate in 1..65535 && '.' in col3) {
                        // Format 4: email----password----imap_host----imap_port
                        parsed += ImportedAccountDraft(
                            email = email,
                            password = password,
                            clientId = null,
                            refreshToken = null,
                            preset = if (preset == ProviderPreset.CUSTOM_IMAP) ProviderPreset.CUSTOM_IMAP else preset,
                            imapHost = col3,
                            imapPort = portCandidate,
                            imapUseTls = portCandidate == 993,
                            smtpHost = col3.replaceFirst("imap.", "smtp."),
                            smtpPort = 465,
                            smtpUseTls = true,
                            protocol = MailProtocol.IMAP_SMTP
                        )
                    } else {
                        // Format 1 or 2: Outlook OAuth (client_id + refresh_token in either order)
                        val (clientId, refreshToken) = when {
                            UUID_REGEX.matches(col3) -> col3 to col4
                            UUID_REGEX.matches(col4) -> col4 to col3
                            col3.length < col4.length -> col3 to col4
                            else -> col4 to col3
                        }
                        if (refreshToken.isBlank()) {
                            errors += ImportLineError(lineNum, trimmed, "Refresh Token 为空")
                            return@forEachIndexed
                        }
                        val effectivePreset = if (preset == ProviderPreset.CUSTOM_IMAP) ProviderPreset.OUTLOOK else preset
                        parsed += ImportedAccountDraft(
                            email = email,
                            password = password,
                            clientId = clientId.ifBlank { null },
                            refreshToken = refreshToken,
                            preset = effectivePreset,
                            imapHost = effectivePreset.imapHost,
                            imapPort = effectivePreset.imapPort,
                            imapUseTls = effectivePreset.imapUseTls,
                            smtpHost = effectivePreset.smtpHost,
                            smtpPort = effectivePreset.smtpPort,
                            smtpUseTls = effectivePreset.smtpUseTls,
                            protocol = MailProtocol.OUTLOOK_GRAPH
                        )
                    }
                }

                else -> {
                    errors += ImportLineError(lineNum, trimmed, "不支持的字段数量 (${parts.size})，应为 2 或 4 段")
                }
            }
        }

        return BatchImportResult(parsed = parsed, errors = errors)
    }
}
