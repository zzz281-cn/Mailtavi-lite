package com.zmail.core.backup

import kotlinx.serialization.Serializable

/**
 * Portable configuration backup snapshot (includes text drafts, excludes received mail and attachments).
 */
@Serializable
data class ZmailBackupPayload(
    val version: Int = 2,
    val exportedAtUtc: Long = System.currentTimeMillis(),
    val groups: List<BackupGroup> = emptyList(),
    val tags: List<BackupTag> = emptyList(),
    val accounts: List<BackupAccount> = emptyList(),
    val trustedImageSenders: List<BackupTrustedSender> = emptyList(),
    val mailRules: List<BackupMailRule> = emptyList(),
    val drafts: List<BackupDraft> = emptyList()
)

@Serializable
data class BackupTrustedSender(
    val pattern: String,
    val matchType: String
)

@Serializable
data class BackupMailRule(
    val name: String,
    val enabled: Boolean = true,
    val accountEmail: String? = null,
    val senderContains: String = "",
    val subjectContains: String = "",
    val requireOtpOnly: Boolean = false,
    val actionType: String,
    val target: String,
    val secret: String? = null,
    val requiresSecret: Boolean = false
)

@Serializable
data class BackupDraft(
    val accountEmail: String,
    val mode: String = "NEW",
    val toJson: String = "[]",
    val ccJson: String = "[]",
    val subject: String = "",
    val bodyText: String = "",
    val updatedAt: Long = System.currentTimeMillis()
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
    val refreshToken: String? = null,
    val sortOrder: Int = 0,
    val mailAlerts: Boolean = true,
    val autoRenew: Boolean = false,
    val scopeMode: String = "AUTO",
    val lastScopeMode: String = "FULL",
    val tokenScopePref: String = "AUTO"
)

data class BackupRestoreSummary(
    val groupsRestored: Int,
    val tagsRestored: Int,
    val accountsRestored: Int,
    val aliasesRestored: Int,
    val skippedDuplicates: Int,
    val trustedSendersRestored: Int = 0,
    val rulesRestored: Int = 0,
    val draftsRestored: Int = 0
)

data class WebDavTestResult(
    val success: Boolean,
    val message: String
)
