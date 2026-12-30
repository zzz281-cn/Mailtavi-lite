package com.zmail.core.sync

import androidx.room.withTransaction
import com.zmail.core.graph.OAuthHttpException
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
import com.zmail.core.model.TokenRefreshOutcomeCode
import com.zmail.core.model.TokenRefreshSource
import com.zmail.core.model.TokenRefreshTrigger
import com.zmail.core.model.TokenRenewalPolicy
import com.zmail.core.model.TokenRenewalSettings
import com.zmail.core.network.BucketedRateLimiter
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.FolderEntity
import com.zmail.core.storage.GroupEntity
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.TokenRefreshHistoryEntity
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.storage.toTokenCandidateSnapshot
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
    val outcomeCode: TokenRefreshOutcomeCode = if (success) {
        if (rotated) TokenRefreshOutcomeCode.ROTATED else TokenRefreshOutcomeCode.VALID_UNROTATED
    } else {
        TokenRefreshOutcomeCode.UNKNOWN_ERROR
    },
    val error: String? = null
)

data class TokenRefreshBatchProgress(
    val total: Int,
    val completed: Int,
    val rotatedCount: Int,
    val validUnrotatedCount: Int,
    val failedCount: Int,
    val skippedCount: Int = 0,
    val needsAuthCount: Int = 0,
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

    /**
     * Unified manual expiring candidate selection.
     * Excludes disabled, non-Outlook, and explicitly invalidated accounts.
     */
    suspend fun getExpiringCandidateIds(
        daysAhead: Int? = null,
        settings: TokenRenewalSettings? = null,
        nowMs: Long = System.currentTimeMillis()
    ): List<Long> = withContext(Dispatchers.IO) {
        val effective = (settings ?: appPreferences.snapshot().toTokenRenewalSettings()).let {
            if (daysAhead != null) it.copy(leadDays = daysAhead) else it
        }.normalized()
        database.accountDao().getAllOutlookAccounts()
            .filter { TokenRenewalPolicy.isManualExpiringCandidate(it.toTokenCandidateSnapshot(), effective, nowMs) }
            .sortedBy { it.rtExpiresAt ?: Long.MIN_VALUE }
            .map { it.id }
    }

    /**
     * Unified background auto-renewal candidate selection.
     * Respects global & per-account switches, mode, lead days, unknown toggle,
     * time window, retry backoff, and stops on explicit invalidation.
     */
    suspend fun getAutoRenewCandidateIds(
        settings: TokenRenewalSettings? = null,
        nowMs: Long = System.currentTimeMillis(),
        ignoreTimeWindow: Boolean = false
    ): List<Long> = withContext(Dispatchers.IO) {
        val effective = (settings ?: appPreferences.snapshot().toTokenRenewalSettings()).normalized()
        database.accountDao().getAllOutlookAccounts()
            .filter {
                TokenRenewalPolicy.shouldAutoRenewCandidate(
                    candidate = it.toTokenCandidateSnapshot(),
                    settings = effective,
                    nowMs = nowMs,
                    ignoreTimeWindow = ignoreTimeWindow
                )
            }
            .sortedBy { it.rtExpiresAt ?: Long.MIN_VALUE }
            .map { it.id }
    }

    suspend fun recalculateAllSchedules(
        settings: TokenRenewalSettings? = null,
        nowMs: Long = System.currentTimeMillis()
    ) = withContext(Dispatchers.IO) {
        val effective = (settings ?: appPreferences.snapshot().toTokenRenewalSettings()).normalized()
        val accounts = database.accountDao().getAllOutlookAccounts()
        database.withTransaction {
            for (account in accounts) {
                val next = TokenRenewalPolicy.computeNextScheduledAt(
                    candidate = account.toTokenCandidateSnapshot(),
                    settings = effective,
                    nowMs = nowMs
                )
                if (next != account.nextScheduledAt) {
                    database.accountDao().updateNextScheduledAt(account.id, next)
                }
            }
        }
    }

    suspend fun recalculateAccountSchedule(
        accountId: Long,
        settings: TokenRenewalSettings? = null,
        nowMs: Long = System.currentTimeMillis()
    ) = withContext(Dispatchers.IO) {
        val account = database.accountDao().getById(accountId) ?: return@withContext
        val effective = (settings ?: appPreferences.snapshot().toTokenRenewalSettings()).normalized()
        val next = TokenRenewalPolicy.computeNextScheduledAt(
            candidate = account.toTokenCandidateSnapshot(),
            settings = effective,
            nowMs = nowMs
        )
        database.accountDao().updateNextScheduledAt(accountId, next)
    }

    suspend fun pruneExpiredHistory(nowMs: Long = System.currentTimeMillis()): Int = withContext(Dispatchers.IO) {
        database.tokenRefreshHistoryDao().pruneOlderThan(nowMs - TokenRenewalPolicy.HISTORY_RETENTION_MS)
    }

    suspend fun refreshSingleAccount(
        accountId: Long,
        origin: TokenRefreshSource = TokenRefreshSource.MANUAL_SINGLE,
        trigger: TokenRefreshTrigger = TokenRefreshTrigger.MANUAL_SINGLE
    ): TokenRefreshItemReport = withContext(Dispatchers.IO) {
        refreshSingleAccountInternal(
            accountId = accountId,
            origin = origin,
            trigger = trigger,
            cachedGroups = null,
            cachedGlobalProxy = null,
            cachedSettings = null
        )
    }

    internal suspend fun refreshSingleAccountInternal(
        accountId: Long,
        origin: TokenRefreshSource,
        trigger: TokenRefreshTrigger,
        cachedGroups: Map<Long, GroupEntity>?,
        cachedGlobalProxy: String?,
        cachedSettings: TokenRenewalSettings?
    ): TokenRefreshItemReport = renewals.run(accountId) {
        hybridBackend.withAccountTokenLock(accountId) {
            val settings = cachedSettings ?: appPreferences.snapshot().toTokenRenewalSettings()
            val account = database.accountDao().getById(accountId)
                ?: return@withAccountTokenLock TokenRefreshItemReport(
                    accountId, "", false, outcomeCode = TokenRefreshOutcomeCode.SKIPPED_STALE, error = "账号不存在"
                )
            if (account.status == AccountStatus.DISABLED.name) {
                sessions.recordSkipped(accountId, origin, trigger, TokenRefreshOutcomeCode.SKIPPED_DISABLED)
                return@withAccountTokenLock TokenRefreshItemReport(
                    accountId, account.email, false,
                    outcomeCode = TokenRefreshOutcomeCode.SKIPPED_DISABLED, error = "邮箱已停用"
                )
            }
            if (account.protocol != MailProtocol.OUTLOOK_GRAPH.name) {
                sessions.recordSkipped(accountId, origin, trigger, TokenRefreshOutcomeCode.SKIPPED_NON_OUTLOOK)
                return@withAccountTokenLock TokenRefreshItemReport(
                    accountId, account.email, false,
                    outcomeCode = TokenRefreshOutcomeCode.SKIPPED_NON_OUTLOOK, error = "此邮箱不使用 Outlook 授权"
                )
            }
            if (trigger == TokenRefreshTrigger.BACKGROUND_AUTO) {
                val nowCheck = System.currentTimeMillis()
                if (!settings.globalAutoRenewEnabled || settings.mode == com.zmail.core.model.TokenRenewalMode.MANUAL_ONLY || !account.autoRenew) {
                    sessions.recordSkipped(accountId, origin, trigger, TokenRefreshOutcomeCode.SKIPPED_MANUAL_DISABLED)
                    return@withAccountTokenLock TokenRefreshItemReport(
                        accountId, account.email, false,
                        outcomeCode = TokenRefreshOutcomeCode.SKIPPED_MANUAL_DISABLED, error = "未开启自动续期"
                    )
                }
                if (TokenRenewalPolicy.isExplicitlyInvalidated(account.status, account.needsReauth)) {
                    sessions.recordSkipped(accountId, origin, trigger, TokenRefreshOutcomeCode.AUTH_INVALID, "需重新授权，已跳过自动重试")
                    return@withAccountTokenLock TokenRefreshItemReport(
                        accountId, account.email, false,
                        outcomeCode = TokenRefreshOutcomeCode.AUTH_INVALID, error = "需重新授权"
                    )
                }
                if (!TokenRenewalPolicy.isInTimeWindow(nowCheck, settings.windowStartHour, settings.windowEndHour)) {
                    sessions.recordSkipped(accountId, origin, trigger, TokenRefreshOutcomeCode.SKIPPED_MANUAL_DISABLED, "超出允许时间窗口")
                    return@withAccountTokenLock TokenRefreshItemReport(
                        accountId, account.email, false,
                        outcomeCode = TokenRefreshOutcomeCode.SKIPPED_MANUAL_DISABLED, error = "超出允许时间窗口"
                    )
                }
                if (account.nextRetryAt != null && nowCheck < account.nextRetryAt!!) {
                    val waitSec = ((account.nextRetryAt!! - nowCheck + 999L) / 1000L).coerceAtLeast(1L)
                    val code = if (account.lastRefreshOutcome == TokenRefreshOutcomeCode.RATE_LIMITED.name) {
                        TokenRefreshOutcomeCode.SKIPPED_RATE_LIMIT_COOLDOWN
                    } else {
                        TokenRefreshOutcomeCode.SKIPPED_MANUAL_DISABLED
                    }
                    sessions.recordSkipped(accountId, origin, trigger, code, "退避冷却中，约 ${waitSec}s 后可重试")
                    return@withAccountTokenLock TokenRefreshItemReport(
                        accountId, account.email, false,
                        outcomeCode = code, error = "退避冷却中（约 ${waitSec}s）"
                    )
                }
                if (!TokenRenewalPolicy.shouldAutoRenewCandidate(
                        candidate = account.toTokenCandidateSnapshot(),
                        settings = settings,
                        nowMs = nowCheck
                    )
                ) {
                    val reason = when {
                        account.rtExpiresAt == null && !settings.includeUnknownExpiry -> "已关闭未知到期自动续期，跳过"
                        else -> "已不再满足自动续期条件，跳过"
                    }
                    sessions.recordSkipped(accountId, origin, trigger, TokenRefreshOutcomeCode.SKIPPED_NOT_DUE, reason)
                    return@withAccountTokenLock TokenRefreshItemReport(
                        accountId, account.email, false,
                        outcomeCode = TokenRefreshOutcomeCode.SKIPPED_NOT_DUE, error = reason
                    )
                }
            }
            // Server-mandated 429 Retry-After cooldown applies to manual retries as well.
            val cooldownNow = System.currentTimeMillis()
            if (TokenRenewalPolicy.isRateLimitCooldownActive(account.lastRefreshOutcome, account.nextRetryAt, cooldownNow)) {
                val waitSec = ((account.nextRetryAt!! - cooldownNow + 999L) / 1000L).coerceAtLeast(1L)
                sessions.recordSkipped(
                    accountId, origin, trigger,
                    TokenRefreshOutcomeCode.SKIPPED_RATE_LIMIT_COOLDOWN,
                    "服务器限流 429 冷却中，约 ${waitSec}s 后可重试"
                )
                return@withAccountTokenLock TokenRefreshItemReport(
                    accountId, account.email, false,
                    outcomeCode = TokenRefreshOutcomeCode.SKIPPED_RATE_LIMIT_COOLDOWN,
                    error = "服务器限流冷却中（约 ${waitSec}s）"
                )
            }
            val refreshToken = secretRepository.getSecret(account.id, SecretType.REFRESH_TOKEN)
                ?.takeIf { it.isNotBlank() }
                ?: run {
                    sessions.recordFailure(
                        source = account,
                        originalToken = "",
                        status = AccountStatus.AUTH_EXPIRED,
                        error = "缺少 Refresh Token，请重新授权",
                        origin = origin,
                        trigger = trigger,
                        channel = "NONE",
                        outcomeCode = TokenRefreshOutcomeCode.MISSING_TOKEN,
                        settings = settings
                    )
                    return@withAccountTokenLock TokenRefreshItemReport(
                        accountId, account.email, false,
                        outcomeCode = TokenRefreshOutcomeCode.MISSING_TOKEN, error = "缺少 Refresh Token"
                    )
                }

            val startedAt = System.currentTimeMillis()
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
                val finishedAt = System.currentTimeMillis()
                sessions.accept(
                    source = account,
                    originalToken = refreshToken,
                    resource = resource,
                    graphScope = used.takeIf { resource == "GRAPH" },
                    result = outcome,
                    now = finishedAt,
                    origin = origin,
                    trigger = trigger,
                    durationMs = finishedAt - startedAt,
                    settings = settings
                )
                val outcomeCode = if (outcome.rotated) {
                    TokenRefreshOutcomeCode.ROTATED
                } else {
                    TokenRefreshOutcomeCode.VALID_UNROTATED
                }
                TokenRefreshItemReport(account.id, account.email, true, rotated = outcome.rotated, outcomeCode = outcomeCode)
            } catch (e: CancellationException) {
                throw e
            } catch (e: StaleAuthorizationException) {
                sessions.recordSkipped(accountId, origin, trigger, TokenRefreshOutcomeCode.SKIPPED_STALE)
                TokenRefreshItemReport(
                    account.id, account.email, false,
                    outcomeCode = TokenRefreshOutcomeCode.SKIPPED_STALE, error = e.message
                )
            } catch (e: Exception) {
                val finishedAt = System.currentTimeMillis()
                val (status, code) = classifyOAuthFailure(e)
                val httpStatus = (e as? OAuthHttpException)?.httpStatus
                val retryAfterMs = (e as? OAuthHttpException)?.retryAfterMs
                val rawDetail = when {
                    code.isAuthInvalid || code == TokenRefreshOutcomeCode.RATE_LIMITED || code == TokenRefreshOutcomeCode.SERVER_ERROR -> e.message
                    else -> LoginErrorDiagnostics.diagnose(e.message, ProviderPreset.OUTLOOK)
                }
                val safeDetail = TokenRenewalPolicy.sanitizeHistoryMessage(rawDetail).ifBlank { code.displayName }
                sessions.recordFailure(
                    source = account,
                    originalToken = refreshToken,
                    status = status,
                    error = safeDetail,
                    now = finishedAt,
                    origin = origin,
                    trigger = trigger,
                    channel = account.effectivePreference(),
                    outcomeCode = code,
                    httpStatus = httpStatus,
                    retryAfterMs = retryAfterMs,
                    durationMs = finishedAt - startedAt,
                    settings = settings
                )
                TokenRefreshItemReport(account.id, account.email, false, outcomeCode = code, error = safeDetail)
            }
        }
    }

    fun refreshBatch(
        accountIds: List<Long>,
        origin: TokenRefreshSource = TokenRefreshSource.TOKEN_MANAGER,
        trigger: TokenRefreshTrigger = TokenRefreshTrigger.MANUAL_SELECTED
    ): Flow<TokenRefreshBatchProgress> = flow {
        val ids = accountIds.distinct()
        var rotated = 0
        var unrotated = 0
        var failed = 0
        var skipped = 0
        var needsAuth = 0
        emit(TokenRefreshBatchProgress(ids.size, 0, 0, 0, 0))
        if (ids.isEmpty()) return@flow
        channelFlow {
            val groups = database.groupDao().getAll().associateBy { it.id }
            val prefs = appPreferences.snapshot()
            val settings = prefs.toTokenRenewalSettings()
            rateLimiter.maxGlobalConcurrency = prefs.maxGlobalConcurrency
            rateLimiter.maxPerBucketConcurrency = prefs.maxPerBucketConcurrency
            val limit = minOf(settings.maxConcurrency, prefs.maxGlobalConcurrency).coerceAtLeast(1)
            runRefreshQueue(ids, limit) { id ->
                val result = try {
                    refreshSingleAccountInternal(id, origin, trigger, groups, prefs.globalProxyUrl, settings)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    TokenRefreshItemReport(id, "", false, outcomeCode = TokenRefreshOutcomeCode.UNKNOWN_ERROR, error = "无法更新邮箱授权状态")
                }
                send(result)
            }
        }.flowOn(Dispatchers.IO).collect { report ->
            when {
                report.success && report.rotated -> rotated++
                report.success -> unrotated++
                report.outcomeCode.isSkipped -> skipped++
                else -> {
                    failed++
                    if (report.outcomeCode.isAuthInvalid) needsAuth++
                }
            }
            emit(
                TokenRefreshBatchProgress(
                    total = ids.size,
                    completed = rotated + unrotated + failed + skipped,
                    rotatedCount = rotated,
                    validUnrotatedCount = unrotated,
                    failedCount = failed,
                    skippedCount = skipped,
                    needsAuthCount = needsAuth,
                    lastEmail = report.email
                )
            )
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
            val settings = appPreferences.snapshot().toTokenRenewalSettings()
            val channel = if (imapScopeMode) PreferredChannel.IMAP.name else PreferredChannel.GRAPH.name
            val scopeTag = if (imapScopeMode) "IMAP" else "GRAPH"
            val tokenExpiresAt = now + outcome.expiresInSeconds.coerceAtLeast(60L) * 1000L
            val estimatedExpiresAt = now + HybridMailBackend.DEFAULT_RT_LIFETIME_MS
            val accountDao = database.accountDao()
            val accountId = database.withTransaction {
                val existing = accountDao.getByEmail(email)
                val id = if (existing != null) {
                    val nextScheduled = TokenRenewalPolicy.computeNextScheduledAt(
                        candidate = existing.toTokenCandidateSnapshot().copy(
                            protocol = MailProtocol.OUTLOOK_GRAPH.name,
                            status = AccountStatus.ACTIVE.name,
                            estimatedExpiresAt = estimatedExpiresAt,
                            lastAttemptAt = now,
                            lastSuccessAt = now,
                            lastRotatedAt = now,
                            nextRetryAt = null,
                            consecutiveFailures = 0,
                            needsReauth = false
                        ),
                        settings = settings,
                        nowMs = now
                    )
                    accountDao.update(
                        existing.copy(
                            protocol = MailProtocol.OUTLOOK_GRAPH.name,
                            clientId = clientId.ifBlank { OutlookOAuthClient.DEFAULT_CLIENT_ID },
                            preferredChannel = channel,
                            tokenScopePref = scopeTag,
                            accessTokenExpiresAt = if (existing.scopeMode == "READ") null else tokenExpiresAt,
                            rtExpiresAt = estimatedExpiresAt,
                            lastRefreshAt = now,
                            lastRotatedAt = now,
                            lastAttemptAt = now,
                            lastSuccessAt = now,
                            nextScheduledAt = nextScheduled,
                            consecutiveFailures = 0,
                            nextRetryAt = null,
                            lastRefreshOutcome = TokenRefreshOutcomeCode.ROTATED.name,
                            needsReauth = false,
                            status = AccountStatus.ACTIVE.name,
                            lastSyncError = null,
                            updatedAt = now
                        )
                    )
                    existing.id
                } else {
                    val newEntity = AccountEntity(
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
                        rtExpiresAt = estimatedExpiresAt,
                        lastRefreshAt = now,
                        lastRotatedAt = now,
                        lastAttemptAt = now,
                        lastSuccessAt = now,
                        nextScheduledAt = null,
                        consecutiveFailures = 0,
                        nextRetryAt = null,
                        lastRefreshOutcome = TokenRefreshOutcomeCode.ROTATED.name,
                        needsReauth = false
                    )
                    val inserted = accountDao.insertIgnore(newEntity)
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
                database.tokenRefreshHistoryDao().insert(
                    TokenRefreshHistoryEntity(
                        accountId = id,
                        timestampMs = now,
                        source = TokenRefreshSource.OAUTH_CALLBACK.name,
                        triggerType = TokenRefreshTrigger.OAUTH_LOGIN.name,
                        channel = scopeTag,
                        outcome = TokenRefreshOutcomeCode.ROTATED.name,
                        rotated = outcome.newRefreshToken != null,
                        httpStatus = 200,
                        durationMs = 0L,
                        summary = "OAuth 授权完成"
                    )
                )
                id
            }
            if (outcome.newRefreshToken != null) {
                val verified = refreshSingleAccount(
                    accountId = accountId,
                    origin = TokenRefreshSource.OAUTH_CALLBACK,
                    trigger = TokenRefreshTrigger.OAUTH_LOGIN
                )
                check(verified.success) { "授权已保存，续期验证未通过，请在维护页检查" }
            }
            accountId
        }.onFailure { if (it is CancellationException) throw it }
    }
}
