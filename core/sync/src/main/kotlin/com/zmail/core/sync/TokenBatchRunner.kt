package com.zmail.core.sync

import androidx.room.withTransaction
import com.zmail.core.graph.OAuthHttpException
import com.zmail.core.graph.OAuthInvalidGrantException
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.TokenBatchItemState
import com.zmail.core.model.TokenBatchJobStatus
import com.zmail.core.model.TokenBatchRunMode
import com.zmail.core.model.TokenRefreshOutcomeCode
import com.zmail.core.model.TokenRefreshSource
import com.zmail.core.model.TokenRefreshTrigger
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.TokenBatchJobEntity
import com.zmail.core.storage.TokenBatchJobItemEntity
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLException

internal fun classifyOAuthFailure(error: Throwable): Pair<AccountStatus, TokenRefreshOutcomeCode> = when (error) {
    is OAuthInvalidGrantException -> {
        val code = when {
            error.scopeDenied -> TokenRefreshOutcomeCode.SCOPE_DENIED
            error.errorCode == "unauthorized_client" -> TokenRefreshOutcomeCode.UNAUTHORIZED_CLIENT
            else -> TokenRefreshOutcomeCode.AUTH_INVALID
        }
        AccountStatus.AUTH_EXPIRED to code
    }
    is OAuthHttpException -> when {
        error.isRateLimited || error.httpStatus == 429 ->
            AccountStatus.ERROR to TokenRefreshOutcomeCode.RATE_LIMITED
        error.httpStatus in 500..599 ->
            AccountStatus.ERROR to TokenRefreshOutcomeCode.SERVER_ERROR
        error.httpStatus == 408 ->
            AccountStatus.ERROR to TokenRefreshOutcomeCode.TRANSIENT_NETWORK
        else ->
            AccountStatus.ERROR to TokenRefreshOutcomeCode.UNKNOWN_ERROR
    }
    is SocketTimeoutException, is UnknownHostException, is ConnectException, is SSLException ->
        AccountStatus.ERROR to TokenRefreshOutcomeCode.TRANSIENT_NETWORK
    is IOException -> {
        val msg = error.message.orEmpty().lowercase()
        when {
            "timeout" in msg || "timed out" in msg || "reset" in msg || "eof" in msg ||
                "network" in msg || "proxy" in msg || "socks" in msg || "refused" in msg ||
                "unreachable" in msg || "host" in msg ->
                AccountStatus.ERROR to TokenRefreshOutcomeCode.TRANSIENT_NETWORK
            "429" in msg ->
                AccountStatus.ERROR to TokenRefreshOutcomeCode.RATE_LIMITED
            else ->
                AccountStatus.ERROR to TokenRefreshOutcomeCode.UNKNOWN_ERROR
        }
    }
    else -> AccountStatus.ERROR to TokenRefreshOutcomeCode.UNKNOWN_ERROR
}

sealed interface TokenBatchEnqueueResult {
    data class Created(val jobId: Long, val total: Int) : TokenBatchEnqueueResult
    data class Reused(val jobId: Long, val total: Int, val status: String) : TokenBatchEnqueueResult
    data object Empty : TokenBatchEnqueueResult
}

/**
 * Persistent, resumable, atomically deduplicated batch refresh runner backed by Room.
 *
 * Key guarantees:
 * - `active_key` holds `job_key` only while RUNNING/PAUSED and is released (NULL) on COMPLETED/CANCELLED/FAILED,
 *   so deduplication works across unlimited rounds while finished jobs never block new runs.
 * - `job_key` encodes `AUTO`/`MANUAL`, mode, count, and full SHA-256 of sorted candidate IDs.
 * - Lookup + creation + item insert run atomically inside a single Room transaction.
 * - Monotonic `run_epoch` prevents stale/superseded executions from overwriting resumed results.
 * - Cleanup and state transitions execute in `NonCancellable` so cancellation or unexpected errors
 *   never leave items stuck in `RUNNING`.
 */
