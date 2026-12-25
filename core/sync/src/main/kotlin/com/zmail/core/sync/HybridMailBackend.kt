package com.zmail.core.sync

import com.zmail.core.graph.OAuthInvalidGrantException
import com.zmail.core.graph.OutlookGraphClient
import com.zmail.core.graph.OutlookOAuthClient
import com.zmail.core.imap.ImapMailBackend
import com.zmail.core.model.AccountCredentials
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.ConnectionTestResult
import com.zmail.core.model.FetchedMessageBody
import com.zmail.core.model.FolderSyncOutcome
import com.zmail.core.model.SyncWindow
import com.zmail.core.model.MailAccount
import com.zmail.core.model.MailBackend
import com.zmail.core.model.MailProtocol
import com.zmail.core.model.PreferredChannel
import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.RemoteFolderInfo
import com.zmail.core.model.SecretType
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Dual-channel MailBackend:
 * - Standard accounts (`IMAP_SMTP`) delegate straight to `ImapMailBackend`.
 * - Outlook OAuth accounts (`OUTLOOK_GRAPH`) try Microsoft Graph API first and fall back
 *   to IMAP XOAUTH2, while atomically persisting rotated Refresh Tokens and updating the
 *   90-day expiry anchor (`rt_expires_at`).
 */
