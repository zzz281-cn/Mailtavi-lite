package com.zmail.core.backup

import kotlinx.serialization.Serializable

/**
 * Portable configuration backup snapshot (never includes email bodies, attachments, or drafts).
 */
@Serializable
data class ZmailBackupPayload(
    val version: Int = 1,
    val exportedAtUtc: Long = System.currentTimeMillis(),
    val groups: List<BackupGroup> = emptyList(),
    val tags: List<BackupTag> = emptyList(),
    val accounts: List<BackupAccount> = emptyList()
)

@Serializable
data class BackupGroup(
    val oldId: Long,
    val oldParentId: Long? = null,
    val name: String,
    val sortOrder: Int = 0,
    val proxyUrl: String? = null,
    val defaultSyncTier: String = "P1_ACTIVE"
)

@Serializable
data class BackupTag(
    val name: String,
    val colorHex: String = "#3B82F6"
)

@Serializable
data class BackupAccount(
    val email: String,
    val displayName: String,
    val oldGroupId: Long,
    val providerPreset: String,
    val protocol: String,
    val syncTier: String,
    val status: String,
    val proxyUrlOverride: String? = null,
    val preferredChannel: String = "AUTO",
    val imapHost: String,
    val imapPort: Int = 993,
    val imapUseTls: Boolean = true,
    val smtpHost: String = "",
    val smtpPort: Int = 465,
    val smtpUseTls: Boolean = true,
    val clientId: String? = null,
    val remarks: String = "",
    val aliases: List<String> = emptyList(),
    val tagNames: List<String> = emptyList(),
    val password: String? = null,
    val refreshToken: String? = null
)

data class BackupRestoreSummary(
    val groupsRestored: Int,
    val tagsRestored: Int,
    val accountsRestored: Int,
    val aliasesRestored: Int,
    val skippedDuplicates: Int
)

data class WebDavTestResult(
    val success: Boolean,
    val message: String
)
