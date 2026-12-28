package com.zmail.core.sync

import com.zmail.core.model.AccountStatus
import com.zmail.core.model.MailAccount
import com.zmail.core.model.MailProtocol
import com.zmail.core.model.PreferredChannel
import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.SyncTier
import com.zmail.core.network.ProxyTemplateResolver
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.GroupEntity
import com.zmail.core.storage.ZmailDatabase
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProxyResolverHelper @Inject constructor(
    private val database: ZmailDatabase,
    private val appPreferences: AppPreferences
) {
    suspend fun resolveFor(
        email: String,
        accountOverride: String?,
        groupId: Long,
        cachedGroups: Map<Long, GroupEntity>? = null,
        cachedGlobalProxy: String? = null
    ): ProxyConfig {
        val groups = cachedGroups ?: database.groupDao().getAll().associateBy { it.id }
        val chain = buildList {
            var current: GroupEntity? = groups[groupId]
            var depth = 0
            while (current != null && depth < 4) {
                add(current.proxyUrl)
                current = current.parentId?.let { groups[it] }
                depth++
            }
        }
        val globalProxy = if (cachedGroups != null) cachedGlobalProxy else appPreferences.snapshot().globalProxyUrl
        return ProxyTemplateResolver.resolveProxyUrl(
            email = email,
            accountProxyOverride = accountOverride,
            groupChainUrls = chain,
            globalDefaultProxy = globalProxy
        )
    }
}

internal fun AccountEntity.toDomainAccount(): MailAccount = MailAccount(
    id = id,
    groupId = groupId,
    email = email,
    displayName = displayName,
    providerPreset = providerPreset,
    protocol = runCatching { MailProtocol.valueOf(protocol) }.getOrDefault(MailProtocol.IMAP_SMTP),
    syncTier = runCatching { SyncTier.valueOf(syncTier) }.getOrDefault(SyncTier.P1_ACTIVE),
    status = runCatching { AccountStatus.valueOf(status) }.getOrDefault(AccountStatus.ACTIVE),
    proxyUrlOverride = proxyUrlOverride,
    imapHost = imapHost,
    imapPort = imapPort,
    imapUseTls = imapUseTls,
    smtpHost = smtpHost,
    smtpPort = smtpPort,
    smtpUseTls = smtpUseTls,
    clientId = clientId,
    preferredChannel = runCatching { PreferredChannel.valueOf(preferredChannel) }.getOrDefault(PreferredChannel.AUTO),
    remarks = remarks,
    unreadCount = unreadCount,
    lastSyncError = lastSyncError,
    rtExpiresAt = rtExpiresAt,
    scopeMode = scopeMode
)