@Singleton
class HybridMailBackend @Inject constructor(
    private val imapBackend: ImapMailBackend,
    private val graphClient: OutlookGraphClient,
    private val oauthClient: OutlookOAuthClient,
    private val database: ZmailDatabase,
    private val secretRepository: SecretRepository
) : MailBackend {
    private val tokenLocks = ConcurrentHashMap<Long, Mutex>()

    internal suspend fun <T> withAccountTokenLock(accountId: Long, block: suspend () -> T): T {
        if (accountId <= 0L) return block()
        val mutex = tokenLocks.computeIfAbsent(accountId) { Mutex() }
        return mutex.withLock { block() }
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
        val effectivePref = if (account.id > 0L) preferredChannelOf(account.id) else account.preferredChannel
        if (effectivePref == PreferredChannel.IMAP) {
            return try {
                val imapToken = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = true)
                imapBackend.testConnection(account, credentials.copy(accessToken = imapToken), effectiveProxy)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ConnectionTestResult(
                    success = false,
                    message = e.message ?: "Outlook IMAP 连接失败",
                    latencyMs = System.currentTimeMillis() - start
                )
            }
        }
        return try {
            val token = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = false)
            val folders = graphClient.listFolders(token, effectiveProxy)
            ConnectionTestResult(
                success = true,
                message = "Graph API 连接成功，发现 ${folders.size} 个文件夹",
                folderCount = folders.size,
                latencyMs = System.currentTimeMillis() - start
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (effectivePref == PreferredChannel.GRAPH) {
                return ConnectionTestResult(
                    success = false,
                    message = e.message ?: "Graph API 连接失败",
                    latencyMs = System.currentTimeMillis() - start
                )
            }
            try {
                val imapToken = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = true)
                imapBackend.testConnection(account, credentials.copy(accessToken = imapToken), effectiveProxy)
            } catch (ce: CancellationException) {
                throw ce
            } catch (imapErr: Exception) {
                ConnectionTestResult(
                    success = false,
                    message = e.message ?: imapErr.message ?: "Outlook 连接失败",
                    latencyMs = System.currentTimeMillis() - start
                )
            }
        }
    }

    override suspend fun listFolders(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig
    ): List<RemoteFolderInfo> {
        if (account.protocol != MailProtocol.OUTLOOK_GRAPH) {
            return imapBackend.listFolders(account, credentials, effectiveProxy)
        }
        val preferred = preferredChannelOf(account.id)
        var graphAuthError: OAuthInvalidGrantException? = null
        if (preferred != PreferredChannel.IMAP) {
            try {
                val token = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = false)
                val folders = graphClient.listFolders(token, effectiveProxy)
                database.accountDao().updatePreferredChannel(account.id, PreferredChannel.GRAPH.name)
                return folders
            } catch (e: CancellationException) {
                throw e
            } catch (e: OAuthInvalidGrantException) {
                if (preferred == PreferredChannel.GRAPH) throw e
                graphAuthError = e
            } catch (_: Exception) {
                // Fall through to IMAP XOAUTH2
            }
        }
        return try {
            val imapToken = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = true)
            val folders = imapBackend.listFolders(account, credentials.copy(accessToken = imapToken), effectiveProxy)
            database.accountDao().updatePreferredChannel(account.id, PreferredChannel.IMAP.name)
            folders
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw graphAuthError ?: e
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

        val preferred = preferredChannelOf(account.id)
        var graphAuthError: OAuthInvalidGrantException? = null
        if (preferred != PreferredChannel.IMAP) {
            try {
                val token = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = false)
                val (headers, unread) = graphClient.syncFolderHeaders(token, effectiveProxy, folderRemoteName, maxMessages)
                database.accountDao().updatePreferredChannel(account.id, PreferredChannel.GRAPH.name)
                return FolderSyncOutcome(
                    window = SyncWindow.GRAPH_PAGE,
                    folderRemoteName = folderRemoteName,
                    uidValidity = 1L,
                    uidNext = 0L,
                    totalCount = headers.size,
                    unreadCount = unread,
                    headers = headers
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: OAuthInvalidGrantException) {
                if (preferred == PreferredChannel.GRAPH) throw e
                graphAuthError = e
            } catch (_: Exception) {
                // Fall back to IMAP XOAUTH2
            }
        }

        return try {
            val imapFolderName = mapGraphFolderToImap(folderRemoteName)
            val imapToken = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = true)
            val outcome = imapBackend.syncFolderHeaders(
                account, credentials.copy(accessToken = imapToken), effectiveProxy, imapFolderName,
                cachedUidValidity, cachedUidNext, cachedTotalCount, cachedUnreadCount,
                lastFullSyncAt, maxMessages
            )
            database.accountDao().updatePreferredChannel(account.id, PreferredChannel.IMAP.name)
            outcome
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw graphAuthError ?: e
        }
    }

    override suspend fun fetchPreviews(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uids: List<Long>
    ): Map<Long, String> {
        if (uids.isEmpty()) return emptyMap()
        if (account.protocol == MailProtocol.OUTLOOK_GRAPH) {
            val token = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = true)
            return imapBackend.fetchPreviews(
                account, credentials.copy(accessToken = token), effectiveProxy,
                mapGraphFolderToImap(folderRemoteName), uids
            )
        }
        return imapBackend.fetchPreviews(account, credentials, effectiveProxy, folderRemoteName, uids)
    }

    override suspend fun fetchMessageBody(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uid: Long
    ): FetchedMessageBody {
        if (account.protocol != MailProtocol.OUTLOOK_GRAPH) {
            return imapBackend.fetchMessageBody(account, credentials, effectiveProxy, folderRemoteName, uid)
        }
        val imapFolderName = mapGraphFolderToImap(folderRemoteName)
        val imapToken = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = true)
        return imapBackend.fetchMessageBody(account, credentials.copy(accessToken = imapToken), effectiveProxy, imapFolderName, uid)
    }

    suspend fun fetchMessageBodyWithRemoteId(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uid: Long,
        remoteId: String?
    ): FetchedMessageBody {
        if (account.protocol == MailProtocol.OUTLOOK_GRAPH && !remoteId.isNullOrBlank()) {
            val token = ensureAccessToken(account, credentials, effectiveProxy, imapScopeMode = false)
            return graphClient.fetchMessageBody(token, effectiveProxy, remoteId)
        }
        return fetchMessageBody(account, credentials, effectiveProxy, folderRemoteName, uid)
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
        val existingEntity = if (account.id > 0L) database.accountDao().getById(account.id) else null
        if (imapScopeMode && existingEntity?.scopeMode == "READ") {
            throw java.io.IOException("此邮箱仅允许使用 Graph 只读权限")
        }
        val cachedToken = (if (account.id > 0L) secretRepository.getSecret(account.id, SecretType.ACCESS_TOKEN) else null)
            ?.takeIf { it.isNotBlank() }
            ?: credentials.accessToken?.takeIf { it.isNotBlank() }
        val cachedExpiresAt = existingEntity?.accessTokenExpiresAt ?: 0L
        val matchesScope = existingEntity?.tokenScopePref == desiredScope
        if (cachedToken != null && matchesScope && cachedExpiresAt > now + TOKEN_EXPIRY_BUFFER_MS) {
            return@withAccountTokenLock cachedToken
        }

        val refreshToken = (if (account.id > 0L) secretRepository.getSecret(account.id, SecretType.REFRESH_TOKEN) else null)
            ?.takeIf { it.isNotBlank() }
            ?: credentials.refreshToken?.takeIf { it.isNotBlank() }
            ?: return@withAccountTokenLock cachedToken
                ?: throw OAuthInvalidGrantException("缺少 Refresh Token")

        val (used, outcome) = requestGraphScope(
            if (imapScopeMode) "FULL" else existingEntity?.scopeMode ?: "AUTO",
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
        if (!imapScopeMode && account.id > 0L) database.accountDao().rememberScope(account.id, used)
        val refreshTime = System.currentTimeMillis()
        if (account.id > 0L) {
            secretRepository.putSecret(account.id, SecretType.ACCESS_TOKEN, outcome.accessToken)
            val expiresAt = refreshTime + outcome.expiresInSeconds.coerceAtLeast(60L) * 1000L
            database.accountDao().updateAccessTokenCache(account.id, expiresAt, desiredScope, refreshTime)
            if (outcome.rotated && !outcome.newRefreshToken.isNullOrBlank()) {
                secretRepository.putSecret(account.id, SecretType.REFRESH_TOKEN, outcome.newRefreshToken!!)
                database.accountDao().updateTokenRefreshResult(
                    accountId = account.id,
                    rtExpiresAt = refreshTime + DEFAULT_RT_LIFETIME_MS,
                    lastRefreshAt = refreshTime,
                    lastRotatedAt = refreshTime,
                    status = AccountStatus.ACTIVE.name,
                    error = null
                )
            } else {
                database.accountDao().updateTokenRefreshResult(
                    accountId = account.id,
                    rtExpiresAt = existingEntity?.rtExpiresAt ?: account.rtExpiresAt,
                    lastRefreshAt = refreshTime,
                    lastRotatedAt = existingEntity?.lastRotatedAt,
                    status = AccountStatus.ACTIVE.name,
                    error = null
                )
            }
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

    private suspend fun preferredChannelOf(accountId: Long): PreferredChannel {
        val raw = database.accountDao().getById(accountId)?.preferredChannel
        return runCatching { PreferredChannel.valueOf(raw ?: PreferredChannel.AUTO.name) }
            .getOrDefault(PreferredChannel.AUTO)
    }

    companion object {
        const val DEFAULT_RT_LIFETIME_MS = 90L * 24 * 60 * 60 * 1000L
        const val TOKEN_EXPIRY_BUFFER_MS = 120_000L
    }
}
