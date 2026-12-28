package com.zmail.core.sync

import androidx.room.withTransaction
import com.zmail.core.graph.OAuthInvalidGrantException
import com.zmail.core.graph.OutlookGraphClient
import com.zmail.core.graph.OutlookOAuthClient
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.FolderRole
import com.zmail.core.model.LoginErrorDiagnostics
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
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
    private val sessions = OutlookSessionStore(database, secretRepository)
    private val renewals = SharedRefresh<Long, TokenRefreshItemReport>()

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
    ): TokenRefreshItemReport = renewals.run(accountId) {
        hybridBackend.withAccountTokenLock(accountId) {
            val account = database.accountDao().getById(accountId)
                ?: return@withAccountTokenLock TokenRefreshItemReport(accountId, "", false, error = "账号不存在")
            if (account.status == "DISABLED") return@withAccountTokenLock TokenRefreshItemReport(
                accountId, account.email, false, error = "邮箱已停用"
            )
            if (account.protocol != MailProtocol.OUTLOOK_GRAPH.name) return@withAccountTokenLock TokenRefreshItemReport(
                accountId, account.email, false, error = "此邮箱不使用 Outlook 授权"
            )
            val refreshToken = secretRepository.getSecret(account.id, SecretType.REFRESH_TOKEN)
                ?.takeIf { it.isNotBlank() }
                ?: return@withAccountTokenLock TokenRefreshItemReport(accountId, account.email, false, error = "缺少 Refresh Token")
            try {
                val proxy = proxyResolver.resolveFor(
                    email = account.email,
                    accountOverride = account.proxyUrlOverride,
                    groupId = account.groupId,
                    cachedGroups = cachedGroups,
                    cachedGlobalProxy = cachedGlobalProxy
                )
                val (resource, token) = refreshChannel(account.effectivePreference(), account.tokenScopePref) { imap ->
                    requestGraphScope(if (imap) "FULL" else account.scopeMode, account.lastScopeMode) { scope ->
                        oauthClient.refreshToken(account.clientId, refreshToken, scope, imap, proxy)
                    }
                }
                val (used, outcome) = token
                sessions.accept(account, refreshToken, resource, used.takeIf { resource == "GRAPH" }, outcome)
                TokenRefreshItemReport(account.id, account.email, true, rotated = outcome.rotated)
            } catch (e: CancellationException) {
                throw e
            } catch (e: StaleAuthorizationException) {
                TokenRefreshItemReport(account.id, account.email, false, error = e.message)
            } catch (e: Exception) {
                val status = if (e is OAuthInvalidGrantException) AccountStatus.AUTH_EXPIRED else AccountStatus.ERROR
                val detail = if (e is OAuthInvalidGrantException) e.message
                    else LoginErrorDiagnostics.diagnose(e.message, ProviderPreset.OUTLOOK)
                sessions.recordFailure(account, refreshToken, status, detail)
                TokenRefreshItemReport(account.id, account.email, false, error = detail)
            }
        }
    }

    fun refreshBatch(accountIds: List<Long>): Flow<TokenRefreshBatchProgress> = flow {
        val ids = accountIds.distinct()
        var rotated = 0
        var unrotated = 0
        var failed = 0
        emit(TokenRefreshBatchProgress(ids.size, 0, 0, 0, 0))
        if (ids.isEmpty()) return@flow
        channelFlow {
            val groups = database.groupDao().getAll().associateBy { it.id }
            val prefs = appPreferences.snapshot()
            rateLimiter.maxGlobalConcurrency = prefs.maxGlobalConcurrency
            rateLimiter.maxPerBucketConcurrency = prefs.maxPerBucketConcurrency
            runRefreshQueue(ids, prefs.maxGlobalConcurrency) { id ->
                val result = try {
                    refreshSingleAccountInternal(id, groups, prefs.globalProxyUrl)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    TokenRefreshItemReport(id, "", false, error = "无法更新邮箱授权状态")
                }
                send(result)
            }
        }.flowOn(Dispatchers.IO).collect { report ->
            when {
                !report.success -> failed++
                report.rotated -> rotated++
                else -> unrotated++
            }
            emit(TokenRefreshBatchProgress(ids.size, rotated + unrotated + failed, rotated, unrotated, failed, report.email))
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
            val target = database.accountDao().getByEmail(hintClean)
            val proxy = proxyResolver.resolveFor(hintClean, target?.proxyUrlOverride, target?.groupId ?: groupId)
            val outcome = oauthClient.exchangeCode(
                clientId = clientId.ifBlank { OutlookOAuthClient.DEFAULT_CLIENT_ID },
                code = authCode,
                codeVerifier = codeVerifier,
                redirectUri = redirectUri,
                proxy = proxy,
                imapScopeMode = imapScopeMode
            )
            val signedInEmail = if (imapScopeMode) {
                OutlookOAuthClient.extractEmailFromJwt(outcome.accessToken)
            } else {
                graphClient.fetchUserEmail(outcome.accessToken, proxy)
            }
            val email = resolveAuthorizedEmail(hintClean, signedInEmail, imapScopeMode)
            val now = System.currentTimeMillis()
            val channel = if (imapScopeMode) PreferredChannel.IMAP.name else PreferredChannel.GRAPH.name
            val scopeTag = if (imapScopeMode) "IMAP" else "GRAPH"
            val tokenExpiresAt = now + outcome.expiresInSeconds.coerceAtLeast(60L) * 1000L
            val accountDao = database.accountDao()
            val accountId = database.withTransaction {
                val existing = accountDao.getByEmail(email)
                val id = if (existing != null) {
                    accountDao.update(
                        existing.copy(
                            protocol = MailProtocol.OUTLOOK_GRAPH.name,
                            clientId = clientId.ifBlank { OutlookOAuthClient.DEFAULT_CLIENT_ID },
                            preferredChannel = channel,
                            tokenScopePref = scopeTag,
                            accessTokenExpiresAt = if (existing.scopeMode == "READ") null else tokenExpiresAt,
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
                    val inserted = accountDao.insertIgnore(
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
                    if (inserted <= 0L) error("保存账号失败")
                    database.folderDao().insertIgnore(
                        FolderEntity(accountId = inserted, remoteName = "INBOX", displayName = "收件箱", role = FolderRole.INBOX.name)
                    )
                    inserted
                }

                secretRepository.putSecret(id, SecretType.ACCESS_TOKEN, outcome.accessToken)
                outcome.newRefreshToken?.let {
                    secretRepository.putSecret(id, SecretType.REFRESH_TOKEN, it)
                }
                id
            }
            if (outcome.newRefreshToken != null) {
                val verified = refreshSingleAccount(accountId)
                check(verified.success) { "授权已保存，续期验证未通过，请在维护页检查" }
            }
            accountId
        }.onFailure { if (it is CancellationException) throw it }
    }
}
