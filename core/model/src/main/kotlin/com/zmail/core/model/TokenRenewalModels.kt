package com.zmail.core.model

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@Serializable
enum class TokenRenewalMode(val displayName: String, val description: String) {
    SMART_DAILY("智能每日", "每日检查预计临期账号；未轮换且仍在窗口内时次日继续"),
    PERIODIC("固定周期", "按自定义天数周期尝试续期已开启自动续期的账号"),
    MANUAL_ONLY("仅手动", "关闭自动后台续期，仅在手动触发时刷新")
}

@Serializable
enum class TokenHealthState(val displayName: String) {
    HEALTHY("健康"),
    EXPIRING("临期"),
    UNKNOWN("未知"),
    RETRY_WAIT("待重试"),
    FAILED("失败"),
    NEEDS_AUTH("需授权"),
    DISABLED("已停用")
}

@Serializable
enum class TokenRefreshTrigger(val displayName: String) {
    MANUAL_SINGLE("手动单个"),
    MANUAL_SELECTED("手动选中"),
    MANUAL_EXPIRING("手动临期"),
    MANUAL_ALL("手动全量"),
    MANUAL_RETRY_FAILED("重试失败"),
    BACKGROUND_AUTO("后台自动"),
    OAUTH_LOGIN("OAuth 授权"),
    MAIL_SYNC("收发信触发"),
    CREDENTIAL_UPDATE("凭据更新")
}

@Serializable
enum class TokenRefreshSource(val displayName: String) {
    TOKEN_MANAGER("Token 管理"),
    ACCOUNTS_LIBRARY("邮箱库"),
    BACKGROUND_WORKER("后台任务"),
    GRAPH_SYNC("Graph 同步"),
    IMAP_SYNC("IMAP 同步"),
    OAUTH_CALLBACK("授权回调"),
    MANUAL_SINGLE("单账号刷新")
}

@Serializable
enum class TokenRefreshOutcomeCode(val displayName: String) {
    ROTATED("已轮换"),
    VALID_UNROTATED("有效未轮换"),
    TRANSIENT_NETWORK("网络波动"),
    RATE_LIMITED("请求限流"),
    SERVER_ERROR("服务异常"),
    AUTH_INVALID("授权失效"),
    SCOPE_DENIED("权限不足"),
    UNAUTHORIZED_CLIENT("客户端未授权"),
    MISSING_TOKEN("缺少凭据"),
    SKIPPED_DISABLED("已停用跳过"),
    SKIPPED_NON_OUTLOOK("非 Outlook 跳过"),
    SKIPPED_MANUAL_DISABLED("未开启自动续期"),
    SKIPPED_STALE("授权已变更"),
    SKIPPED_RATE_LIMIT_COOLDOWN("限流冷却中"),
    SKIPPED_NOT_DUE("已不满足续期条件"),
    CANCELLED("已取消"),
    UNKNOWN_ERROR("其他错误");

    val isSuccess: Boolean
        get() = this == ROTATED || this == VALID_UNROTATED

    val isAuthInvalid: Boolean
        get() = this == AUTH_INVALID || this == SCOPE_DENIED ||
            this == UNAUTHORIZED_CLIENT || this == MISSING_TOKEN

    val isRetryableFailure: Boolean
        get() = this == TRANSIENT_NETWORK || this == RATE_LIMITED ||
            this == SERVER_ERROR || this == UNKNOWN_ERROR

    val isSkipped: Boolean
        get() = this == SKIPPED_DISABLED || this == SKIPPED_NON_OUTLOOK ||
            this == SKIPPED_MANUAL_DISABLED || this == SKIPPED_STALE ||
            this == SKIPPED_RATE_LIMIT_COOLDOWN || this == SKIPPED_NOT_DUE || this == CANCELLED
}

@Serializable
enum class TokenBatchRunMode(val displayName: String) {
    ALL("全量续期"),
    SELECTED("选中续期"),
    EXPIRING("临期续期"),
    SINGLE("单个刷新"),
    RETRY_FAILED("仅重试失败")
}

@Serializable
enum class TokenBatchJobStatus(val displayName: String) {
    RUNNING("运行中"),
    PAUSED("已暂停"),
    CANCELLED("已取消"),
    COMPLETED("已完成"),
    FAILED("已中断")
}

@Serializable
enum class TokenBatchItemState {
    PENDING,
    RUNNING,
    DONE,
    FAILED,
    SKIPPED,
    CANCELLED
}

@Serializable
enum class TokenHistoryRange(val days: Int, val label: String) {
    DAYS_7(7, "7天"),
    DAYS_30(30, "30天"),
    DAYS_90(90, "90天"),
    DAYS_180(180, "180天")
}

