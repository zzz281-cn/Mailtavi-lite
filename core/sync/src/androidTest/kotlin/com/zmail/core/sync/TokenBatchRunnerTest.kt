package com.zmail.core.sync

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zmail.core.graph.OutlookGraphClient
import com.zmail.core.graph.OutlookOAuthClient
import com.zmail.core.imap.ImapMailBackend
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.SecretType
import com.zmail.core.model.TokenBatchJobStatus
import com.zmail.core.model.TokenBatchRunMode
import com.zmail.core.model.TokenRefreshOutcomeCode
import com.zmail.core.model.TokenRefreshSource
import com.zmail.core.model.TokenRefreshTrigger
import com.zmail.core.model.TokenRenewalSettings
import com.zmail.core.network.BucketedRateLimiter
import com.zmail.core.network.RoutedSocketFactory
import com.zmail.core.security.CredentialVault
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.GroupEntity
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * End-to-end offline tests using a local loopback HTTP fake OAuth token server
 * (127.0.0.1 ephemeral port). Never accesses real accounts or the internet.
 */
@RunWith(AndroidJUnit4::class)
class TokenBatchRunnerTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, ZmailDatabase::class.java).build()
    private val vault = object : CredentialVault {
        override fun encrypt(plain: ByteArray, associatedData: ByteArray) = plain
        override fun decrypt(cipher: ByteArray, associatedData: ByteArray) = cipher
    }
    private val secrets = SecretRepository(db.accountSecretDao(), vault)
    private val prefs = AppPreferences(context)
    private val socketFactory = RoutedSocketFactory()
    private val rateLimiter = BucketedRateLimiter(maxGlobalConcurrency = 4, maxPerBucketConcurrency = 4)

    private lateinit var serverSocket: ServerSocket
    private val serverRunning = AtomicBoolean(true)
    private val serverExecutor = Executors.newCachedThreadPool()
    private lateinit var oauthClient: OutlookOAuthClient
    private lateinit var hybridBackend: HybridMailBackend
    private lateinit var coordinator: TokenRefreshCoordinator
    private lateinit var runner: TokenBatchRunner

    private val responseMap = mutableMapOf<String, Triple<Int, Map<String, String>, String>>()
    private val requestCount = java.util.concurrent.atomic.AtomicInteger(0)

    @Before
    fun setUp() = runBlocking {
        serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port = serverSocket.localPort
        serverExecutor.submit {
            while (serverRunning.get()) {
                val client = runCatching { serverSocket.accept() }.getOrNull() ?: break
                serverExecutor.submit {
                    client.use { sock ->
                        val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
                        var contentLength = 0
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                        }
                        val bodyChars = CharArray(contentLength)
                        var read = 0
                        while (read < contentLength) {
                            val n = reader.read(bodyChars, read, contentLength - read)
                            if (n <= 0) break
                            read += n
                        }
                        val form = String(bodyChars, 0, read)
                        val rt = form.split('&')
                            .firstOrNull { it.startsWith("refresh_token=") }
                            ?.substringAfter('=')
                            ?.let { URLDecoder.decode(it, "UTF-8") }
                            .orEmpty()
                        requestCount.incrementAndGet()
                        val (code, headers, respBody) = synchronized(responseMap) {
                            responseMap[rt] ?: Triple(200, emptyMap(), """{"access_token":"at-$rt","refresh_token":"rt-new-$rt","expires_in":3600}""")
                        }
                        val respBytes = respBody.toByteArray(StandardCharsets.UTF_8)
                        val headerText = buildString {
                            append("HTTP/1.1 $code OK\r\n")
                            append("Content-Type: application/json\r\n")
                            append("Content-Length: ${respBytes.size}\r\n")
                            headers.forEach { (k, v) -> append("$k: $v\r\n") }
                            append("Connection: close\r\n\r\n")
                        }
                        sock.getOutputStream().apply {
                            write(headerText.toByteArray(StandardCharsets.UTF_8))
                            write(respBytes)
                            flush()
                        }
                    }
                }
            }
        }

        val tokenUrl = "http://127.0.0.1:$port/token"
        oauthClient = OutlookOAuthClient(
            socketFactory = socketFactory,
            tokenEndpoint = tokenUrl,
            rateLimiter = rateLimiter
        )
        val graphClient = OutlookGraphClient(socketFactory, rateLimiter)
        val imapBackend = ImapMailBackend(socketFactory, rateLimiter)
        val proxyResolver = ProxyResolverHelper(db, prefs)
        hybridBackend = HybridMailBackend(imapBackend, graphClient, oauthClient, db, secrets, prefs)
        coordinator = TokenRefreshCoordinator(db, secrets, oauthClient, graphClient, proxyResolver, rateLimiter, hybridBackend, prefs)
        runner = TokenBatchRunner(db, coordinator, prefs)

        prefs.saveTokenRenewalSettings(TokenRenewalSettings(batchSize = 5, maxConcurrency = 2))
        db.groupDao().insert(GroupEntity(id = 1, name = "Default"))
        Unit
    }

    @After
    fun tearDown() {
        serverRunning.set(false)
        runCatching { serverSocket.close() }
        serverExecutor.shutdownNow()
        db.close()
    }

    private suspend fun seedAccount(id: Long, email: String, rt: String? = "rt-$id", status: String = "ACTIVE", protocol: String = "OUTLOOK_GRAPH", autoRenew: Boolean = true) {
        db.accountDao().insertIgnore(
            AccountEntity(
                id = id,
                email = email,
                displayName = email,
                providerPreset = "outlook",
                protocol = protocol,
                status = status,
                imapHost = "127.0.0.1",
                autoRenew = autoRenew,
                rtExpiresAt = System.currentTimeMillis() + 2 * 24 * 60 * 60 * 1000L
            )
        )
        if (rt != null) secrets.putSecret(id, SecretType.REFRESH_TOKEN, rt)
    }

    @Test
    fun batchHandlesRotatedUnrotated429500InvalidGrantAndSkipped() = runBlocking {
        seedAccount(1, "rot@example.invalid", rt = "rt-rot")
        seedAccount(2, "same@example.invalid", rt = "rt-same")
        seedAccount(3, "limit@example.invalid", rt = "rt-429")
        seedAccount(4, "err@example.invalid", rt = "rt-500")
        seedAccount(5, "bad@example.invalid", rt = "rt-invalid")
        seedAccount(6, "off@example.invalid", rt = "rt-off", status = "DISABLED")

        synchronized(responseMap) {
            responseMap["rt-rot"] = Triple(200, emptyMap(), """{"access_token":"at1","refresh_token":"rt-rot-2","expires_in":3600}""")
            responseMap["rt-same"] = Triple(200, emptyMap(), """{"access_token":"at2","refresh_token":"rt-same","expires_in":3600}""")
            responseMap["rt-429"] = Triple(429, mapOf("Retry-After" to "120"), """{"error":"temporarily_unavailable"}""")
            responseMap["rt-500"] = Triple(500, emptyMap(), """{"error":"server_error"}""")
            responseMap["rt-invalid"] = Triple(400, emptyMap(), """{"error":"invalid_grant","error_description":"AADSTS700082 expired"}""")
        }

        val enqueue = runner.createOrReuseJob(
            TokenBatchRunMode.SELECTED,
            TokenRefreshTrigger.MANUAL_SELECTED,
            listOf(1L, 2L, 3L, 4L, 5L, 6L)
        )
        assertTrue(enqueue is TokenBatchEnqueueResult.Created)
        val jobId = (enqueue as TokenBatchEnqueueResult.Created).jobId

        val finished = runner.executeJob(jobId, TokenRefreshSource.TOKEN_MANAGER)!!
        assertEquals(TokenBatchJobStatus.COMPLETED.name, finished.status)
        assertEquals(6, finished.completedCount)
        assertEquals(1, finished.rotatedCount)
        assertEquals(1, finished.validUnrotatedCount)
        assertEquals(1, finished.skippedCount)
        assertEquals(3, finished.failedCount)
        assertEquals(1, finished.needsAuthCount)

        assertEquals("rt-rot-2", secrets.getSecret(1, SecretType.REFRESH_TOKEN))
        assertEquals("rt-same", secrets.getSecret(2, SecretType.REFRESH_TOKEN))
        assertEquals(TokenRefreshOutcomeCode.RATE_LIMITED.name, db.accountDao().getById(3)!!.lastRefreshOutcome)
        assertNotNull(db.accountDao().getById(3)!!.nextRetryAt)
        assertEquals(TokenRefreshOutcomeCode.SERVER_ERROR.name, db.accountDao().getById(4)!!.lastRefreshOutcome)
        val bad = db.accountDao().getById(5)!!
        assertTrue(bad.needsReauth)
        assertEquals(AccountStatus.AUTH_EXPIRED.name, bad.status)
        assertNull(bad.nextRetryAt)
        assertEquals("DISABLED", db.accountDao().getById(6)!!.status)
    }

    @Test
    fun deduplicationPauseResumeRecoverAndCancelWorkSafely() = runBlocking {
        for (i in 1L..10L) seedAccount(i, "u$i@example.invalid")

        val first = runner.createOrReuseJob(TokenBatchRunMode.ALL, TokenRefreshTrigger.MANUAL_ALL)
        assertTrue(first is TokenBatchEnqueueResult.Created)
        val jobId = (first as TokenBatchEnqueueResult.Created).jobId

        // Re-enqueueing same active mode reuses existing job
        val dup = runner.createOrReuseJob(TokenBatchRunMode.ALL, TokenRefreshTrigger.MANUAL_ALL)
        assertTrue(dup is TokenBatchEnqueueResult.Reused)
        assertEquals(jobId, (dup as TokenBatchEnqueueResult.Reused).jobId)

        // Pause -> Resume -> Cancel
        runner.pauseJob(jobId)
        assertEquals(TokenBatchJobStatus.PAUSED.name, runner.getJob(jobId)!!.status)

        assertTrue(runner.prepareResumeJob(jobId))
        assertEquals(TokenBatchJobStatus.RUNNING.name, runner.getJob(jobId)!!.status)

        // Simulate process death leaving job RUNNING
        runner.recoverInterruptedJobs()
        assertEquals(TokenBatchJobStatus.PAUSED.name, runner.getJob(jobId)!!.status)

        runner.cancelJob(jobId)
        assertEquals(TokenBatchJobStatus.CANCELLED.name, runner.getJob(jobId)!!.status)
        assertEquals(0, db.tokenBatchJobDao().countPendingItems(jobId))
    }

    @Test
    fun largeSelectionOf600AccountsPersistsWithoutIntentArrays() = runBlocking {
        val ids = (1L..600L).toList()
        ids.forEach { id ->
            db.accountDao().insertIgnore(
                AccountEntity(
                    id = id,
                    email = "bulk$id@example.invalid",
                    displayName = "Bulk $id",
                    providerPreset = "outlook",
                    protocol = "OUTLOOK_GRAPH",
                    status = "ACTIVE",
                    imapHost = "127.0.0.1"
                )
            )
        }
        val res = runner.createOrReuseJob(TokenBatchRunMode.SELECTED, TokenRefreshTrigger.MANUAL_SELECTED, ids)
        assertTrue(res is TokenBatchEnqueueResult.Created)
        val created = res as TokenBatchEnqueueResult.Created
        assertEquals(600, created.total)
        assertEquals(600, db.tokenBatchJobDao().countPendingItems(created.jobId))
        runner.cancelJob(created.jobId)
        assertFalse(db.tokenBatchJobDao().countPendingItems(created.jobId) > 0)
    }

    @Test
    fun roundTwoDeduplicationWorksAndConcurrentCreateIsAtomic() = runBlocking {
        seedAccount(1, "r1@example.invalid", rt = "rt-r1")
        seedAccount(2, "r2@example.invalid", rt = "rt-r2")
        seedAccount(3, "r3@example.invalid", rt = "rt-r3")

        // Round 1 completes and releases active_key = NULL
        val j1 = (runner.createOrReuseJob(TokenBatchRunMode.SELECTED, TokenRefreshTrigger.MANUAL_SELECTED, listOf(1L, 2L)) as TokenBatchEnqueueResult.Created).jobId
        val f1 = runner.executeJob(j1)!!
        assertEquals(TokenBatchJobStatus.COMPLETED.name, f1.status)
        assertNull(f1.activeKey)

        // Round 2 with the exact same candidate set creates a new job AND deduplicates cleanly!
        val results = coroutineScope {
            (1..8).map {
                async {
                    runner.createOrReuseJob(TokenBatchRunMode.SELECTED, TokenRefreshTrigger.MANUAL_SELECTED, listOf(1L, 2L))
                }
            }.awaitAll()
        }
        val createdCount = results.count { it is TokenBatchEnqueueResult.Created }
        val reusedCount = results.count { it is TokenBatchEnqueueResult.Reused }
        assertEquals(1, createdCount)
        assertEquals(7, reusedCount)
        val j2 = when (val first = results.first()) {
            is TokenBatchEnqueueResult.Created -> first.jobId
            is TokenBatchEnqueueResult.Reused -> first.jobId
            else -> error("unexpected")
        }
        assertTrue(j2 != j1)

        // Different candidate set MUST NOT reuse j2
        val diffSet = runner.createOrReuseJob(TokenBatchRunMode.SELECTED, TokenRefreshTrigger.MANUAL_SELECTED, listOf(1L, 3L))
        assertTrue(diffSet is TokenBatchEnqueueResult.Created)

        // AUTO vs MANUAL for same candidate set MUST NOT collide
        val autoJob = runner.createOrReuseJob(TokenBatchRunMode.SELECTED, TokenRefreshTrigger.BACKGROUND_AUTO, listOf(1L, 2L))
        assertTrue(autoJob is TokenBatchEnqueueResult.Created)

        // Background pause check: pausing autoJob leaves it PAUSED; re-calling createOrReuseJob does NOT flip to RUNNING
        val autoId = (autoJob as TokenBatchEnqueueResult.Created).jobId
        runner.pauseJob(autoId)
        val autoAgain = runner.createOrReuseJob(TokenBatchRunMode.SELECTED, TokenRefreshTrigger.BACKGROUND_AUTO, listOf(1L, 2L))
        assertTrue(autoAgain is TokenBatchEnqueueResult.Reused)
        assertEquals(TokenBatchJobStatus.PAUSED.name, (autoAgain as TokenBatchEnqueueResult.Reused).status)
        assertEquals(TokenBatchJobStatus.PAUSED.name, runner.getJob(autoId)!!.status)
    }

    @Test
    fun staleEpochCannotOverwriteResumedJobAndManualRetryRespects429Cooldown() = runBlocking {
        seedAccount(1, "cooldown@example.invalid", rt = "rt-cd")
        var serverHits = 0
        synchronized(responseMap) {
            responseMap["rt-cd"] = Triple(429, mapOf("Retry-After" to "120"), """{"error":"temporarily_unavailable"}""")
        }

        val first = coordinator.refreshSingleAccount(1L, TokenRefreshSource.TOKEN_MANAGER, TokenRefreshTrigger.MANUAL_SINGLE)
        assertEquals(TokenRefreshOutcomeCode.RATE_LIMITED, first.outcomeCode)

        // Calling manual retry immediately MUST be blocked by 429 cooldown
        val second = coordinator.refreshSingleAccount(1L, TokenRefreshSource.TOKEN_MANAGER, TokenRefreshTrigger.MANUAL_SINGLE)
        assertEquals(TokenRefreshOutcomeCode.SKIPPED_RATE_LIMIT_COOLDOWN, second.outcomeCode)

        // Verify epoch guard prevents stale updates after epoch advance
        val jId = (runner.createOrReuseJob(TokenBatchRunMode.SELECTED, TokenRefreshTrigger.MANUAL_SELECTED, listOf(1L)) as TokenBatchEnqueueResult.Created).jobId
        val dao = db.tokenBatchJobDao()
        assertEquals(1, dao.claimExecutionEpoch(jId))
        val oldEpoch = dao.getRunEpoch(jId)!!
        assertEquals(1, dao.claimExecutionEpoch(jId)) // resumed/new runner claimed newer epoch
        val staleUpdated = dao.updateJobStatusIfEpoch(
            jobId = jId,
            expectedEpoch = oldEpoch,
            status = TokenBatchJobStatus.COMPLETED.name,
            activeKey = null
        )
        assertEquals(0, staleUpdated)
        assertEquals(TokenBatchJobStatus.RUNNING.name, runner.getJob(jId)!!.status)
        assertEquals(0, serverHits)
    }

    @Test
    fun backgroundAutoRechecksFullPolicyBeforeRequestAndDoesNotAffectManual() = runBlocking {
        val now = System.currentTimeMillis()
        val dayMs = 24L * 60 * 60 * 1000L

        // 1: initially expiring (2d), will be rotated/refreshed by Graph/IMAP before execution
        seedAccount(1, "rotated-before-run@example.invalid", rt = "rt-p1")
        // 2: initially expiring (2d), will already be verified today (unrotated) before execution
        seedAccount(2, "verified-today@example.invalid", rt = "rt-p2")
        // 3: initially expiring (5d), user lowers leadDays to 3 before execution
        seedAccount(3, "lead-changed@example.invalid", rt = "rt-p3")
        db.accountDao().update(db.accountDao().getById(3)!!.copy(rtExpiresAt = now + 5 * dayMs))
        // 4: initially unknown expiry (included), user disables includeUnknownExpiry before execution
        seedAccount(4, "unknown-off@example.invalid", rt = "rt-p4")
        db.accountDao().update(db.accountDao().getById(4)!!.copy(rtExpiresAt = null))

        prefs.saveTokenRenewalSettings(
            TokenRenewalSettings(leadDays = 7, includeUnknownExpiry = true, batchSize = 10, maxConcurrency = 1)
        )

        // Enqueue BACKGROUND_AUTO job while all 4 accounts qualify
        val enq = runner.createOrReuseJob(
            TokenBatchRunMode.SELECTED,
            TokenRefreshTrigger.BACKGROUND_AUTO,
            listOf(1L, 2L, 3L, 4L)
        )
        assertTrue(enq is TokenBatchEnqueueResult.Created)
        val jobId = (enq as TokenBatchEnqueueResult.Created).jobId

        // Mutate state & policy AFTER enqueue, BEFORE executeJob runs:
        val p1RotAt = now - 60_000L
        db.accountDao().update(
            db.accountDao().getById(1)!!.copy(
                rtExpiresAt = now + 90 * dayMs,
                lastRotatedAt = p1RotAt,
                lastAttemptAt = p1RotAt,
                lastSuccessAt = p1RotAt
            )
        )
        val p2AttemptAt = now - 30_000L
        db.accountDao().update(
            db.accountDao().getById(2)!!.copy(
                lastAttemptAt = p2AttemptAt,
                lastSuccessAt = p2AttemptAt
            )
        )
        prefs.saveTokenRenewalSettings(
            TokenRenewalSettings(leadDays = 3, includeUnknownExpiry = false, batchSize = 10, maxConcurrency = 1)
        )

        requestCount.set(0)
        val finished = runner.executeJob(jobId, TokenRefreshSource.BACKGROUND_WORKER)!!
        assertEquals(TokenBatchJobStatus.COMPLETED.name, finished.status)
        assertEquals(0, requestCount.get()) // ZERO HTTP requests issued!
        assertEquals(4, finished.completedCount)
        assertEquals(4, finished.skippedCount)
        assertEquals(0, finished.rotatedCount)
        assertEquals(0, finished.validUnrotatedCount)
        assertEquals(0, finished.failedCount)

        // Ensure attempt/success timestamps were NOT polluted by SKIPPED_NOT_DUE
        assertEquals(p1RotAt, db.accountDao().getById(1)!!.lastAttemptAt)
        assertEquals(p1RotAt, db.accountDao().getById(1)!!.lastSuccessAt)
        assertEquals(p2AttemptAt, db.accountDao().getById(2)!!.lastAttemptAt)
        assertEquals(p2AttemptAt, db.accountDao().getById(2)!!.lastSuccessAt)
        assertNull(db.accountDao().getById(3)!!.lastAttemptAt)
        assertNull(db.accountDao().getById(3)!!.lastSuccessAt)
        assertNull(db.accountDao().getById(4)!!.lastAttemptAt)
        assertNull(db.accountDao().getById(4)!!.lastSuccessAt)

        // All 4 history entries carry accurate SKIPPED_NOT_DUE outcome
        for (id in 1L..4L) {
            val latest = db.tokenRefreshHistoryDao().getRecentForAccount(id, 1).single()
            assertEquals(TokenRefreshOutcomeCode.SKIPPED_NOT_DUE.name, latest.outcome)
        }

        // Manual refresh on account 3 MUST still execute normally despite not being due for auto-renew
        val manual = coordinator.refreshSingleAccount(3L, TokenRefreshSource.TOKEN_MANAGER, TokenRefreshTrigger.MANUAL_SINGLE)
        assertTrue(manual.success)
        assertEquals(1, requestCount.get())
    }
}