@Singleton
class TokenBatchRunner @Inject constructor(
    private val database: ZmailDatabase,
    private val coordinator: TokenRefreshCoordinator,
    private val appPreferences: AppPreferences
) {
    private val activeJobs = ConcurrentHashMap<Long, Job>()

    fun isJobRunningInProcess(jobId: Long): Boolean = activeJobs[jobId]?.isActive == true

    fun hasAnyRunningInProcess(): Boolean = activeJobs.values.any { it.isActive }

    fun observeActiveAndPausedJobs(): Flow<List<TokenBatchJobEntity>> =
        database.tokenBatchJobDao().observeActiveAndPausedJobs()

    fun observeLatestFinishedJob(): Flow<TokenBatchJobEntity?> =
        database.tokenBatchJobDao().observeLatestFinishedJob()

    fun observeLatestActiveJob(): Flow<TokenBatchJobEntity?> =
        database.tokenBatchJobDao().observeLatestActiveJob()

    fun observeLatestJob(): Flow<TokenBatchJobEntity?> =
        database.tokenBatchJobDao().observeLatestJob()

    fun observeJob(jobId: Long): Flow<TokenBatchJobEntity?> =
        database.tokenBatchJobDao().observeJobById(jobId)

    suspend fun getJob(jobId: Long): TokenBatchJobEntity? = withContext(Dispatchers.IO) {
        database.tokenBatchJobDao().getJobById(jobId)
    }

    /**
     * Marks jobs left in RUNNING state from a previous killed process as PAUSED
     * and resets their in-flight items back to PENDING so the user can resume cleanly.
     */
    suspend fun recoverInterruptedJobs() = withContext(Dispatchers.IO + NonCancellable) {
        val dao = database.tokenBatchJobDao()
        val running = dao.getRunningJobs()
        val now = System.currentTimeMillis()
        for (job in running) {
            if (activeJobs[job.id]?.isActive == true) continue
            database.withTransaction {
                val live = dao.getJobById(job.id) ?: return@withTransaction
                if (live.status != TokenBatchJobStatus.RUNNING.name) return@withTransaction
                dao.resetRunningItemsToPending(job.id, now)
                dao.updateJobStatusIfEpoch(
                    jobId = job.id,
                    expectedEpoch = live.runEpoch,
                    status = TokenBatchJobStatus.PAUSED.name,
                    activeKey = live.jobKey,
                    now = now,
                    finishedAt = null
                )
            }
        }
        dao.pruneOldJobs(now - 30L * 24 * 60 * 60 * 1000L)
    }

    suspend fun createOrReuseJob(
        mode: TokenBatchRunMode,
        trigger: TokenRefreshTrigger,
        explicitAccountIds: List<Long>? = null
    ): TokenBatchEnqueueResult = withContext(Dispatchers.IO) {
        val dao = database.tokenBatchJobDao()
        val settings = appPreferences.snapshot().toTokenRenewalSettings()
        val resolvedIds = when (mode) {
            TokenBatchRunMode.SELECTED, TokenBatchRunMode.SINGLE ->
                explicitAccountIds.orEmpty().distinct()
            TokenBatchRunMode.EXPIRING ->
                coordinator.getExpiringCandidateIds(settings = settings)
            TokenBatchRunMode.ALL ->
                database.accountDao().getRefreshableOutlookIds()
            TokenBatchRunMode.RETRY_FAILED ->
                database.accountDao().getFailedOutlookIds()
        }
        if (resolvedIds.isEmpty()) return@withContext TokenBatchEnqueueResult.Empty

        val jobKey = buildJobKey(mode, trigger, resolvedIds)
        database.withTransaction {
            val existing = dao.findActiveByKey(jobKey)
            if (existing != null) {
                return@withTransaction TokenBatchEnqueueResult.Reused(
                    jobId = existing.id,
                    total = existing.totalCount,
                    status = existing.status
                )
            }
            val now = System.currentTimeMillis()
            val inserted = dao.insertJobIgnore(
                TokenBatchJobEntity(
                    jobKey = jobKey,
                    activeKey = jobKey,
                    runEpoch = 0L,
                    mode = mode.name,
                    triggerType = trigger.name,
                    status = TokenBatchJobStatus.RUNNING.name,
                    totalCount = resolvedIds.size,
                    createdAt = now,
                    updatedAt = now
                )
            )
            if (inserted <= 0L) {
                // Concurrent insert won the unique active_key constraint; reuse it safely.
                val winner = dao.findActiveByKey(jobKey)
                    ?: error("无法创建批量续期任务")
                return@withTransaction TokenBatchEnqueueResult.Reused(
                    jobId = winner.id,
                    total = winner.totalCount,
                    status = winner.status
                )
            }
            resolvedIds.chunked(500).forEachIndexed { chunkIdx, chunk ->
                val basePos = chunkIdx * 500
                dao.insertItems(
                    chunk.mapIndexed { idx, accId ->
                        TokenBatchJobItemEntity(
                            jobId = inserted,
                            accountId = accId,
                            position = basePos + idx,
                            state = TokenBatchItemState.PENDING.name,
                            updatedAt = now
                        )
                    }
                )
            }
            TokenBatchEnqueueResult.Created(inserted, resolvedIds.size)
        }
    }

    /**
     * Atomically pauses `jobId` in `NonCancellable` context before cancelling its coroutine.
     * Keeps `active_key = job_key` so the paused job remains reachable and prevents duplicates.
     */
    suspend fun pauseJob(jobId: Long): Boolean = withContext(Dispatchers.IO) {
        val paused = withContext(NonCancellable) {
            val now = System.currentTimeMillis()
            database.withTransaction {
                val dao = database.tokenBatchJobDao()
                val job = dao.getJobById(jobId) ?: return@withTransaction false
                if (job.status != TokenBatchJobStatus.RUNNING.name) return@withTransaction false
                dao.updateJobStatus(
                    jobId = jobId,
                    status = TokenBatchJobStatus.PAUSED.name,
                    activeKey = job.jobKey,
                    now = now,
                    finishedAt = null
                )
                true
            }
        }
        activeJobs.remove(jobId)?.cancel()
        paused
    }

    /**
     * Atomically prepares a PAUSED or FAILED job to resume. Checks that no other active job
     * holds the same `active_key`, resets any orphaned RUNNING items to PENDING, and advances
     * `run_epoch` so any stale exiting coroutine cannot overwrite the resumed run.
     */
    suspend fun prepareResumeJob(jobId: Long): Boolean = withContext(Dispatchers.IO + NonCancellable) {
        val now = System.currentTimeMillis()
        database.withTransaction {
            val dao = database.tokenBatchJobDao()
            val job = dao.getJobById(jobId) ?: return@withTransaction false
            if (job.status !in setOf(TokenBatchJobStatus.PAUSED.name, TokenBatchJobStatus.FAILED.name)) {
                return@withTransaction false
            }
            val holder = dao.findActiveByKey(job.jobKey)
            if (holder != null && holder.id != job.id) {
                return@withTransaction false
            }
            dao.resetRunningItemsToPending(jobId, now)
            val remaining = dao.countPendingItems(jobId)
            if (remaining <= 0) {
                dao.updateJobStatus(
                    jobId = jobId,
                    status = TokenBatchJobStatus.COMPLETED.name,
                    activeKey = null,
                    now = now,
                    finishedAt = now
                )
                return@withTransaction false
            }
            dao.updateJobStatus(
                jobId = jobId,
                status = TokenBatchJobStatus.RUNNING.name,
                activeKey = job.jobKey,
                now = now,
                finishedAt = null
            )
            true
        }
    }

    /**
     * Atomically cancels `jobId` in `NonCancellable` context and releases `active_key = NULL`.
     */
    suspend fun cancelJob(jobId: Long): Boolean = withContext(Dispatchers.IO) {
        val cancelled = withContext(NonCancellable) {
            val now = System.currentTimeMillis()
            database.withTransaction {
                val dao = database.tokenBatchJobDao()
                val job = dao.getJobById(jobId) ?: return@withTransaction false
                if (job.status in setOf(TokenBatchJobStatus.COMPLETED.name, TokenBatchJobStatus.CANCELLED.name)) {
                    return@withTransaction false
                }
                dao.cancelRemainingItems(jobId, now)
                dao.updateJobStatus(
                    jobId = jobId,
                    status = TokenBatchJobStatus.CANCELLED.name,
                    activeKey = null,
                    now = now,
                    finishedAt = now
                )
                true
            }
        }
        activeJobs.remove(jobId)?.cancel()
        cancelled
    }

    /**
     * Executes a persisted batch job with chunking, bounded concurrency, epoch guarding,
     * and `NonCancellable` cleanup on cancellation or unexpected failure.
     */
    suspend fun executeJob(
        jobId: Long,
        origin: TokenRefreshSource = TokenRefreshSource.TOKEN_MANAGER,
        onProgress: suspend (TokenBatchJobEntity) -> Unit = {}
    ): TokenBatchJobEntity? = withContext(Dispatchers.IO) {
        val dao = database.tokenBatchJobDao()
        val currentJob = kotlin.coroutines.coroutineContext[Job]
        if (currentJob != null) {
            val prev = activeJobs.putIfAbsent(jobId, currentJob)
            if (prev != null && prev.isActive && prev !== currentJob) {
                return@withContext dao.getJobById(jobId)
            }
        }

        // Atomically verify RUNNING status and claim a unique execution epoch.
        val claimed: Pair<TokenBatchJobEntity, Long>? = try {
            database.withTransaction {
                val snap = dao.getJobById(jobId) ?: return@withTransaction null
                if (snap.status != TokenBatchJobStatus.RUNNING.name) return@withTransaction null
                val updated = dao.claimExecutionEpoch(jobId, System.currentTimeMillis())
                if (updated == 0) return@withTransaction null
                val epoch = dao.getRunEpoch(jobId) ?: return@withTransaction null
                snap to epoch
            }
        } catch (e: Throwable) {
            activeJobs.remove(jobId, currentJob)
            throw e
        }

        if (claimed == null) {
            activeJobs.remove(jobId, currentJob)
            return@withContext dao.getJobById(jobId)
        }

        val (jobSnapshot, myEpoch) = claimed
        val progressMutex = Mutex()
        var result: TokenBatchJobEntity? = null
        try {
            val prefs = appPreferences.snapshot()
            val settings = prefs.toTokenRenewalSettings()
            val trigger = runCatching { TokenRefreshTrigger.valueOf(jobSnapshot.triggerType) }
                .getOrDefault(TokenRefreshTrigger.MANUAL_EXPIRING)
            val groups = database.groupDao().getAll().associateBy { it.id }

            coordinator.pruneExpiredHistory()

            while (true) {
                val liveJob = dao.getJobById(jobId) ?: break
                if (liveJob.runEpoch != myEpoch || liveJob.status != TokenBatchJobStatus.RUNNING.name) {
                    result = liveJob
                    break
                }
                val batch = dao.getNextPendingItems(jobId, settings.batchSize)
                if (batch.isEmpty()) {
                    val finished = withContext(NonCancellable) {
                        val now = System.currentTimeMillis()
                        dao.updateJobStatusIfEpoch(
                            jobId = jobId,
                            expectedEpoch = myEpoch,
                            status = TokenBatchJobStatus.COMPLETED.name,
                            activeKey = null,
                            now = now,
                            finishedAt = now
                        )
                        dao.getJobById(jobId)
                    }
                    if (finished != null && finished.runEpoch == myEpoch) {
                        onProgress(finished)
                    }
                    result = finished
                    break
                }

                val startNow = System.currentTimeMillis()
                batch.forEach { item ->
                    dao.updateItemState(jobId, item.accountId, TokenBatchItemState.RUNNING.name, null, startNow)
                }

                runRefreshQueue(batch, settings.maxConcurrency) { item ->
                    val statusSnap = dao.getJobById(jobId)
                    if (statusSnap == null || statusSnap.runEpoch != myEpoch ||
                        statusSnap.status != TokenBatchJobStatus.RUNNING.name
                    ) {
                        withContext(NonCancellable) {
                            if (statusSnap?.runEpoch == myEpoch) {
                                val nextState = if (statusSnap.status == TokenBatchJobStatus.CANCELLED.name) {
                                    TokenBatchItemState.CANCELLED.name
                                } else {
                                    TokenBatchItemState.PENDING.name
                                }
                                dao.updateItemState(jobId, item.accountId, nextState, null)
                            }
                        }
                        return@runRefreshQueue
                    }

                    val report = try {
                        coordinator.refreshSingleAccountInternal(
                            accountId = item.accountId,
                            origin = origin,
                            trigger = trigger,
                            cachedGroups = groups,
                            cachedGlobalProxy = prefs.globalProxyUrl,
                            cachedSettings = null // always re-read latest live policy before request
                        )
                    } catch (e: CancellationException) {
                        withContext(NonCancellable) {
                            val after = dao.getJobById(jobId)
                            if (after != null && after.runEpoch == myEpoch) {
                                val revertState = if (after.status == TokenBatchJobStatus.CANCELLED.name) {
                                    TokenBatchItemState.CANCELLED.name
                                } else {
                                    TokenBatchItemState.PENDING.name
                                }
                                dao.updateItemState(jobId, item.accountId, revertState, null)
                            }
                        }
                        throw e
                    } catch (_: Exception) {
                        TokenRefreshItemReport(
                            accountId = item.accountId,
                            email = "",
                            success = false,
                            outcomeCode = TokenRefreshOutcomeCode.UNKNOWN_ERROR,
                            error = "无法更新邮箱授权状态"
                        )
                    }

                    val itemState = when {
                        report.success -> TokenBatchItemState.DONE
                        report.outcomeCode.isSkipped -> TokenBatchItemState.SKIPPED
                        else -> TokenBatchItemState.FAILED
                    }
                    val updated = withContext(NonCancellable) {
                        val now = System.currentTimeMillis()
                        progressMutex.withLock {
                            database.withTransaction {
                                val cur = dao.getJobById(jobId) ?: return@withTransaction null
                                if (cur.runEpoch != myEpoch) return@withTransaction null
                                dao.updateItemState(jobId, item.accountId, itemState.name, report.outcomeCode.name, now)
                                val rotated = cur.rotatedCount + if (report.success && report.rotated) 1 else 0
                                val unrotated = cur.validUnrotatedCount + if (report.success && !report.rotated) 1 else 0
                                val skipped = cur.skippedCount + if (!report.success && report.outcomeCode.isSkipped) 1 else 0
                                val failed = cur.failedCount + if (!report.success && !report.outcomeCode.isSkipped) 1 else 0
                                val needsAuth = cur.needsAuthCount + if (!report.success && report.outcomeCode.isAuthInvalid) 1 else 0
                                val completed = cur.completedCount + 1
                                dao.updateJobProgressIfEpoch(
                                    jobId = jobId,
                                    expectedEpoch = myEpoch,
                                    completed = completed,
                                    rotated = rotated,
                                    validUnrotated = unrotated,
                                    failed = failed,
                                    skipped = skipped,
                                    needsAuth = needsAuth,
                                    lastEmail = report.email.ifBlank { cur.lastEmail },
                                    now = now
                                )
                                dao.getJobById(jobId)
                            }
                        }
                    }
                    if (updated != null) onProgress(updated)
                }
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                val now = System.currentTimeMillis()
                database.withTransaction {
                    val cur = dao.getJobById(jobId) ?: return@withTransaction
                    if (cur.runEpoch != myEpoch) return@withTransaction
                    dao.resetRunningItemsToPending(jobId, now)
                    if (cur.status == TokenBatchJobStatus.RUNNING.name) {
                        dao.updateJobStatusIfEpoch(
                            jobId = jobId,
                            expectedEpoch = myEpoch,
                            status = TokenBatchJobStatus.PAUSED.name,
                            activeKey = cur.jobKey,
                            now = now,
                            finishedAt = null
                        )
                    }
                }
            }
            throw e
        } catch (e: Throwable) {
            result = withContext(NonCancellable) {
                val now = System.currentTimeMillis()
                database.withTransaction {
                    val cur = dao.getJobById(jobId) ?: return@withTransaction null
                    if (cur.runEpoch != myEpoch) return@withTransaction cur
                    dao.resetRunningItemsToPending(jobId, now)
                    if (cur.status == TokenBatchJobStatus.RUNNING.name) {
                        dao.updateJobStatusIfEpoch(
                            jobId = jobId,
                            expectedEpoch = myEpoch,
                            status = TokenBatchJobStatus.FAILED.name,
                            activeKey = null,
                            now = now,
                            finishedAt = now
                        )
                    }
                    dao.getJobById(jobId)
                }
            }
        } finally {
            activeJobs.remove(jobId, currentJob)
        }
        result
    }

    internal fun buildJobKey(
        mode: TokenBatchRunMode,
        trigger: TokenRefreshTrigger,
        ids: List<Long>
    ): String {
        val scope = if (trigger == TokenRefreshTrigger.BACKGROUND_AUTO) "AUTO" else "MANUAL"
        val sorted = ids.distinct().sorted()
        val payload = sorted.joinToString(",").toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(payload)
            .joinToString("") { "%02x".format(it) }
        return "$scope:${mode.name}:${sorted.size}:$digest"
    }
}
