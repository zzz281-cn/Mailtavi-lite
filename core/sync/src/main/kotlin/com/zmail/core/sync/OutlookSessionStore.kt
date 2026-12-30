package com.zmail.core.sync

import androidx.room.withTransaction
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.SecretType
import com.zmail.core.model.TokenRefreshOutcome
import com.zmail.core.model.TokenRefreshOutcomeCode
import com.zmail.core.model.TokenRefreshSource
import com.zmail.core.model.TokenRefreshTrigger
import com.zmail.core.model.TokenRenewalPolicy
import com.zmail.core.model.TokenRenewalSettings
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.TokenRefreshHistoryEntity
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.storage.toTokenCandidateSnapshot
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal class StaleAuthorizationException : IllegalStateException("邮箱授权已变更，请重新刷新")

/**
 * Shared transactional write-back for Graph sync, IMAP sync, manual refresh, and background renewal.
 *
 * Guarantees:
 * - Late responses never overwrite newer credentials, disabled status, client ID, scope, or channel.
 * - Verified unrotated success never extends estimated `rt_expires_at` or overwrites `last_rotated_at`.
 * - Failure never overwrites `last_success_at`, `rt_expires_at`, or `last_rotated_at`.
 * - Access Token and Refresh Token are strictly separated; RT updates happen inside the DB transaction.
 * - Explicit auth invalidation sets `needs_reauth = true` and clears `next_retry_at` / `next_scheduled_at`.
 * - History rows contain only sanitized categories/metadata — never tokens, passwords, or raw responses.
 */
