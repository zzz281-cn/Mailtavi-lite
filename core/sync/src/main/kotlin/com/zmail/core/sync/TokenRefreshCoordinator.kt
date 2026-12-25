package com.zmail.core.sync

import com.zmail.core.graph.OAuthInvalidGrantException
import com.zmail.core.graph.OutlookGraphClient
import com.zmail.core.graph.OutlookOAuthClient
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.FolderRole
import com.zmail.core.model.MailProtocol
import com.zmail.core.model.PreferredChannel
import com.zmail.core.model.ProviderPreset
import com.zmail.core.model.SecretType
import com.zmail.core.model.SyncTier
import com.zmail.core.network.BucketedRateLimiter
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.FolderEntity
import com.zmail.core.storage.GroupEntity
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class TokenRefreshItemReport(
    val accountId: Long,
    val email: String,
    val success: Boolean,
    val rotated: Boolean = false,
    val error: String? = null
)

data class TokenRefreshBatchProgress(
    val total: Int,
    val completed: Int,
    val rotatedCount: Int,
    val validUnrotatedCount: Int,
    val failedCount: Int,
    val lastEmail: String? = null
)

@Singleton
class TokenRefreshCoordinator @Inject constructor(
    private val database: ZmailDatabase,
    private val secretRepository: SecretRepository,
    private val oauthClient: OutlookOAuthClient,
    private val graphClient: OutlookGraphClient,
    private val proxyResolver: ProxyResolverHelper,
    private val rateLimiter: BucketedRateLimiter,
    private val hybridBackend: HybridMailBackend,
    private val appPreferences: AppPreferences
) {
    suspend fun getExpiringCandidateIds(daysAhead: Int = 7): List<Long> = withContext(Dispatchers.IO) {
        val threshold = System.currentTimeMillis() + daysAhead * 24L * 60 * 60 * 1000L
        database.accountDao().getOutlookRefreshCandidates(threshold).map { it.id }
    }

    suspend fun refreshSingleAccount(accountId: Long): TokenRefreshItemReport = withContext(Dispatchers.IO) {
        refreshSingleAccountInternal(accountId, cachedGroups = null, cachedGlobalProxy = null)
    }

    private suspend fun refreshSingleAccountInternal(
        accountId: Long,
        cachedGroups: Map<Long, GroupEntity>?,
        cachedGlobalProxy: String?
    ): TokenRefreshItemReport =
        hybridBackend.withAccountTokenLock(accountId) {
            val account = database.accountDao().getById(accountId)
                ?: return@withAccountTokenLock TokenRefreshItemReport(accountId, "", false, error = "账号不存在")
            val now = System.currentTimeMillis()
            try {
                val refreshToken = secretRepository.getSecret(account.id, SecretType.REFRESH_TOKEN)
                    ?: return@withAccountTokenLock TokenRefreshItemReport(accountId, account.email, false, error = "缺少 Refresh Token")
                val proxy = proxyResolver.resolveFor(
                    email = account.email,
                    accountOverride = account.proxyUrlOverride,
                    groupId = account.groupId,
                    cachedGroups = cachedGroups,
                    cachedGlobalProxy = cachedGlobalProxy
                )
                val imapScopeMode = account.preferredChannel == PreferredChannel.IMAP.name
                val scopeTag = if (imapScopeMode) "IMAP" else "GRAPH"
                val outcome = rateLimiter.withPermit(proxy.bucketIdentity, "login.microsoftonline.com") {
                    oauthClient.refreshToken(
                        clientId = account.clientId,
                        refreshToken = refreshToken,
                        imapScopeMode = imapScopeMode,
                        proxy = proxy
                    )
                }
                secretRepository.putSecret(account.id, SecretType.ACCESS_TOKEN, outcome.accessToken)
                database.accountDao().updateAccessTokenCache(
                    account.id,
                    now + outcome.expiresInSeconds.coerceAtLeast(60L) * 1000L,
                    scopeTag,
                    now
                )
                if (outcome.rotated && !outcome.newRefreshToken.isNullOrBlank()) {
                    secretRepository.putSecret(account.id, SecretType.REFRESH_TOKEN, outcome.newRefreshToken!!)
                    database.accountDao().updateTokenRefreshResult(
                        accountId = account.id,
                        rtExpiresAt = now + HybridMailBackend.DEFAULT_RT_LIFETIME_MS,
                        lastRefreshAt = now,
                        lastRotatedAt = now,
                        status = AccountStatus.ACTIVE.name,
                        error = null
                    )
                } else {
                    // Microsoft didn't rotate RT — keep existing expiry anchor so tomorrow checks it again
                    database.accountDao().updateTokenRefreshResult(
                        accountId = account.id,
                        rtExpiresAt = account.rtExpiresAt,
                        lastRefreshAt = now,
                        lastRotatedAt = account.lastRotatedAt,
                        status = AccountStatus.ACTIVE.name,
                        error = null
                    )
                }
                TokenRefreshItemReport(account.id, account.email, true, rotated = outcome.rotated)
            } catch (e: CancellationException) {
                throw e
            } catch (e: OAuthInvalidGrantException) {
                database.accountDao().updateTokenRefreshResult(
                    accountId = account.id,
                    rtExpiresAt = account.rtExpiresAt,
                    lastRefreshAt = now,
                    lastRotatedAt = account.lastRotatedAt,
                    status = AccountStatus.AUTH_EXPIRED.name,
                    error = e.message?.take(180)
                )
                TokenRefreshItemReport(account.id, account.email, false, error = e.message)
            } catch (e: Exception) {
                val msgLower = e.message?.lowercase().orEmpty()
                val isAuthFailure = listOf(
                    "invalid_grant", "aadsts", "interaction_required", "consent_required",
                    "unauthorized", "认证失败", "授权失效", "授权已失效", "授权已过期",
                    "登录失败", "bad credentials", "invalid credentials", "authentication failed",
                    "535", "534"
                ).any { it in msgLower }
                database.accountDao().updateTokenRefreshResult(
                    accountId = account.id,
                    rtExpiresAt = account.rtExpiresAt,
                    lastRefreshAt = now,
                    lastRotatedAt = account.lastRotatedAt,
                    status = if (isAuthFailure) AccountStatus.AUTH_EXPIRED.name else AccountStatus.ERROR.name,
                    error = e.message?.take(180)
                )
                TokenRefreshItemReport(account.id, account.email, false, error = e.message)
            }
        }

    fun refreshBatch(accountIds: List<Long>): Flow<TokenRefreshBatchProgress> = flow {
        val total = accountIds.size
        var completed = 0
        var rotated = 0
        var unrotated = 0
        var failed = 0
        emit(TokenRefreshBatchProgress(total, 0, 0, 0, 0))
        val cachedGroups = withContext(Dispatchers.IO) { database.groupDao().getAll().associateBy { it.id } }
        val cachedGlobalProxy = withContext(Dispatchers.IO) { appPreferences.snapshot().globalProxyUrl }

        for (chunk in accountIds.chunked(6)) {
            val reports = coroutineScope {
                chunk.map { id ->
                    async(Dispatchers.IO) {
                        refreshSingleAccountInternal(id, cachedGroups, cachedGlobalProxy)
                    }
                }.awaitAll()
            }
            for (r in reports) {
                completed++
                when {
                    !r.success -> failed++
                    r.rotated -> rotated++
                    else -> unrotated++
                }
                emit(TokenRefreshBatchProgress(total, completed, rotated, unrotated, failed, r.email))
            }
        }
    }

    suspend fun completeOAuthLogin(
        emailHint: String,
        clientId: String,
        authCode: String,
        codeVerifier: String,
        redirectUri: String,
        groupId: Long,
        tier: SyncTier,
        imapScopeMode: Boolean = false
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val hintClean = emailHint.trim().lowercase()
            val proxy = proxyResolver.resolveFor(hintClean, null, groupId)
            val outcome = oauthClient.exchangeCode(
                clientId = clientId.ifBlank { OutlookOAuthClient.DEFAULT_CLIENT_ID },
                code = authCode,
                codeVerifier = codeVerifier,
                redirectUri = redirectUri,
                proxy = proxy,
                imapScopeMode = imapScopeMode
            )
            val email = when {
                '@' in hintClean -> hintClean
                !imapScopeMode -> graphClient.fetchUserEmail(outcome.accessToken, proxy)
                    ?: OutlookOAuthClient.extractEmailFromJwt(outcome.accessToken)
                else -> OutlookOAuthClient.extractEmailFromJwt(outcome.accessToken)
            } ?: throw IllegalArgumentException("未能自动识别 Outlook 邮箱地址，请在授权前手动填写邮箱")
            val now = System.currentTimeMillis()
            val channel = if (imapScopeMode) PreferredChannel.IMAP.name else PreferredChannel.GRAPH.name
            val scopeTag = if (imapScopeMode) "IMAP" else "GRAPH"
            val tokenExpiresAt = now + outcome.expiresInSeconds.coerceAtLeast(60L) * 1000L
            val accountDao = database.accountDao()
            val existing = accountDao.getByEmail(email)
            val accountId = if (existing != null) {
                accountDao.update(
                    existing.copy(
                        protocol = MailProtocol.OUTLOOK_GRAPH.name,
                        clientId = clientId.ifBlank { OutlookOAuthClient.DEFAULT_CLIENT_ID },
                        preferredChannel = channel,
                        tokenScopePref = scopeTag,
                        accessTokenExpiresAt = tokenExpiresAt,
                        rtExpiresAt = now + HybridMailBackend.DEFAULT_RT_LIFETIME_MS,
                        lastRefreshAt = now,
                        lastRotatedAt = now,
                        status = AccountStatus.ACTIVE.name,
                        lastSyncError = null,
                        updatedAt = now
                    )
                )
                existing.id
            } else {
                val id = accountDao.insertIgnore(
                    AccountEntity(
                        groupId = groupId,
                        email = email,
                        displayName = email.substringBefore('@'),
                        providerPreset = ProviderPreset.OUTLOOK.id,
                        protocol = MailProtocol.OUTLOOK_GRAPH.name,
                        syncTier = tier.name,
                        status = AccountStatus.ACTIVE.name,
                        imapHost = ProviderPreset.OUTLOOK.imapHost,
                        imapPort = ProviderPreset.OUTLOOK.imapPort,
                        imapUseTls = true,
                        smtpHost = ProviderPreset.OUTLOOK.smtpHost,
                        smtpPort = ProviderPreset.OUTLOOK.smtpPort,
                        smtpUseTls = false,
                        clientId = clientId.ifBlank { OutlookOAuthClient.DEFAULT_CLIENT_ID },
                        preferredChannel = channel,
                        tokenScopePref = scopeTag,
                        accessTokenExpiresAt = tokenExpiresAt,
                        rtExpiresAt = now + HybridMailBackend.DEFAULT_RT_LIFETIME_MS,
                        lastRefreshAt = now,
                        lastRotatedAt = now
                    )
                )
                if (id <= 0L) error("保存账号失败")
                database.folderDao().insertIgnore(
                    FolderEntity(accountId = id, remoteName = "INBOX", displayName = "收件箱", role = FolderRole.INBOX.name)
                )
                id
            }

            secretRepository.putSecret(accountId, SecretType.ACCESS_TOKEN, outcome.accessToken)
            outcome.newRefreshToken?.let {
                secretRepository.putSecret(accountId, SecretType.REFRESH_TOKEN, it)
            }
            accountId
        }
    }
}
