package com.zmail.core.sync

import com.zmail.core.graph.OAuthHttpException
import com.zmail.core.graph.OAuthInvalidGrantException
import com.zmail.core.graph.OutlookGraphClient
import com.zmail.core.graph.OutlookOAuthClient
import com.zmail.core.imap.ImapMailBackend
import com.zmail.core.model.AccountCredentials
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.ConnectionTestResult
import com.zmail.core.model.FetchedMessageBody
import com.zmail.core.model.FolderSyncOutcome
import com.zmail.core.model.MailAccount
import com.zmail.core.model.MailBackend
import com.zmail.core.model.MailProtocol
import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.RemoteFolderInfo
import com.zmail.core.model.SecretType
import com.zmail.core.model.TokenRefreshOutcomeCode
import com.zmail.core.model.TokenRefreshSource
import com.zmail.core.model.TokenRefreshTrigger
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Dual-channel MailBackend:
 * - Standard accounts (`IMAP_SMTP`) delegate straight to `ImapMailBackend`.
 * - Outlook OAuth accounts (`OUTLOOK_GRAPH`) respect the selected channel. AUTO may fall back
 *   to IMAP XOAUTH2, while atomically persisting rotated Refresh Tokens and updating the
 *   90-day expiry anchor (`rt_expires_at`).
 */