internal class OutlookSessionStore(
    private val db: ZmailDatabase,
    private val secrets: SecretRepository
) {
    private suspend fun stillCurrent(source: AccountEntity, originalToken: String): Boolean {
        val live = db.accountDao().getById(source.id) ?: return false
        return live.status != AccountStatus.DISABLED.name && live.protocol == source.protocol &&
            live.clientId == source.clientId && live.scopeMode == source.scopeMode &&
            live.preferredChannel == source.preferredChannel &&
            secrets.getSecret(source.id, SecretType.REFRESH_TOKEN) == originalToken
    }

    suspend fun accept(
        source: AccountEntity,
        originalToken: String,
        resource: String,
        graphScope: String?,
        result: TokenRefreshOutcome,
        now: Long = System.currentTimeMillis(),
        origin: TokenRefreshSource = TokenRefreshSource.MANUAL_SINGLE,
        trigger: TokenRefreshTrigger = TokenRefreshTrigger.MANUAL_SINGLE,
        durationMs: Long = 0L,
        settings: TokenRenewalSettings = TokenRenewalSettings(),
        recordHistory: Boolean = true
    ) = withContext(NonCancellable) {
        db.withTransaction {
            if (!stillCurrent(source, originalToken)) throw StaleAuthorizationException()
            val id = source.id
            val dao = db.accountDao()
            val rotated = result.newRefreshToken?.takeIf { result.rotated && it.isNotBlank() }
            if (rotated != null) secrets.putSecret(id, SecretType.REFRESH_TOKEN, rotated)
            secrets.putSecret(id, SecretType.ACCESS_TOKEN, result.accessToken)
            if (graphScope != null) dao.rememberScope(id, graphScope)
            dao.updateAccessTokenCache(id, now + result.expiresInSeconds.coerceAtLeast(0L) * 1000L, resource, now)

            val newRtExpiresAt = if (rotated == null) source.rtExpiresAt else now + HybridMailBackend.DEFAULT_RT_LIFETIME_MS
            val newLastRotatedAt = if (rotated == null) source.lastRotatedAt else now
            val outcomeCode = if (rotated != null) TokenRefreshOutcomeCode.ROTATED else TokenRefreshOutcomeCode.VALID_UNROTATED

            val live = dao.getById(id) ?: source
            val nextScheduled = TokenRenewalPolicy.computeNextScheduledAt(
                candidate = live.toTokenCandidateSnapshot().copy(
                    status = AccountStatus.ACTIVE.name,
                    estimatedExpiresAt = newRtExpiresAt,
                    lastAttemptAt = now,
                    lastSuccessAt = now,
                    lastRotatedAt = newLastRotatedAt,
                    nextRetryAt = null,
                    consecutiveFailures = 0,
                    needsReauth = false
                ),
                settings = settings,
                nowMs = now
            )

            dao.updateTokenRefreshState(
                accountId = id,
                rtExpiresAt = newRtExpiresAt,
                lastRefreshAt = now,
                lastRotatedAt = newLastRotatedAt,
                lastAttemptAt = now,
                lastSuccessAt = now,
                nextScheduledAt = nextScheduled,
                consecutiveFailures = 0,
                nextRetryAt = null,
                lastRefreshOutcome = outcomeCode.name,
                needsReauth = false,
                status = AccountStatus.ACTIVE.name,
                error = null
            )

            if (recordHistory) {
                db.tokenRefreshHistoryDao().insert(
                    TokenRefreshHistoryEntity(
                        accountId = id,
                        timestampMs = now,
                        source = origin.name,
                        triggerType = trigger.name,
                        channel = resource,
                        outcome = outcomeCode.name,
                        rotated = rotated != null,
                        httpStatus = 200,
                        retryAfterMs = null,
                        durationMs = durationMs.coerceAtLeast(0L),
                        summary = outcomeCode.displayName
                    )
                )
            }
        }
    }

    suspend fun recordFailure(
        source: AccountEntity,
        originalToken: String,
        status: AccountStatus,
        error: String?,
        now: Long = System.currentTimeMillis(),
        origin: TokenRefreshSource = TokenRefreshSource.MANUAL_SINGLE,
        trigger: TokenRefreshTrigger = TokenRefreshTrigger.MANUAL_SINGLE,
        channel: String = "AUTO",
        outcomeCode: TokenRefreshOutcomeCode = if (status == AccountStatus.AUTH_EXPIRED) {
            TokenRefreshOutcomeCode.AUTH_INVALID
        } else {
            TokenRefreshOutcomeCode.UNKNOWN_ERROR
        },
        httpStatus: Int? = null,
        retryAfterMs: Long? = null,
        durationMs: Long = 0L,
        settings: TokenRenewalSettings = TokenRenewalSettings(),
        recordHistory: Boolean = true
    ) = withContext(NonCancellable) {
        db.withTransaction {
            if (!stillCurrent(source, originalToken)) return@withTransaction
            val live = db.accountDao().getById(source.id) ?: return@withTransaction
            val sanitizedError = TokenRenewalPolicy.sanitizeHistoryMessage(error).takeIf { it.isNotBlank() }
            val authInvalid = outcomeCode.isAuthInvalid || status == AccountStatus.AUTH_EXPIRED
            val newFailures = (live.consecutiveFailures + 1).coerceAtLeast(1)
            val effectiveRetryAfter = if (authInvalid) {
                null
            } else {
                TokenRenewalPolicy.computeBackoffMs(newFailures, retryAfterMs)
            }
            val nextRetryAt = if (authInvalid) null else now + effectiveRetryAfter!!
            val nextScheduled = if (authInvalid) {
                null
            } else {
                TokenRenewalPolicy.computeNextScheduledAt(
                    candidate = live.toTokenCandidateSnapshot().copy(
                        status = status.name,
                        lastAttemptAt = now,
                        nextRetryAt = nextRetryAt,
                        consecutiveFailures = newFailures,
                        needsReauth = false
                    ),
                    settings = settings,
                    nowMs = now
                )
            }

            // Never overwrite rt_expires_at, last_rotated_at, or last_success_at on failure.
            db.accountDao().updateTokenRefreshState(
                accountId = source.id,
                rtExpiresAt = live.rtExpiresAt,
                lastRefreshAt = now,
                lastRotatedAt = live.lastRotatedAt,
                lastAttemptAt = now,
                lastSuccessAt = live.lastSuccessAt,
                nextScheduledAt = nextScheduled,
                consecutiveFailures = newFailures,
                nextRetryAt = nextRetryAt,
                lastRefreshOutcome = outcomeCode.name,
                needsReauth = authInvalid,
                status = status.name,
                error = sanitizedError
            )

            if (recordHistory) {
                db.tokenRefreshHistoryDao().insert(
                    TokenRefreshHistoryEntity(
                        accountId = source.id,
                        timestampMs = now,
                        source = origin.name,
                        triggerType = trigger.name,
                        channel = channel,
                        outcome = outcomeCode.name,
                        rotated = false,
                        httpStatus = httpStatus,
                        retryAfterMs = retryAfterMs,
                        durationMs = durationMs.coerceAtLeast(0L),
                        summary = sanitizedError ?: outcomeCode.displayName
                    )
                )
            }
        }
    }

    suspend fun recordSkipped(
        accountId: Long,
        origin: TokenRefreshSource,
        trigger: TokenRefreshTrigger,
        outcomeCode: TokenRefreshOutcomeCode,
        summary: String = outcomeCode.displayName,
        now: Long = System.currentTimeMillis()
    ) {
        runCatching {
            val account = db.accountDao().getById(accountId) ?: return
            db.tokenRefreshHistoryDao().insert(
                TokenRefreshHistoryEntity(
                    accountId = account.id,
                    timestampMs = now,
                    source = origin.name,
                    triggerType = trigger.name,
                    channel = "NONE",
                    outcome = outcomeCode.name,
                    rotated = false,
                    httpStatus = null,
                    retryAfterMs = null,
                    durationMs = 0L,
                    summary = TokenRenewalPolicy.sanitizeHistoryMessage(summary).ifBlank { outcomeCode.displayName }
                )
            )
        }
    }
}
