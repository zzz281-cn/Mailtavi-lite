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
 * Parses bulk account imports compatible with `outlookEmail` and standard/custom IMAP formats:
 * 1) email----password----client_id----refresh_token
 * 2) email----password----refresh_token----client_id
 * 3) email----password_or_auth_code
 * 4) email----password----imap_host----imap_port
 * 5) email----password----imap_host----imap_port----smtp_host----smtp_port
 */
object BatchImportParser {
    private val EMAIL_REGEX = Regex("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}$")
    private val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    fun parseSingleOutlookLine(raw: String, delimiter: String = "----"): ImportedAccountDraft? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || delimiter !in trimmed) return null
        if ('\n' in trimmed || '\r' in trimmed) return null
        val draft = parse(trimmed, delimiter).parsed.singleOrNull() ?: return null
        return draft.takeIf { it.protocol == MailProtocol.OUTLOOK_GRAPH && !it.refreshToken.isNullOrBlank() }
    }

    fun parseSingleLine(raw: String): ImportedAccountDraft? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || '\n' in trimmed || '\r' in trimmed) return null
        val lower = trimmed.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://")) return null
        val candidates = listOf("----", "|", "\t", ":")
        for (delim in candidates) {
            if (delim !in trimmed) continue
            if (delim == ":") {
                val firstToken = trimmed.substringBefore(':').trim()
                if (!EMAIL_REGEX.matches(firstToken)) continue
            }
            val draft = parse(trimmed, delim).parsed.firstOrNull()
            if (draft != null) return draft
        }
        return null
    }

    fun parse(rawText: String, delimiter: String = "----"): BatchImportResult {
        val parsed = mutableListOf<ImportedAccountDraft>()
        val errors = mutableListOf<ImportLineError>()
        val effectiveDelimiter = delimiter.ifEmpty { "----" }

        rawText.lineSequence().forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEachIndexed
            val lineNum = idx + 1

            val parts = trimmed.split(effectiveDelimiter).map { it.trim() }
            if (parts.size < 2) {
                errors += ImportLineError(lineNum, trimmed, "格式不正确，至少需要 邮箱${effectiveDelimiter}密码或令牌")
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
                    val (imapHost, smtpHost) = preset.suggestedHostsForEmail(email)
                    val normalizedPassword = preset.normalizeCredential(password)
                    parsed += ImportedAccountDraft(
                        email = email,
                        password = normalizedPassword,
                        clientId = null,
                        refreshToken = null,
                        preset = preset,
                        imapHost = imapHost,
                        imapPort = preset.imapPort,
                        imapUseTls = preset.imapUseTls,
                        smtpHost = smtpHost,
                        smtpPort = preset.smtpPort,
                        smtpUseTls = preset.smtpUseTls,
                        protocol = MailProtocol.IMAP_SMTP
                    )
                }

                4 -> {
                    val col3 = parts[2]
                    val col4 = parts[3]
                    val portCandidate = col4.toIntOrNull()
                    if (portCandidate != null && portCandidate in 1..65535 && '.' in col3) {
                        // Format 4: email----password----imap_host----imap_port
                        if (password == null) {
                            errors += ImportLineError(lineNum, trimmed, "密码/授权码为空")
                            return@forEachIndexed
                        }
                        parsed += ImportedAccountDraft(
                            email = email,
                            password = preset.normalizeCredential(password),
                            clientId = null,
                            refreshToken = null,
                            preset = preset,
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

                6 -> {
                    // Format 5: email----password----imap_host----imap_port----smtp_host----smtp_port
                    if (password == null) {
                        errors += ImportLineError(lineNum, trimmed, "密码/授权码为空")
                        return@forEachIndexed
                    }
                    val imapHost = parts[2]
                    val imapPort = parts[3].toIntOrNull()
                    val smtpHost = parts[4]
                    val smtpPort = parts[5].toIntOrNull()
                    if (imapHost.isBlank() || '.' !in imapHost) {
                        errors += ImportLineError(lineNum, trimmed, "IMAP 主机无效: $imapHost")
                        return@forEachIndexed
                    }
                    if (imapPort == null || imapPort !in 1..65535) {
                        errors += ImportLineError(lineNum, trimmed, "IMAP 端口无效: ${parts[3]}")
                        return@forEachIndexed
                    }
                    if (smtpHost.isBlank() || '.' !in smtpHost) {
                        errors += ImportLineError(lineNum, trimmed, "SMTP 主机无效: $smtpHost")
                        return@forEachIndexed
                    }
                    if (smtpPort == null || smtpPort !in 1..65535) {
                        errors += ImportLineError(lineNum, trimmed, "SMTP 端口无效: ${parts[5]}")
                        return@forEachIndexed
                    }
                    parsed += ImportedAccountDraft(
                        email = email,
                        password = preset.normalizeCredential(password),
                        clientId = null,
                        refreshToken = null,
                        preset = preset,
                        imapHost = imapHost,
                        imapPort = imapPort,
                        imapUseTls = imapPort == 993,
                        smtpHost = smtpHost,
                        smtpPort = smtpPort,
                        smtpUseTls = smtpPort == 465,
                        protocol = MailProtocol.IMAP_SMTP
                    )
                }

                else -> {
                    errors += ImportLineError(lineNum, trimmed, "不支持的字段数量 (${parts.size})，应为 2、4 或 6 段")
                }
            }
        }

        return BatchImportResult(parsed = parsed, errors = errors)
    }
}
