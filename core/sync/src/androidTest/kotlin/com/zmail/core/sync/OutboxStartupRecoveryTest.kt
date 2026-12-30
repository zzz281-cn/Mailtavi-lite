package com.zmail.core.sync

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zmail.core.graph.OutlookGraphClient
import com.zmail.core.graph.OutlookOAuthClient
import com.zmail.core.imap.ImapMailBackend
import com.zmail.core.network.BucketedRateLimiter
import com.zmail.core.network.RoutedSocketFactory
import com.zmail.core.model.OutboxState
import com.zmail.core.security.CredentialVault
import com.zmail.core.smtp.SmtpClient
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.BlobStore
import com.zmail.core.storage.OutboxQueueEntity
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Verifies OutboxCoordinator startup recovery serialization and backoff scheduling:
 * 1. Stale SENDING row is recovered to UNKNOWN strictly BEFORE any new drain claims QUEUED rows.
 * 2. Startup recovery executes ONLY ONCE and never clobbers a live SENDING task from a concurrent drain.
 * 3. Backoff wakeup scheduling uses the earliest deadline without redundant WorkManager churn,
 *    and cancels wakeup once the queue is empty.
 */
@RunWith(AndroidJUnit4::class)
class OutboxStartupRecoveryTest {
    private object PassthroughVault : CredentialVault {
        override fun encrypt(plain: ByteArray, associatedData: ByteArray): ByteArray = plain
        override fun decrypt(cipher: ByteArray, associatedData: ByteArray): ByteArray = cipher
    }

    private fun newCoordinator(
        db: ZmailDatabase,
        blobDir: File,
        nowMs: Long
    ): OutboxCoordinator {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val secrets = SecretRepository(db.accountSecretDao(), PassthroughVault)
        val socketFactory = RoutedSocketFactory()
        val rateLimiter = BucketedRateLimiter()
        val graph = OutlookGraphClient(socketFactory, rateLimiter)
        val oauth = OutlookOAuthClient(socketFactory)
        val imap = ImapMailBackend(socketFactory, rateLimiter)
        val appPrefs = AppPreferences(context)
        val hybrid = HybridMailBackend(imap, graph, oauth, db, secrets, appPrefs)
        val proxy = ProxyResolverHelper(db, appPrefs)
        return OutboxCoordinator(
            database = db,
            secretRepository = secrets,
            blobStore = BlobStore(blobDir),
            smtpClient = SmtpClient(socketFactory, rateLimiter),
            graphClient = graph,
            hybridBackend = hybrid,
            proxyResolver = proxy
        ).apply {
            clockMs = { nowMs }
        }
    }