@Singleton
class HybridMailBackend @Inject constructor(
    private val imapBackend: ImapMailBackend,
    private val graphClient: OutlookGraphClient,
    private val oauthClient: OutlookOAuthClient,
    private val database: ZmailDatabase,
    private val secretRepository: SecretRepository,
    private val appPreferences: AppPreferences
) : MailBackend {
    private val tokenLocks = MailboxLocks()
    private val sessions = OutlookSessionStore(database, secretRepository)

    internal suspend fun <T> withAccountTokenLock(accountId: Long, block: suspend () -> T): T {
        if (accountId <= 0L) return block()
        return tokenLocks.withLock(accountId, block)
    }

    override suspend fun testConnection(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig
    ): ConnectionTestResult {
        if (account.protocol != MailProtocol.OUTLOOK_GRAPH) {
            return imapBackend.testConnection(account, credentials, effectiveProxy)
        }
        val start = System.currentTimeMillis()
        return try {
            withMailChannel(account) { imap ->
                val token = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = imap)
                if (imap) {
                    imapBackend.testConnection(account, credentials.copy(accessToken = token), effectiveProxy)
                } else {
                    val folders = graphClient.listFolders(token, effectiveProxy)
                    ConnectionTestResult(
                        success = true,
                        message = "Graph API 连接成功，发现 ${folders.size} 个文件夹",
                        folderCount = folders.size,
                        latencyMs = System.currentTimeMillis() - start
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ConnectionTestResult(false, e.message ?: "Outlook 连接失败", latencyMs = System.currentTimeMillis() - start)
        }
    }

    /** A network error or cooldown is not a reason to switch the mailbox's UID namespace. */
    private suspend fun <T> withMailChannel(account: MailAccount, request: suspend (Boolean) -> T): T {
        val stored = if (account.id > 0L) database.accountDao().getById(account.id) else null
        return refreshChannel(
            stored?.effectivePreference() ?: if (account.scopeMode == "READ") "GRAPH" else account.preferredChannel.name,
            stored?.tokenScopePref ?: "AUTO",
            request
        ).second
    }

    override suspend fun listFolders(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig
    ): List<RemoteFolderInfo> {
        if (account.protocol != MailProtocol.OUTLOOK_GRAPH) {
            return imapBackend.listFolders(account, credentials, effectiveProxy)
        }
        return withMailChannel(account) { imap ->
            val token = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = imap)
            if (imap) imapBackend.listFolders(account, credentials.copy(accessToken = token), effectiveProxy)
            else graphClient.listFolders(token, effectiveProxy)
        }
    }

    override suspend fun syncFolderHeaders(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        cachedUidValidity: Long,
        cachedUidNext: Long,
        cachedTotalCount: Int,
        cachedUnreadCount: Int,
        lastFullSyncAt: Long,
        maxMessages: Int
    ): FolderSyncOutcome {
        if (account.protocol != MailProtocol.OUTLOOK_GRAPH) {
            return imapBackend.syncFolderHeaders(
                account, credentials, effectiveProxy, folderRemoteName,
                cachedUidValidity, cachedUidNext, cachedTotalCount, cachedUnreadCount,
                lastFullSyncAt, maxMessages
            )
        }

        return withMailChannel(account) { imap ->
            val token = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = imap)
            if (imap) {
                imapBackend.syncFolderHeaders(
                    account, credentials.copy(accessToken = token), effectiveProxy,
                    mapGraphFolderToImap(folderRemoteName), cachedUidValidity, cachedUidNext,
                    cachedTotalCount, cachedUnreadCount, lastFullSyncAt, maxMessages
                )
            } else {
                graphClient.syncFolderHeaders(token, effectiveProxy, folderRemoteName, maxMessages)
            }
        }
    }

    override suspend fun fetchPreviews(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uids: List<Long>,
        expectedUidValidity: Long
    ): Map<Long, String> {
        if (uids.isEmpty()) return emptyMap()
        if (account.protocol == MailProtocol.OUTLOOK_GRAPH) {
            val token = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = true)
            return imapBackend.fetchPreviews(
                account, credentials.copy(accessToken = token), effectiveProxy,
                mapGraphFolderToImap(folderRemoteName), uids, expectedUidValidity
            )
        }
        return imapBackend.fetchPreviews(account, credentials, effectiveProxy, folderRemoteName, uids, expectedUidValidity)
    }

    override suspend fun fetchMessageBody(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uid: Long,
        expectedUidValidity: Long
    ): FetchedMessageBody {
        if (account.protocol != MailProtocol.OUTLOOK_GRAPH) {
            return imapBackend.fetchMessageBody(account, credentials, effectiveProxy, folderRemoteName, uid, expectedUidValidity)
        }
        val imapFolderName = mapGraphFolderToImap(folderRemoteName)
        val imapToken = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = true)
        return imapBackend.fetchMessageBody(account, credentials.copy(accessToken = imapToken), effectiveProxy, imapFolderName, uid, expectedUidValidity)
    }

    suspend fun fetchMessageBodyWithRemoteId(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uid: Long,
        remoteId: String?,
        expectedUidValidity: Long
    ): FetchedMessageBody {
        if (account.protocol == MailProtocol.OUTLOOK_GRAPH && !remoteId.isNullOrBlank()) {
            val token = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = false)
            return graphClient.fetchMessageBody(token, effectiveProxy, remoteId)
        }
        return fetchMessageBody(account, credentials, effectiveProxy, folderRemoteName, uid, expectedUidValidity)
    }

    override suspend fun setMessageFlags(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uid: Long,
        uidValidity: Long,
        seen: Boolean?,
        starred: Boolean?,
        remoteId: String?
    ) {
        if (account.protocol == MailProtocol.OUTLOOK_GRAPH && !remoteId.isNullOrBlank()) {
            val token = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = false)
            if (seen != null) {
                graphClient.setReadFlag(token, effectiveProxy, remoteId, seen)
            }
            if (starred != null) {
                graphClient.setFlagged(token, effectiveProxy, remoteId, starred)
            }
            return
        }
        val effectiveCreds = if (account.protocol == MailProtocol.OUTLOOK_GRAPH) {
            credentials.copy(accessToken = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = true))
        } else {
            credentials
        }
        val effectiveFolder = if (account.protocol == MailProtocol.OUTLOOK_GRAPH) mapGraphFolderToImap(folderRemoteName) else folderRemoteName
        imapBackend.setMessageFlags(account, effectiveCreds, effectiveProxy, effectiveFolder, uid, uidValidity, seen, starred, remoteId)
    }

    override suspend fun deleteMessage(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uid: Long,
        uidValidity: Long,
        trashFolderRemoteName: String?,
        remoteId: String?
    ) {
        if (account.protocol == MailProtocol.OUTLOOK_GRAPH && !remoteId.isNullOrBlank()) {
            val token = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = false)
            graphClient.deleteMessage(token, effectiveProxy, remoteId, permanent = trashFolderRemoteName == null)
            return
        }
        val effectiveCreds = if (account.protocol == MailProtocol.OUTLOOK_GRAPH) {
            credentials.copy(accessToken = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = true))
        } else {
            credentials
        }
        val effectiveFolder = if (account.protocol == MailProtocol.OUTLOOK_GRAPH) mapGraphFolderToImap(folderRemoteName) else folderRemoteName
        val effectiveTrash = if (account.protocol == MailProtocol.OUTLOOK_GRAPH) trashFolderRemoteName?.let { mapGraphFolderToImap(it) } else trashFolderRemoteName
        imapBackend.deleteMessage(account, effectiveCreds, effectiveProxy, effectiveFolder, uid, uidValidity, effectiveTrash, remoteId)
    }

    override suspend fun moveMessage(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uid: Long,
        uidValidity: Long,
        targetFolderRemoteName: String,
        remoteId: String?
    ) {
        if (account.protocol == MailProtocol.OUTLOOK_GRAPH && !remoteId.isNullOrBlank()) {
            val token = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = false)
            graphClient.moveMessage(token, effectiveProxy, remoteId, targetFolderRemoteName)
            return
        }
        val effectiveCreds = if (account.protocol == MailProtocol.OUTLOOK_GRAPH) {
            credentials.copy(accessToken = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = true))
        } else {
            credentials
        }
        val effectiveFolder = if (account.protocol == MailProtocol.OUTLOOK_GRAPH) mapGraphFolderToImap(folderRemoteName) else folderRemoteName
        val effectiveTarget = if (account.protocol == MailProtocol.OUTLOOK_GRAPH) mapGraphFolderToImap(targetFolderRemoteName) else targetFolderRemoteName
        imapBackend.moveMessage(account, effectiveCreds, effectiveProxy, effectiveFolder, uid, uidValidity, effectiveTarget, remoteId)
    }

    suspend fun ensureAccessToken(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        imapScopeMode: Boolean
    ): String = withAccountTokenLock(account.id) {
        val now = System.currentTimeMillis()
        val desiredScope = if (imapScopeMode) "IMAP" else "GRAPH"
        val existingEntity = if (account.id > 0L) {
            database.accountDao().getById(account.id)?.takeIf { it.status != AccountStatus.DISABLED.name }
                ?: throw StaleAuthorizationException()
        } else null
        val scopeMode = existingEntity?.scopeMode ?: account.scopeMode
        if (imapScopeMode && scopeMode == "READ") {
            throw java.io.IOException("此邮箱仅允许使用 Graph 只读权限")
        }
        if (existingEntity != null && existingEntity.tokenScopePref == desiredScope &&
            (existingEntity.accessTokenExpiresAt ?: 0L) > now + TOKEN_EXPIRY_BUFFER_MS
        ) {
            secretRepository.getSecret(account.id, SecretType.ACCESS_TOKEN)?.takeIf { it.isNotBlank() }
                ?.let { return@withAccountTokenLock it }
        }
        val refreshToken = if (existingEntity != null) {
            secretRepository.getSecret(account.id, SecretType.REFRESH_TOKEN)
        } else credentials.refreshToken
        if (refreshToken.isNullOrBlank()) {
            if (existingEntity == null && !credentials.accessToken.isNullOrBlank()) {
                return@withAccountTokenLock requireNotNull(credentials.accessToken)
            }
            throw OAuthInvalidGrantException("缺少 Refresh Token")
        }

        val startedAt = System.currentTimeMillis()
        val settings = appPreferences.snapshot().toTokenRenewalSettings()
        val origin = if (imapScopeMode) TokenRefreshSource.IMAP_SYNC else TokenRefreshSource.GRAPH_SYNC
        val (used, outcome) = try {
            requestGraphScope(
                if (imapScopeMode) "FULL" else scopeMode,
                existingEntity?.lastScopeMode ?: "FULL"
            ) { scope ->
                oauthClient.refreshToken(
                    clientId = existingEntity?.clientId ?: account.clientId ?: credentials.clientId,
                    refreshToken = refreshToken,
                    scopeOverride = scope,
                    imapScopeMode = imapScopeMode,
                    proxy = effectiveProxy
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (existingEntity != null) {
                val (status, code) = classifyOAuthFailure(e)
                val httpStatus = (e as? OAuthHttpException)?.httpStatus
                val retryAfterMs = (e as? OAuthHttpException)?.retryAfterMs
                sessions.recordFailure(
                    source = existingEntity,
                    originalToken = refreshToken,
                    status = status,
                    error = e.message,
                    now = System.currentTimeMillis(),
                    origin = origin,
                    trigger = TokenRefreshTrigger.MAIL_SYNC,
                    channel = desiredScope,
                    outcomeCode = code,
                    httpStatus = httpStatus,
                    retryAfterMs = retryAfterMs,
                    durationMs = System.currentTimeMillis() - startedAt,
                    settings = settings
                )
            }
            throw e
        }
        if (existingEntity != null) {
            val finishedAt = System.currentTimeMillis()
            sessions.accept(
                source = existingEntity,
                originalToken = refreshToken,
                resource = desiredScope,
                graphScope = used.takeUnless { imapScopeMode },
                result = outcome,
                now = finishedAt,
                origin = origin,
                trigger = TokenRefreshTrigger.MAIL_SYNC,
                durationMs = finishedAt - startedAt,
                settings = settings
            )
        }
        outcome.accessToken
    }

    private fun mapGraphFolderToImap(folderRemoteName: String): String = when (folderRemoteName.lowercase()) {
        "inbox" -> "INBOX"
        "sentitems" -> "Sent"
        "deleteditems" -> "Deleted"
        "junkemail" -> "Junk"
        "drafts" -> "Drafts"
        "archive" -> "Archive"
        else -> folderRemoteName
    }

    companion object {
        const val DEFAULT_RT_LIFETIME_MS = 90L * 24 * 60 * 60 * 1000L
        const val TOKEN_EXPIRY_BUFFER_MS = 120_000L
    }
}
