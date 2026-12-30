package com.zmail.core.sync

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.SecretType
import com.zmail.core.model.TokenRefreshOutcome
import com.zmail.core.model.TokenRefreshOutcomeCode
import com.zmail.core.model.TokenRefreshSource
import com.zmail.core.model.TokenRefreshTrigger
import com.zmail.core.model.TokenRenewalPolicy
import com.zmail.core.security.CredentialVault
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.GroupEntity
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.TokenRefreshHistoryEntity
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OutlookSessionStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, ZmailDatabase::class.java).build()
    private val vault = object : CredentialVault {
        override fun encrypt(plain: ByteArray, associatedData: ByteArray) = plain
        override fun decrypt(cipher: ByteArray, associatedData: ByteArray) = cipher
    }
    private val secrets = SecretRepository(db.accountSecretDao(), vault)
    private val sessions = OutlookSessionStore(db, secrets)
    private val account = AccountEntity(
        id = 1,
        email = "example@example.invalid",
        displayName = "Example",
        protocol = "OUTLOOK_GRAPH",
        providerPreset = "outlook",
        imapHost = "example.invalid",
        autoRenew = true
    )
    private val refreshed = TokenRefreshOutcome("access", "rotated", true, 3600L)

    @Before fun setUp() = runBlocking {
        db.groupDao().insert(GroupEntity(id = 1, name = "Default"))
        db.accountDao().insertIgnore(account)
        secrets.putSecret(1, SecretType.REFRESH_TOKEN, "initial")
    }

    @After fun close() = db.close()

    @Test fun refreshCommitsAllFieldsAndUnrotatedRefreshKeepsExpiry() = runBlocking {
        sessions.accept(account, "initial", "GRAPH", "READ", refreshed, now = 100L)
        val updated = db.accountDao().getById(1)!!
        assertEquals(3_600_100L, updated.accessTokenExpiresAt)
        assertEquals("READ", updated.lastScopeMode)
        assertEquals("AUTO", updated.preferredChannel)
        assertEquals("rotated", secrets.getSecret(1, SecretType.REFRESH_TOKEN))
        assertEquals("access", secrets.getSecret(1, SecretType.ACCESS_TOKEN))
        assertEquals(100L, updated.lastAttemptAt)
        assertEquals(100L, updated.lastSuccessAt)
        assertEquals(100L, updated.lastRotatedAt)
        assertEquals(0, updated.consecutiveFailures)
        assertFalse(updated.needsReauth)
        assertEquals(TokenRefreshOutcomeCode.ROTATED.name, updated.lastRefreshOutcome)

        sessions.accept(updated, "rotated", "GRAPH", "READ", refreshed.copy(rotated = false), now = 200L)
        val next = db.accountDao().getById(1)!!
        assertEquals(updated.rtExpiresAt, next.rtExpiresAt)
        assertEquals(100L, next.lastRotatedAt)
        assertEquals(200L, next.lastRefreshAt)
        assertEquals(200L, next.lastAttemptAt)
        assertEquals(200L, next.lastSuccessAt)
        assertEquals(TokenRefreshOutcomeCode.VALID_UNROTATED.name, next.lastRefreshOutcome)

        val history = db.tokenRefreshHistoryDao().getRecentForAccount(1, 10)
        assertEquals(2, history.size)
        assertEquals(TokenRefreshOutcomeCode.VALID_UNROTATED.name, history[0].outcome)
        assertEquals(TokenRefreshOutcomeCode.ROTATED.name, history[1].outcome)
    }

    @Test fun failurePreservesLastSuccessAndExpiryAndRateLimitSetsRetryAfter() = runBlocking {
        sessions.accept(account, "initial", "GRAPH", "FULL", refreshed, now = 1_000L)
        val healthy = db.accountDao().getById(1)!!

        sessions.recordFailure(
            source = healthy,
            originalToken = "rotated",
            status = AccountStatus.ERROR,
            error = "429 Bearer secretTok123 refresh_token=superSecretValue",
            now = 2_000L,
            origin = TokenRefreshSource.BACKGROUND_WORKER,
            trigger = TokenRefreshTrigger.BACKGROUND_AUTO,
            channel = "GRAPH",
            outcomeCode = TokenRefreshOutcomeCode.RATE_LIMITED,
            httpStatus = 429,
            retryAfterMs = 120_000L
        )
        val afterFail = db.accountDao().getById(1)!!
        assertEquals(healthy.rtExpiresAt, afterFail.rtExpiresAt)
        assertEquals(healthy.lastRotatedAt, afterFail.lastRotatedAt)
        assertEquals(1_000L, afterFail.lastSuccessAt) // preserved!
        assertEquals(2_000L, afterFail.lastAttemptAt)
        assertEquals(1, afterFail.consecutiveFailures)
        assertEquals(122_000L, afterFail.nextRetryAt)
        assertFalse(afterFail.needsReauth)
        assertEquals(TokenRefreshOutcomeCode.RATE_LIMITED.name, afterFail.lastRefreshOutcome)

        // Verify sanitization in DB history and error field
        assertFalse(afterFail.lastSyncError.orEmpty().contains("secretTok123"))
        assertFalse(afterFail.lastSyncError.orEmpty().contains("superSecretValue"))
        val latest = db.tokenRefreshHistoryDao().getRecentForAccount(1, 1).single()
        assertFalse(latest.summary.contains("secretTok123"))
        assertFalse(latest.summary.contains("superSecretValue"))
        assertEquals(120_000L, latest.retryAfterMs)
        assertEquals(429, latest.httpStatus)
    }

    @Test fun explicitAuthInvalidationStopsAutoRetry() = runBlocking {
        sessions.recordFailure(
            source = account,
            originalToken = "initial",
            status = AccountStatus.AUTH_EXPIRED,
            error = "invalid_grant",
            now = 5_000L,
            outcomeCode = TokenRefreshOutcomeCode.AUTH_INVALID
        )
        val expired = db.accountDao().getById(1)!!
        assertTrue(expired.needsReauth)
        assertEquals(AccountStatus.AUTH_EXPIRED.name, expired.status)
        assertNull(expired.nextRetryAt)
        assertNull(expired.nextScheduledAt)
        assertNull(expired.lastSuccessAt)
    }

    @Test fun lateResultCannotReplaceReauthorizationOrMarkItExpired() = runBlocking {
        secrets.putSecret(1, SecretType.REFRESH_TOKEN, "updated")
        val error = runCatching { sessions.accept(account, "initial", "GRAPH", "FULL", refreshed) }.exceptionOrNull()
        assertTrue(error is StaleAuthorizationException)
        sessions.recordFailure(account, "initial", AccountStatus.AUTH_EXPIRED, "stale")
        assertEquals("updated", secrets.getSecret(1, SecretType.REFRESH_TOKEN))
        assertNull(secrets.getSecret(1, SecretType.ACCESS_TOKEN))
        assertEquals("ACTIVE", db.accountDao().getById(1)!!.status)
    }

    @Test fun accessWriteFailureDoesNotLeaveHalfRotatedCredentials() = runBlocking {
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_access BEFORE INSERT ON account_secrets WHEN NEW.secret_type='ACCESS_TOKEN' " +
                "BEGIN SELECT RAISE(ABORT,'fixture'); END"
        )
        assertTrue(runCatching { sessions.accept(account, "initial", "GRAPH", "READ", refreshed) }.isFailure)
        assertEquals("initial", secrets.getSecret(1, SecretType.REFRESH_TOKEN))
        assertNull(db.accountDao().getById(1)!!.lastRefreshAt)
    }

    @Test fun historyPruningDeletesOnlyEntriesOlderThan180Days() = runBlocking {
        val now = 200L * TokenRenewalPolicy.DAY_MS
        val cutoff = now - TokenRenewalPolicy.HISTORY_RETENTION_MS
        val dao = db.tokenRefreshHistoryDao()
        dao.insert(TokenRefreshHistoryEntity(accountId = 1, timestampMs = cutoff - 1L, source = "MANUAL_SINGLE", triggerType = "MANUAL_SINGLE", channel = "GRAPH", outcome = "ROTATED", rotated = true, durationMs = 10, summary = "old"))
        dao.insert(TokenRefreshHistoryEntity(accountId = 1, timestampMs = cutoff + 1L, source = "MANUAL_SINGLE", triggerType = "MANUAL_SINGLE", channel = "GRAPH", outcome = "ROTATED", rotated = true, durationMs = 10, summary = "keep"))
        val deleted = dao.pruneOlderThan(cutoff)
        assertEquals(1, deleted)
        val remaining = dao.getRecentForAccount(1, 10)
        assertEquals(1, remaining.size)
        assertEquals("keep", remaining[0].summary)
        assertNotNull(remaining[0].id)
    }
}
