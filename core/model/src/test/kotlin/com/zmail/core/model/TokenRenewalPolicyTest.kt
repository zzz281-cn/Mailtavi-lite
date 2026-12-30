package com.zmail.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class TokenRenewalPolicyTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val dayMs = TokenRenewalPolicy.DAY_MS

    private fun atLocal(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun candidate(
        id: Long = 1L,
        protocol: String = MailProtocol.OUTLOOK_GRAPH.name,
        status: String = AccountStatus.ACTIVE.name,
        autoRenew: Boolean = true,
        estimatedExpiresAt: Long? = null,
        lastAttemptAt: Long? = null,
        lastSuccessAt: Long? = null,
        lastRotatedAt: Long? = null,
        nextRetryAt: Long? = null,
        consecutiveFailures: Int = 0,
        needsReauth: Boolean = false
    ) = TokenCandidateSnapshot(
        accountId = id,
        protocol = protocol,
        status = status,
        autoRenew = autoRenew,
        estimatedExpiresAt = estimatedExpiresAt,
        lastAttemptAt = lastAttemptAt,
        lastSuccessAt = lastSuccessAt,
        lastRotatedAt = lastRotatedAt,
        nextRetryAt = nextRetryAt,
        consecutiveFailures = consecutiveFailures,
        needsReauth = needsReauth
    )

    @Test
    fun smartDailyLeadDaysBoundaryIsInclusive() {
        val now = atLocal(2026, 12, 30, 10)
        val settings = TokenRenewalSettings(leadDays = 7)

        val exactBoundary = candidate(estimatedExpiresAt = now + 7 * dayMs)
        val justOutside = candidate(estimatedExpiresAt = now + 7 * dayMs + 1L)
        val alreadyExpired = candidate(estimatedExpiresAt = now - dayMs)

        assertTrue(TokenRenewalPolicy.shouldAutoRenewCandidate(exactBoundary, settings, now, zone))
        assertFalse(TokenRenewalPolicy.shouldAutoRenewCandidate(justOutside, settings, now, zone))
        assertTrue(TokenRenewalPolicy.shouldAutoRenewCandidate(alreadyExpired, settings, now, zone))
        assertTrue(TokenRenewalPolicy.isManualExpiringCandidate(exactBoundary, settings, now))
        assertFalse(TokenRenewalPolicy.isManualExpiringCandidate(justOutside, settings, now))
    }

    @Test
    fun unknownExpiryRespectsToggleForAutoManualAndSchedule() {
        val now = atLocal(2026, 12, 30, 10)
        val unknown = candidate(estimatedExpiresAt = null)

        val includeSettings = TokenRenewalSettings(includeUnknownExpiry = true)
        assertTrue(TokenRenewalPolicy.shouldAutoRenewCandidate(unknown, includeSettings, now, zone))
        assertTrue(TokenRenewalPolicy.isManualExpiringCandidate(unknown, includeSettings, now))
        assertNotNull(TokenRenewalPolicy.computeNextScheduledAt(unknown, includeSettings, now, zone))

        val excludeSettings = TokenRenewalSettings(includeUnknownExpiry = false)
        assertFalse(TokenRenewalPolicy.shouldAutoRenewCandidate(unknown, excludeSettings, now, zone))
        assertFalse(TokenRenewalPolicy.isManualExpiringCandidate(unknown, excludeSettings, now))
        assertNull(TokenRenewalPolicy.computeNextScheduledAt(unknown, excludeSettings, now, zone))
    }

    @Test
    fun unrotatedWithinWindowSkipsSameDayAndContinuesNextDay() {
        val day1Morning = atLocal(2026, 12, 30, 9)
        val day1Evening = atLocal(2026, 12, 30, 20)
        val day2Morning = atLocal(2026, 12, 31, 9)
        val settings = TokenRenewalSettings(mode = TokenRenewalMode.SMART_DAILY, leadDays = 7)

        val expiringUnrotated = candidate(
            estimatedExpiresAt = day1Morning + 3 * dayMs,
            lastAttemptAt = day1Morning,
            lastSuccessAt = day1Morning,
            lastRotatedAt = null
        )

        assertFalse(TokenRenewalPolicy.shouldAutoRenewCandidate(expiringUnrotated, settings, day1Evening, zone))
        assertTrue(TokenRenewalPolicy.shouldAutoRenewCandidate(expiringUnrotated, settings, day2Morning, zone))

        val next = TokenRenewalPolicy.computeNextScheduledAt(expiringUnrotated, settings, day1Evening, zone)
        assertEquals(atLocal(2026, 12, 31, 0), next)
    }

    @Test
    fun globalAccountModeAndInvalidationSwitchesAreStrictlyRespected() {
        val now = atLocal(2026, 12, 30, 10)
        val expiring = candidate(estimatedExpiresAt = now + dayMs)

        assertFalse(
            TokenRenewalPolicy.shouldAutoRenewCandidate(
                expiring, TokenRenewalSettings(globalAutoRenewEnabled = false), now, zone
            )
        )
        assertFalse(
            TokenRenewalPolicy.shouldAutoRenewCandidate(
                expiring, TokenRenewalSettings(mode = TokenRenewalMode.MANUAL_ONLY), now, zone
            )
        )
        assertFalse(
            TokenRenewalPolicy.shouldAutoRenewCandidate(
                expiring.copy(autoRenew = false), TokenRenewalSettings(), now, zone
            )
        )
        assertFalse(
            TokenRenewalPolicy.shouldAutoRenewCandidate(
                expiring.copy(status = AccountStatus.DISABLED.name), TokenRenewalSettings(), now, zone
            )
        )
        assertFalse(
            TokenRenewalPolicy.shouldAutoRenewCandidate(
                expiring.copy(protocol = MailProtocol.IMAP_SMTP.name), TokenRenewalSettings(), now, zone
            )
        )
        val invalidated = expiring.copy(status = AccountStatus.AUTH_EXPIRED.name, needsReauth = true)
        assertFalse(TokenRenewalPolicy.shouldAutoRenewCandidate(invalidated, TokenRenewalSettings(), now, zone))
        assertFalse(TokenRenewalPolicy.isManualExpiringCandidate(invalidated, TokenRenewalSettings(), now))
        assertNull(TokenRenewalPolicy.computeNextScheduledAt(invalidated, TokenRenewalSettings(), now, zone))
    }

    @Test
    fun periodicModeChecksAnchorInterval() {
        val now = atLocal(2026, 12, 30, 10)
        val settings = TokenRenewalSettings(mode = TokenRenewalMode.PERIODIC, periodicIntervalDays = 10)

        val tooRecent = candidate(lastSuccessAt = now - 9 * dayMs)
        val due = candidate(lastSuccessAt = now - 10 * dayMs)

        assertFalse(TokenRenewalPolicy.shouldAutoRenewCandidate(tooRecent, settings, now, zone))
        assertTrue(TokenRenewalPolicy.shouldAutoRenewCandidate(due, settings, now, zone))
    }

    @Test
    fun timeWindowSupportsDaytimeAndOvernightWrapAround() {
        val t03 = atLocal(2026, 12, 30, 3)
        val t10 = atLocal(2026, 12, 30, 10)
        val t23 = atLocal(2026, 12, 30, 23)

        assertTrue(TokenRenewalPolicy.isInTimeWindow(t10, 8, 22, zone))
        assertFalse(TokenRenewalPolicy.isInTimeWindow(t03, 8, 22, zone))
        assertEquals(atLocal(2026, 12, 30, 8), TokenRenewalPolicy.nextWindowStartMs(t03, 8, 22, zone))
        assertEquals(atLocal(2026, 12, 31, 8), TokenRenewalPolicy.nextWindowStartMs(t23, 8, 22, zone))

        assertTrue(TokenRenewalPolicy.isInTimeWindow(t23, 22, 6, zone))
        assertTrue(TokenRenewalPolicy.isInTimeWindow(t03, 22, 6, zone))
        assertFalse(TokenRenewalPolicy.isInTimeWindow(t10, 22, 6, zone))
        assertEquals(atLocal(2026, 12, 30, 22), TokenRenewalPolicy.nextWindowStartMs(t10, 22, 6, zone))
    }

    @Test
    fun backoffAndRetryAfterRespectRateLimitHeaders() {
        val now = atLocal(2026, 12, 30, 10)
        assertEquals(5L * 60_000L, TokenRenewalPolicy.computeBackoffMs(1))
        assertEquals(15L * 60_000L, TokenRenewalPolicy.computeBackoffMs(2))
        assertEquals(60L * 60_000L, TokenRenewalPolicy.computeBackoffMs(3))
        assertEquals(24L * 60L * 60_000L, TokenRenewalPolicy.computeBackoffMs(20))

        assertEquals(120_000L, TokenRenewalPolicy.parseRetryAfterMs("120", now))
        assertEquals(120_000L, TokenRenewalPolicy.computeBackoffMs(1, retryAfterHeaderMs = 120_000L))
        assertEquals(
            TokenRenewalPolicy.MAX_RETRY_AFTER_MS,
            TokenRenewalPolicy.parseRetryAfterMs("9999999", now)
        )
        assertNull(TokenRenewalPolicy.parseRetryAfterMs("not-a-date", now))

        // HTTP-date parsing
        val httpDate = java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(
            java.time.Instant.ofEpochMilli(now + 180_000L).atZone(java.time.ZoneOffset.UTC)
        )
        assertEquals(180_000L, TokenRenewalPolicy.parseRetryAfterMs(httpDate, now))

        // Backoff blocks retry before nextRetryAt, allows retry right after even on same day
        val settings = TokenRenewalSettings(leadDays = 7)
        val waiting = candidate(
            estimatedExpiresAt = now + dayMs,
            lastAttemptAt = now - 60_000L,
            nextRetryAt = now + 120_000L,
            consecutiveFailures = 1
        )
        assertFalse(TokenRenewalPolicy.shouldAutoRenewCandidate(waiting, settings, now, zone))
        assertTrue(TokenRenewalPolicy.shouldAutoRenewCandidate(waiting, settings, now + 120_000L, zone))
    }

    @Test
    fun sanitizeHistoryMessageStripsTokensPasswordsJwtAndJson() {
        val jwt = "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.signature1234"
        val raw = "Failed Bearer superSecretBearer123 refresh_token=M.R3_BAY.verysecretpassword " +
            "access_token=\"abc123\" password=myPass!123 jwt=$jwt " +
            """{"error":"invalid_grant","access_token":"secretJsonTok"}"""
        val clean = TokenRenewalPolicy.sanitizeHistoryMessage(raw)

        assertFalse(clean.contains("superSecretBearer123"))
        assertFalse(clean.contains("M.R3_BAY.verysecretpassword"))
        assertFalse(clean.contains("abc123"))
        assertFalse(clean.contains("myPass!123"))
        assertFalse(clean.contains("signature1234"))
        assertFalse(clean.contains("secretJsonTok"))
        assertTrue(clean.length <= TokenRenewalPolicy.MAX_SUMMARY_LENGTH)
    }

    @Test
    fun healthClassificationCoversAllStates() {
        val now = atLocal(2026, 12, 30, 10)
        assertEquals(
            TokenHealthState.DISABLED,
            TokenRenewalPolicy.classifyHealth(MailProtocol.OUTLOOK_GRAPH.name, AccountStatus.DISABLED.name, null, 0, false, null, now)
        )
        assertEquals(
            TokenHealthState.NEEDS_AUTH,
            TokenRenewalPolicy.classifyHealth(MailProtocol.OUTLOOK_GRAPH.name, AccountStatus.ACTIVE.name, now + 30 * dayMs, 0, true, null, now)
        )
        assertEquals(
            TokenHealthState.RETRY_WAIT,
            TokenRenewalPolicy.classifyHealth(MailProtocol.OUTLOOK_GRAPH.name, AccountStatus.ERROR.name, now + 30 * dayMs, 2, false, now + 60_000L, now)
        )
        assertEquals(
            TokenHealthState.FAILED,
            TokenRenewalPolicy.classifyHealth(MailProtocol.OUTLOOK_GRAPH.name, AccountStatus.ERROR.name, now + 30 * dayMs, 1, false, now - 1000L, now)
        )
        assertEquals(
            TokenHealthState.UNKNOWN,
            TokenRenewalPolicy.classifyHealth(MailProtocol.OUTLOOK_GRAPH.name, AccountStatus.ACTIVE.name, null, 0, false, null, now)
        )
        assertEquals(
            TokenHealthState.EXPIRING,
            TokenRenewalPolicy.classifyHealth(MailProtocol.OUTLOOK_GRAPH.name, AccountStatus.ACTIVE.name, now + 2 * dayMs, 0, false, null, now, leadDays = 7)
        )
        assertEquals(
            TokenHealthState.HEALTHY,
            TokenRenewalPolicy.classifyHealth(MailProtocol.OUTLOOK_GRAPH.name, AccountStatus.ACTIVE.name, now + 30 * dayMs, 0, false, null, now, leadDays = 7)
        )
    }

    @Test
    fun rateLimitCooldownBlocksManualAndAutoOnlyWhileActive() {
        val now = atLocal(2026, 12, 30, 10)
        assertTrue(
            TokenRenewalPolicy.isRateLimitCooldownActive(
                TokenRefreshOutcomeCode.RATE_LIMITED.name, now + 30_000L, now
            )
        )
        assertFalse(
            TokenRenewalPolicy.isRateLimitCooldownActive(
                TokenRefreshOutcomeCode.RATE_LIMITED.name, now, now
            )
        )
        assertFalse(
            TokenRenewalPolicy.isRateLimitCooldownActive(
                TokenRefreshOutcomeCode.TRANSIENT_NETWORK.name, now + 30_000L, now
            )
        )
    }

    @Test
    fun strictWifiTransportPolicyRejectsNonWifiWhenRequired() {
        assertTrue(TokenRenewalPolicy.allowsNetworkTransport(requireWifi = false, hasWifiTransport = false))
        assertTrue(TokenRenewalPolicy.allowsNetworkTransport(requireWifi = false, hasWifiTransport = true))
        assertFalse(TokenRenewalPolicy.allowsNetworkTransport(requireWifi = true, hasWifiTransport = false))
        assertTrue(TokenRenewalPolicy.allowsNetworkTransport(requireWifi = true, hasWifiTransport = true))
    }

    @Test
    fun earliestWakeupDelayHandlesShortBackoffMissedWindowAndDisabled() {
        val now = atLocal(2026, 12, 30, 10)
        val settings = TokenRenewalSettings(windowStartHour = 0, windowEndHour = 24)

        val shortBackoff = candidate(
            estimatedExpiresAt = now + dayMs,
            nextRetryAt = now + 2 * 60_000L,
            consecutiveFailures = 1
        )
        assertEquals(
            2 * 60_000L,
            TokenRenewalPolicy.computeEarliestWakeupDelayMs(listOf(shortBackoff), settings, now, zone)
        )

        val windowSettings = TokenRenewalSettings(windowStartHour = 20, windowEndHour = 22)
        val due = candidate(estimatedExpiresAt = now + dayMs)
        assertEquals(
            10 * 60 * 60_000L,
            TokenRenewalPolicy.computeEarliestWakeupDelayMs(listOf(due), windowSettings, now, zone)
        )

        assertNull(
            TokenRenewalPolicy.computeEarliestWakeupDelayMs(
                listOf(due),
                settings.copy(mode = TokenRenewalMode.MANUAL_ONLY),
                now,
                zone
            )
        )
        assertNull(
            TokenRenewalPolicy.computeEarliestWakeupDelayMs(
                listOf(due.copy(needsReauth = true, status = AccountStatus.AUTH_EXPIRED.name)),
                settings,
                now,
                zone
            )
        )
    }
}