@Serializable
data class TokenRenewalSettings(
    val globalAutoRenewEnabled: Boolean = true,
    val mode: TokenRenewalMode = TokenRenewalMode.SMART_DAILY,
    val leadDays: Int = DEFAULT_LEAD_DAYS,
    val includeUnknownExpiry: Boolean = true,
    val periodicIntervalDays: Int = DEFAULT_PERIODIC_INTERVAL_DAYS,
    val windowStartHour: Int = 0,
    val windowEndHour: Int = 24,
    val requireWifi: Boolean = false,
    val requireCharging: Boolean = false,
    val batchSize: Int = DEFAULT_BATCH_SIZE,
    val maxConcurrency: Int = DEFAULT_MAX_CONCURRENCY
) {
    fun normalized(): TokenRenewalSettings = copy(
        leadDays = leadDays.coerceIn(1, 30),
        periodicIntervalDays = periodicIntervalDays.coerceIn(1, 30),
        windowStartHour = windowStartHour.coerceIn(0, 23),
        windowEndHour = windowEndHour.coerceIn(1, 24),
        batchSize = batchSize.coerceIn(5, 100),
        maxConcurrency = maxConcurrency.coerceIn(1, 8)
    )

    val isAllDayWindow: Boolean
        get() = windowStartHour == 0 && windowEndHour == 24 || windowStartHour == windowEndHour

    companion object {
        const val DEFAULT_LEAD_DAYS = 7
        const val DEFAULT_PERIODIC_INTERVAL_DAYS = 7
        const val DEFAULT_BATCH_SIZE = 20
        const val DEFAULT_MAX_CONCURRENCY = 3
    }
}

data class TokenCandidateSnapshot(
    val accountId: Long,
    val protocol: String,
    val status: String,
    val autoRenew: Boolean,
    val estimatedExpiresAt: Long?,
    val lastAttemptAt: Long?,
    val lastSuccessAt: Long?,
    val lastRotatedAt: Long?,
    val nextRetryAt: Long?,
    val consecutiveFailures: Int,
    val needsReauth: Boolean
)

/**
 * Pure domain rules for Outlook OAuth token lifecycle, candidate selection,
 * scheduling, backoff, Retry-After parsing, and history sanitization.
 *
 * Note: Microsoft personal Refresh Token expiry (~90 days rolling) is only an
 * estimate; unrotated refreshes never extend `estimatedExpiresAt`.
 */
object TokenRenewalPolicy {
    const val DAY_MS: Long = 24L * 60 * 60 * 1000L
    const val HOUR_MS: Long = 60L * 60 * 1000L
    const val MINUTE_MS: Long = 60L * 1000L
    const val DEFAULT_ESTIMATED_RT_LIFETIME_MS: Long = 90L * DAY_MS
    const val HISTORY_RETENTION_MS: Long = 180L * DAY_MS
    const val MIN_SAME_DAY_GUARD_MS: Long = 12L * HOUR_MS
    const val MAX_RETRY_AFTER_MS: Long = 7L * DAY_MS
    const val MAX_SUMMARY_LENGTH: Int = 160

    private val BACKOFF_STEPS_MS = longArrayOf(
        5L * MINUTE_MS,
        15L * MINUTE_MS,
        1L * HOUR_MS,
        4L * HOUR_MS,
        12L * HOUR_MS,
        24L * HOUR_MS
    )

    private val SECRET_KEY_VALUE_REGEX = Regex(
        """(?i)(access_token|refresh_token|id_token|client_secret|password|authorization|cookie|set-cookie)\s*[:=]\s*("[^"]*"|'[^']*'|[^\s&,;}\]]+)"""
    )
    private val BEARER_REGEX = Regex("""(?i)\bBearer\s+[A-Za-z0-9._~+/=-]+""")
    private val JWT_REGEX = Regex("""\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{4,}\b""")
    private val LONG_OPAQUE_REGEX = Regex("""\b[A-Za-z0-9._~+/=-]{40,}\b""")
    private val JSON_BLOCK_REGEX = Regex("""\{[\s\S]*\}""")
    private val WHITESPACE_REGEX = Regex("""\s+""")

    fun isExplicitlyInvalidated(status: String, needsReauth: Boolean): Boolean =
        needsReauth || status == AccountStatus.AUTH_EXPIRED.name