    @Test
    fun startupRecoveryRunsOnceBeforeDrainAndNeverClobbersLiveSending() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ZmailDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val blobDir = File(context.cacheDir, "outbox_recovery_${System.nanoTime()}").apply { mkdirs() }
        val now = 2_000_000L
        try {
            val coord = newCoordinator(db, blobDir, now)
            val dao = db.outboxDao()

            // Insert a genuinely stale SENDING task left over from a crashed previous process.
            val staleId = dao.insert(
                OutboxQueueEntity(
                    accountId = 1L,
                    idempotencyKey = "stale-1",
                    mimeBlobKey = "blob-stale",
                    state = OutboxState.SENDING.name,
                    subject = "StaleCrash",
                    createdAt = now - 5_000L,
                    updatedAt = now - 5_000L
                )
            )
            // Insert a future-backed-off QUEUED task (+20s).
            val futureId = dao.insert(
                OutboxQueueEntity(
                    accountId = 1L,
                    idempotencyKey = "future-1",
                    mimeBlobKey = "blob-future",
                    state = OutboxState.QUEUED.name,
                    retryCount = 1,
                    nextRetryAt = now + 20_000L,
                    subject = "BackedOff",
                    createdAt = now - 2_000L,
                    updatedAt = now - 2_000L
                )
            )

            val scheduledDelays = mutableListOf<Long>()
            var cancelCount = 0
            coord.onScheduleWakeup = { scheduledDelays.add(it) }
            coord.onCancelWakeup = { cancelCount++ }

            // Race recoverStaleSendingOnStartup() and drainOutbox() concurrently!
            val results = listOf(
                async { coord.drainOutbox() },
                async { coord.recoverStaleSendingOnStartup() }
            ).awaitAll()

            // Either drainOutbox() won the mutex and recovered staleId first (results[1] == 0),
            // or recoverStaleSendingOnStartup() won first (results[1] == 1). In BOTH orders,
            // staleId must end up UNKNOWN exactly once before any new claim.
            assertTrue("Expected recoverStaleSendingOnStartup() to return 0 or 1, got ${results[1]}", results[1] in 0..1)
            assertEquals(OutboxState.UNKNOWN.name, dao.getById(staleId)?.state)
            // Future backed-off item must remain untouched.
            assertEquals(OutboxState.QUEUED.name, dao.getById(futureId)?.state)
            // Wakeup must be scheduled ONCE for the exact 20s deadline (no redundant REPLACE churn!).
            assertEquals(listOf(20_000L), scheduledDelays)
            assertEquals(0, cancelCount)

            // Simulate a NEW live SENDING row claimed after startup recovery has already completed.
            val liveSendingId = dao.insert(
                OutboxQueueEntity(
                    accountId = 1L,
                    idempotencyKey = "live-1",
                    mimeBlobKey = "blob-live",
                    state = OutboxState.SENDING.name,
                    subject = "ActiveSendNow",
                    createdAt = now,
                    updatedAt = now
                )
            )
            // Re-invoking startup recovery MUST be a no-op and MUST NOT clobber liveSendingId to UNKNOWN!
            assertEquals(0, coord.recoverStaleSendingOnStartup())
            assertEquals(OutboxState.SENDING.name, dao.getById(liveSendingId)?.state)
            // Re-invoking recovery with same future deadline must NOT churn WorkManager.
            assertEquals(listOf(20_000L), scheduledDelays)

            // Verify an earlier backed-off item (+5s) DOES trigger a reschedule to 5_000L.
            val earlierId = dao.insert(
                OutboxQueueEntity(
                    accountId = 1L,
                    idempotencyKey = "earlier-1",
                    mimeBlobKey = "blob-earlier",
                    state = OutboxState.QUEUED.name,
                    retryCount = 1,
                    nextRetryAt = now + 5_000L,
                    subject = "EarlierBackoff",
                    createdAt = now,
                    updatedAt = now
                )
            )
            coord.drainOutbox()
            assertEquals(listOf(20_000L, 5_000L), scheduledDelays)

            // Once all QUEUED items leave QUEUED state, wakeup is cancelled cleanly.
            assertEquals(1, dao.claimForSending(earlierId, now + 5_000L))
            assertEquals(1, dao.updateFromSending(earlierId, OutboxState.FAILED.name, 1, "done", 0L, now))
            assertEquals(1, dao.claimForSending(futureId, now + 20_000L))
            assertEquals(1, dao.updateFromSending(futureId, OutboxState.FAILED.name, 1, "done", 0L, now))
            coord.drainOutbox()
            assertEquals(1, cancelCount)
            assertTrue(dao.getById(futureId)?.state == OutboxState.FAILED.name)
        } finally {
            db.close()
            blobDir.deleteRecursively()
        }
    }

    @Test
    fun drainBeforeExplicitStartupRecoveryStillRecoversStaleSendingFirst() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ZmailDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val blobDir = File(context.cacheDir, "outbox_drain_first_${System.nanoTime()}").apply { mkdirs() }
        val now = 3_000_000L
        try {
            val coord = newCoordinator(db, blobDir, now)
            val dao = db.outboxDao()

            val staleId = dao.insert(
                OutboxQueueEntity(
                    accountId = 1L,
                    idempotencyKey = "stale-first",
                    mimeBlobKey = "blob-stale-first",
                    state = OutboxState.SENDING.name,
                    subject = "StaleBeforeDrain",
                    createdAt = now - 3_000L,
                    updatedAt = now - 3_000L
                )
            )
            var cancelCount = 0
            coord.onCancelWakeup = { cancelCount++ }

            // Call drainOutbox() directly BEFORE recoverStaleSendingOnStartup() is ever called.
            assertEquals(0, coord.drainOutbox())
            assertEquals(OutboxState.UNKNOWN.name, dao.getById(staleId)?.state)
            assertEquals(0, cancelCount)

            // Subsequent explicit recoverStaleSendingOnStartup() must be a no-op (already ran once).
            assertEquals(0, coord.recoverStaleSendingOnStartup())
            // Insert a fresh live SENDING row and confirm startup recovery still does not touch it.
            val liveId = dao.insert(
                OutboxQueueEntity(
                    accountId = 1L,
                    idempotencyKey = "live-after-drain",
                    mimeBlobKey = "blob-live",
                    state = OutboxState.SENDING.name,
                    subject = "LiveAfterDrain",
                    createdAt = now,
                    updatedAt = now
                )
            )
            assertEquals(0, coord.recoverStaleSendingOnStartup())
            assertEquals(OutboxState.SENDING.name, dao.getById(liveId)?.state)
        } finally {
            db.close()
            blobDir.deleteRecursively()
        }
    }
}