    fun classifyHealth(
        protocol: String,
        status: String,
        estimatedExpiresAt: Long?,
        consecutiveFailures: Int,
        needsReauth: Boolean,
        nextRetryAt: Long?,
        nowMs: Long,
        leadDays: Int = TokenRenewalSettings.DEFAULT_LEAD_DAYS
    ): TokenHealthState {
        if (status == AccountStatus.DISABLED.name) return TokenHealthState.DISABLED
        if (protocol != MailProtocol.OUTLOOK_GRAPH.name) return TokenHealthState.DISABLED
        if (isExplicitlyInvalidated(status, needsReauth)) return TokenHealthState.NEEDS_AUTH
        if (nextRetryAt != null && nextRetryAt > nowMs && consecutiveFailures > 0) {
            return TokenHealthState.RETRY_WAIT
        }
        if (status == AccountStatus.ERROR.name || consecutiveFailures > 0) {
            return TokenHealthState.FAILED
        }
        if (estimatedExpiresAt == null) return TokenHealthState.UNKNOWN
        val threshold = nowMs + leadDays.coerceIn(1, 30) * DAY_MS
        return if (estimatedExpiresAt <= threshold) TokenHealthState.EXPIRING else TokenHealthState.HEALTHY
    }

    /**
     * Evaluates whether a local timestamp falls inside `[startHour, endHour)`.
     * Supports all-day (`0..24` or `start == end`) and overnight wrap-around (`22..6`).
     */
    fun isInTimeWindow(
        epochMs: Long,
        startHour: Int,
        endHour: Int,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Boolean {
        val start = startHour.coerceIn(0, 23)
        val end = endHour.coerceIn(1, 24)
        if ((start == 0 && end == 24) || start == end) return true
        val hour = Instant.ofEpochMilli(epochMs).atZone(zoneId).hour
        return if (start < end) {
            hour in start until end
        } else {
            hour >= start || hour < end
        }
    }

    /**
     * Returns the earliest epoch millis >= [fromMs] that falls inside the preferred time window.
     */
    fun nextWindowStartMs(
        fromMs: Long,
        startHour: Int,
        endHour: Int,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Long {
        val start = startHour.coerceIn(0, 23)
        val end = endHour.coerceIn(1, 24)
        if ((start == 0 && end == 24) || start == end) return fromMs
        if (isInTimeWindow(fromMs, start, end, zoneId)) return fromMs
        val zdt = Instant.ofEpochMilli(fromMs).atZone(zoneId)
        val todayStart = zdt.toLocalDate().atTime(start, 0).atZone(zoneId)
        return if (todayStart.toInstant().toEpochMilli() > fromMs) {
            todayStart.toInstant().toEpochMilli()
        } else {
            zdt.toLocalDate().plusDays(1).atTime(start, 0).atZone(zoneId).toInstant().toEpochMilli()
        }
    }

    private fun startOfNextLocalDayMs(
        epochMs: Long,
        startHour: Int,
        endHour: Int,
        zoneId: ZoneId
    ): Long {
        val zdt = Instant.ofEpochMilli(epochMs).atZone(zoneId)
        val start = startHour.coerceIn(0, 23)
        val end = endHour.coerceIn(1, 24)
        val targetHour = if ((start == 0 && end == 24) || start == end) 0 else start
        return zdt.toLocalDate().plusDays(1).atTime(targetHour, 0).atZone(zoneId).toInstant().toEpochMilli()
    }

    private fun sameLocalDay(aMs: Long, bMs: Long, zoneId: ZoneId): Boolean {
        val a = Instant.ofEpochMilli(aMs).atZone(zoneId).toLocalDate()
        val b = Instant.ofEpochMilli(bMs).atZone(zoneId).toLocalDate()
        return a == b
    }

    /**
     * Unified eligibility check for MANUAL expiring refresh or display count.
     * Does NOT require `autoRenew == true`, but excludes disabled, non-Outlook,
     * and explicitly invalidated accounts (which require interactive re-auth).
     */
    fun isManualExpiringCandidate(
        candidate: TokenCandidateSnapshot,
        settings: TokenRenewalSettings,
        nowMs: Long
    ): Boolean {
        if (candidate.protocol != MailProtocol.OUTLOOK_GRAPH.name) return false
        if (candidate.status == AccountStatus.DISABLED.name) return false
        if (isExplicitlyInvalidated(candidate.status, candidate.needsReauth)) return false
        val norm = settings.normalized()
        val expiry = candidate.estimatedExpiresAt
        return if (expiry == null) {
            norm.includeUnknownExpiry
        } else {
            expiry <= nowMs + norm.leadDays * DAY_MS
        }
    }

    /**
     * Unified eligibility check for BACKGROUND automatic renewal.
     * Respects global & per-account switches, mode, lead days, unknown toggle,
     * time window, retry backoff, and stops on explicit invalidation.
     */
    fun shouldAutoRenewCandidate(
        candidate: TokenCandidateSnapshot,
        settings: TokenRenewalSettings,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
        ignoreTimeWindow: Boolean = false
    ): Boolean {
        val norm = settings.normalized()
        if (!norm.globalAutoRenewEnabled) return false
        if (norm.mode == TokenRenewalMode.MANUAL_ONLY) return false
        if (candidate.protocol != MailProtocol.OUTLOOK_GRAPH.name) return false
        if (candidate.status == AccountStatus.DISABLED.name) return false
        if (!candidate.autoRenew) return false
        if (isExplicitlyInvalidated(candidate.status, candidate.needsReauth)) return false
        if (!ignoreTimeWindow && !isInTimeWindow(nowMs, norm.windowStartHour, norm.windowEndHour, zoneId)) {
            return false
        }
        val retryAt = candidate.nextRetryAt
        if (retryAt != null && nowMs < retryAt) {
            return false
        }
        // If there's an expired backoff/retry timer, allow retrying now even on the same day.
        val retryDue = retryAt != null && nowMs >= retryAt && candidate.consecutiveFailures > 0
        if (!retryDue) {
            val lastAttempt = candidate.lastAttemptAt
            if (lastAttempt != null && sameLocalDay(lastAttempt, nowMs, zoneId) &&
                nowMs - lastAttempt < DAY_MS
            ) {
                return false
            }
        }
        return when (norm.mode) {
            TokenRenewalMode.MANUAL_ONLY -> false
            TokenRenewalMode.SMART_DAILY -> {
                val expiry = candidate.estimatedExpiresAt
                if (expiry == null) {
                    norm.includeUnknownExpiry
                } else {
                    expiry <= nowMs + norm.leadDays * DAY_MS
                }
            }
            TokenRenewalMode.PERIODIC -> {
                val anchor = candidate.lastSuccessAt ?: candidate.lastRotatedAt
                if (anchor == null) {
                    norm.includeUnknownExpiry
                } else {
                    nowMs - anchor >= norm.periodicIntervalDays * DAY_MS
                }
            }
        }
    }

    /**
     * Computes the next planned automatic check timestamp for display and scheduling.
     * Returns `null` when automatic renewal is disabled, manual-only, non-Outlook,
     * stopped due to re-auth required, or excluded by `includeUnknownExpiry = false`.
     */
    fun computeNextScheduledAt(
        candidate: TokenCandidateSnapshot,
        settings: TokenRenewalSettings,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Long? {
        val norm = settings.normalized()
        if (!norm.globalAutoRenewEnabled) return null
        if (norm.mode == TokenRenewalMode.MANUAL_ONLY) return null
        if (candidate.protocol != MailProtocol.OUTLOOK_GRAPH.name) return null
        if (candidate.status == AccountStatus.DISABLED.name) return null
        if (!candidate.autoRenew) return null
        if (isExplicitlyInvalidated(candidate.status, candidate.needsReauth)) return null

        val retryAt = candidate.nextRetryAt
        if (retryAt != null && retryAt > nowMs) {
            return nextWindowStartMs(retryAt, norm.windowStartHour, norm.windowEndHour, zoneId)
        }

        val alreadyAttemptedToday = candidate.lastAttemptAt != null &&
            sameLocalDay(candidate.lastAttemptAt, nowMs, zoneId) &&
            nowMs - candidate.lastAttemptAt < DAY_MS
        val earliestCheck = if (alreadyAttemptedToday) {
            startOfNextLocalDayMs(nowMs, norm.windowStartHour, norm.windowEndHour, zoneId)
        } else {
            nextWindowStartMs(nowMs, norm.windowStartHour, norm.windowEndHour, zoneId)
        }

        return when (norm.mode) {
            TokenRenewalMode.MANUAL_ONLY -> null
            TokenRenewalMode.SMART_DAILY -> {
                val expiry = candidate.estimatedExpiresAt
                if (expiry == null) {
                    if (norm.includeUnknownExpiry) earliestCheck else null
                } else {
                    val windowOpenMs = expiry - norm.leadDays * DAY_MS
                    if (windowOpenMs <= earliestCheck) {
                        earliestCheck
                    } else {
                        nextWindowStartMs(windowOpenMs, norm.windowStartHour, norm.windowEndHour, zoneId)
                    }
                }
            }
            TokenRenewalMode.PERIODIC -> {
                val anchor = candidate.lastSuccessAt ?: candidate.lastRotatedAt
                if (anchor == null) {
                    if (norm.includeUnknownExpiry) earliestCheck else null
                } else {
                    val target = anchor + norm.periodicIntervalDays * DAY_MS
                    val effective = maxOf(target, earliestCheck)
                    nextWindowStartMs(effective, norm.windowStartHour, norm.windowEndHour, zoneId)
                }
            }
        }
    }

    /**
     * Parses HTTP `Retry-After` header value (delta-seconds or HTTP-date).
     */
    fun parseRetryAfterMs(headerValue: String?, nowMs: Long = System.currentTimeMillis()): Long? {
        val raw = headerValue?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        raw.toLongOrNull()?.let { seconds ->
            return (seconds.coerceAtLeast(1L) * 1000L).coerceAtMost(MAX_RETRY_AFTER_MS)
        }
        return runCatching {
            val targetMs = ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME)
                .toInstant()
                .toEpochMilli()
            (targetMs - nowMs).coerceIn(1_000L, MAX_RETRY_AFTER_MS)
        }.getOrNull()
    }

    fun computeBackoffMs(consecutiveFailures: Int, retryAfterHeaderMs: Long? = null): Long {
        if (retryAfterHeaderMs != null && retryAfterHeaderMs > 0L) {
            return retryAfterHeaderMs.coerceIn(1_000L, MAX_RETRY_AFTER_MS)
        }
        val idx = (consecutiveFailures - 1).coerceIn(0, BACKOFF_STEPS_MS.lastIndex)
        return BACKOFF_STEPS_MS[idx]
    }

    /**
     * Removes tokens, passwords, JWTs, bearer values, JSON payloads, and long opaque secrets
     * before persisting any diagnostic/summary text into history or logs.
     */
    fun sanitizeHistoryMessage(raw: String?): String {
        val input = raw?.trim().orEmpty()
        if (input.isEmpty()) return ""
        return input
            .replace(JSON_BLOCK_REGEX, "[redacted-payload]")
            .replace(BEARER_REGEX, "Bearer [redacted]")
            .replace(JWT_REGEX, "[redacted-jwt]")
            .replace(SECRET_KEY_VALUE_REGEX) { match -> "${match.groupValues[1]}=[redacted]" }
            .replace(LONG_OPAQUE_REGEX, "[redacted]")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
            .take(MAX_SUMMARY_LENGTH)
    }

    fun defaultSummaryFor(outcome: TokenRefreshOutcomeCode): String = outcome.displayName

    fun formatDurationMs(durationMs: Long): String = when {
        durationMs < 1000L -> "${durationMs.coerceAtLeast(0L)}ms"
        else -> String.format(Locale.ROOT, "%.1fs", durationMs / 1000.0)
    }

    /**
     * Checks whether an active server-mandated 429 `Retry-After` cooldown should block
     * a refresh attempt (applies to BOTH background auto-renew and manual retries).
     */
    fun isRateLimitCooldownActive(
        lastRefreshOutcome: String?,
        nextRetryAt: Long?,
        nowMs: Long
    ): Boolean = lastRefreshOutcome == TokenRefreshOutcomeCode.RATE_LIMITED.name &&
        nextRetryAt != null && nowMs < nextRetryAt

    /**
     * Strict Wi-Fi policy helper: WorkManager's `UNMETERED` can be satisfied by Ethernet or VPN,
     * so when `requireWifi` is enabled we must also verify an actual Wi-Fi transport.
     */
    fun allowsNetworkTransport(requireWifi: Boolean, hasWifiTransport: Boolean): Boolean =
        !requireWifi || hasWifiTransport

    /**
     * Computes the earliest delay (clamped to `[minDelayMs, maxDelayMs]`) until the next
     * background check is needed for any auto-renew account (either missed/next window
     * or an upcoming retry/backoff expiry). Returns `null` if no accounts need scheduling.
     */
    fun computeEarliestWakeupDelayMs(
        candidates: List<TokenCandidateSnapshot>,
        settings: TokenRenewalSettings,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
        minDelayMs: Long = MINUTE_MS,
        maxDelayMs: Long = DAY_MS
    ): Long? {
        val norm = settings.normalized()
        if (!norm.globalAutoRenewEnabled || norm.mode == TokenRenewalMode.MANUAL_ONLY) return null
        val earliestMs = candidates.mapNotNull { candidate ->
            computeNextScheduledAt(candidate, norm, nowMs, zoneId)
        }.minOrNull() ?: return null
        val rawDelay = earliestMs - nowMs
        return rawDelay.coerceIn(minDelayMs, maxDelayMs)
    }
}
