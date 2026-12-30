package com.zmail.core.storage

import androidx.paging.PagingSource
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import com.zmail.core.model.TokenCandidateSnapshot
import kotlinx.coroutines.flow.Flow

/**
 * Sanitized per-attempt refresh history entry.
 * NEVER stores tokens, passwords, client secrets, headers, or raw HTTP responses.
 */
@Entity(
    tableName = "token_refresh_history",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("account_id"),
        Index("timestamp_ms"),
        Index(value = ["outcome", "timestamp_ms"])
    ]
)
data class TokenRefreshHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "account_id") val accountId: Long,
    @ColumnInfo(name = "timestamp_ms") val timestampMs: Long,
    val source: String,
    @ColumnInfo(name = "trigger_type") val triggerType: String,
    val channel: String,
    val outcome: String,
    val rotated: Boolean = false,
    @ColumnInfo(name = "http_status") val httpStatus: Int? = null,
    @ColumnInfo(name = "retry_after_ms") val retryAfterMs: Long? = null,
    @ColumnInfo(name = "duration_ms") val durationMs: Long = 0L,
    val summary: String = ""
)

@Entity(
    tableName = "token_batch_jobs",
    indices = [
        Index(value = ["active_key"], unique = true),
        Index("job_key"),
        Index("status"),
        Index("created_at")
    ]
)
data class TokenBatchJobEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "job_key") val jobKey: String,
    /**
     * Holds `jobKey` ONLY while status is RUNNING or PAUSED; released (NULL) atomically
     * on COMPLETED / CANCELLED / FAILED so subsequent identical runs deduplicate cleanly
     * while completed runs never block a new run with the same candidate set.
     */
    @ColumnInfo(name = "active_key") val activeKey: String? = null,
    /** Monotonic execution epoch guarding against stale coroutines overwriting resumed runs. */
    @ColumnInfo(name = "run_epoch", defaultValue = "0") val runEpoch: Long = 0L,
    val mode: String,
    @ColumnInfo(name = "trigger_type") val triggerType: String,
    val status: String,
    @ColumnInfo(name = "total_count") val totalCount: Int,
    @ColumnInfo(name = "completed_count") val completedCount: Int = 0,
    @ColumnInfo(name = "rotated_count") val rotatedCount: Int = 0,
    @ColumnInfo(name = "valid_unrotated_count") val validUnrotatedCount: Int = 0,
    @ColumnInfo(name = "failed_count") val failedCount: Int = 0,
    @ColumnInfo(name = "skipped_count") val skippedCount: Int = 0,
    @ColumnInfo(name = "needs_auth_count") val needsAuthCount: Int = 0,
    @ColumnInfo(name = "last_email") val lastEmail: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "updated_at") val updatedAt: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "finished_at") val finishedAt: Long? = null
)

@Entity(
    tableName = "token_batch_job_items",
    primaryKeys = ["job_id", "account_id"],
    foreignKeys = [
        ForeignKey(
            entity = TokenBatchJobEntity::class,
            parentColumns = ["id"],
            childColumns = ["job_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["job_id", "state", "position"]),
        Index("account_id")
    ]
)
data class TokenBatchJobItemEntity(
    @ColumnInfo(name = "job_id") val jobId: Long,
    @ColumnInfo(name = "account_id") val accountId: Long,
    val position: Int,
    val state: String,
    val outcome: String? = null,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = System.currentTimeMillis()
)

data class TokenHistoryListItem(
    val id: Long,
    @ColumnInfo(name = "account_id") val accountId: Long,
    @ColumnInfo(name = "account_email") val accountEmail: String,
    @ColumnInfo(name = "timestamp_ms") val timestampMs: Long,
    val source: String,
    @ColumnInfo(name = "trigger_type") val triggerType: String,
    val channel: String,
    val outcome: String,
    val rotated: Boolean,
    @ColumnInfo(name = "http_status") val httpStatus: Int?,
    @ColumnInfo(name = "retry_after_ms") val retryAfterMs: Long?,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    val summary: String
)

data class TokenHistoryStats(
    val total: Int = 0,
    val rotatedCount: Int = 0,
    val unrotatedCount: Int = 0,
    val transientFailCount: Int = 0,
    val rateLimitCount: Int = 0,
    val authInvalidCount: Int = 0,
    val skippedCount: Int = 0
)

data class TokenHistoryDailyBucket(
    @ColumnInfo(name = "day_bucket") val dayBucket: Long,
    val total: Int,
    @ColumnInfo(name = "success_count") val successCount: Int,
    @ColumnInfo(name = "fail_count") val failCount: Int,
    @ColumnInfo(name = "auth_invalid_count") val authInvalidCount: Int
)

data class TokenSummaryCounts(
    val total: Int = 0,
    val healthyCount: Int = 0,
    val expiringCount: Int = 0,
    val unknownCount: Int = 0,
    val failedCount: Int = 0,
    val needsAuthCount: Int = 0,
    val disabledCount: Int = 0,
    val autoRenewCount: Int = 0
)

object TokenCandidateAdapter {
    fun from(account: AccountEntity): TokenCandidateSnapshot = account.toTokenCandidateSnapshot()
}

fun AccountEntity.toTokenCandidateSnapshot(): TokenCandidateSnapshot = TokenCandidateSnapshot(
    accountId = id,
    protocol = protocol,
    status = status,
    autoRenew = autoRenew,
    estimatedExpiresAt = rtExpiresAt,
    lastAttemptAt = lastAttemptAt,
    lastSuccessAt = lastSuccessAt,
    lastRotatedAt = lastRotatedAt,
    nextRetryAt = nextRetryAt,
    consecutiveFailures = consecutiveFailures,
    needsReauth = needsReauth
)

@Dao
interface TokenRefreshHistoryDao {
    @Insert
    suspend fun insert(entry: TokenRefreshHistoryEntity): Long

    @Query("DELETE FROM token_refresh_history WHERE timestamp_ms < :cutoffMs")
    suspend fun pruneOlderThan(cutoffMs: Long): Int

    @Query("DELETE FROM token_refresh_history WHERE account_id IN (:accountIds)")
    suspend fun deleteForAccounts(accountIds: List<Long>): Int

    @Query(
        """
        SELECT COUNT(*) FROM token_refresh_history
        WHERE account_id = :accountId
        """
    )
    suspend fun countForAccount(accountId: Long): Int

    @Query(
        """
        SELECT * FROM token_refresh_history
        WHERE account_id = :accountId
        ORDER BY timestamp_ms DESC, id DESC
        LIMIT :limit
        """
    )
    fun observeRecentForAccount(accountId: Long, limit: Int = 5): Flow<List<TokenRefreshHistoryEntity>>

    @Query(
        """
        SELECT * FROM token_refresh_history
        WHERE account_id = :accountId
        ORDER BY timestamp_ms DESC, id DESC
        LIMIT :limit
        """
    )
    suspend fun getRecentForAccount(accountId: Long, limit: Int = 10): List<TokenRefreshHistoryEntity>

    @Query(
        """
        SELECT
            COUNT(*) AS total,
            COALESCE(SUM(CASE WHEN outcome = 'ROTATED' THEN 1 ELSE 0 END), 0) AS rotatedCount,
            COALESCE(SUM(CASE WHEN outcome = 'VALID_UNROTATED' THEN 1 ELSE 0 END), 0) AS unrotatedCount,
            COALESCE(SUM(CASE WHEN outcome IN ('TRANSIENT_NETWORK', 'SERVER_ERROR', 'UNKNOWN_ERROR') THEN 1 ELSE 0 END), 0) AS transientFailCount,
            COALESCE(SUM(CASE WHEN outcome = 'RATE_LIMITED' THEN 1 ELSE 0 END), 0) AS rateLimitCount,
            COALESCE(SUM(CASE WHEN outcome IN ('AUTH_INVALID', 'SCOPE_DENIED', 'UNAUTHORIZED_CLIENT', 'MISSING_TOKEN') THEN 1 ELSE 0 END), 0) AS authInvalidCount,
            COALESCE(SUM(CASE WHEN outcome IN ('SKIPPED_DISABLED', 'SKIPPED_NON_OUTLOOK', 'SKIPPED_MANUAL_DISABLED', 'SKIPPED_STALE', 'SKIPPED_RATE_LIMIT_COOLDOWN', 'SKIPPED_NOT_DUE', 'CANCELLED') THEN 1 ELSE 0 END), 0) AS skippedCount
        FROM token_refresh_history
        WHERE timestamp_ms >= :sinceMs
        """
    )
    fun observeStatsSince(sinceMs: Long): Flow<TokenHistoryStats>

    @Query(
        """
        SELECT
            ((timestamp_ms + :tzOffsetMs) / 86400000) AS day_bucket,
            COUNT(*) AS total,
            COALESCE(SUM(CASE WHEN outcome IN ('ROTATED', 'VALID_UNROTATED') THEN 1 ELSE 0 END), 0) AS success_count,
            COALESCE(SUM(CASE WHEN outcome IN ('TRANSIENT_NETWORK', 'RATE_LIMITED', 'SERVER_ERROR', 'UNKNOWN_ERROR') THEN 1 ELSE 0 END), 0) AS fail_count,
            COALESCE(SUM(CASE WHEN outcome IN ('AUTH_INVALID', 'SCOPE_DENIED', 'UNAUTHORIZED_CLIENT', 'MISSING_TOKEN') THEN 1 ELSE 0 END), 0) AS auth_invalid_count
        FROM token_refresh_history
        WHERE timestamp_ms >= :sinceMs
        GROUP BY day_bucket
        ORDER BY day_bucket ASC
        """
    )
    fun observeDailyTrendSince(sinceMs: Long, tzOffsetMs: Long): Flow<List<TokenHistoryDailyBucket>>

    @Query(
        """
        SELECT h.id, h.account_id, a.email AS account_email, h.timestamp_ms, h.source,
               h.trigger_type, h.channel, h.outcome, h.rotated, h.http_status,
               h.retry_after_ms, h.duration_ms, h.summary
        FROM token_refresh_history h
        INNER JOIN accounts a ON a.id = h.account_id
        WHERE h.timestamp_ms >= :sinceMs
          AND (
              :outcomeFilter IS NULL
              OR (:outcomeFilter = 'SUCCESS' AND h.outcome IN ('ROTATED', 'VALID_UNROTATED'))
              OR (:outcomeFilter = 'FAILED' AND h.outcome IN ('TRANSIENT_NETWORK', 'RATE_LIMITED', 'SERVER_ERROR', 'UNKNOWN_ERROR'))
              OR (:outcomeFilter = 'AUTH_INVALID' AND h.outcome IN ('AUTH_INVALID', 'SCOPE_DENIED', 'UNAUTHORIZED_CLIENT', 'MISSING_TOKEN'))
              OR (:outcomeFilter = 'SKIPPED' AND h.outcome IN ('SKIPPED_DISABLED', 'SKIPPED_NON_OUTLOOK', 'SKIPPED_MANUAL_DISABLED', 'SKIPPED_STALE', 'SKIPPED_RATE_LIMIT_COOLDOWN', 'SKIPPED_NOT_DUE', 'CANCELLED'))
              OR h.outcome = :outcomeFilter
          )
          AND (:search = '' OR instr(lower(a.email), lower(:search)) > 0 OR instr(lower(h.summary), lower(:search)) > 0)
        ORDER BY h.timestamp_ms DESC, h.id DESC
        """
    )
    fun pagingHistory(
        sinceMs: Long,
        outcomeFilter: String? = null,
        search: String = ""
    ): PagingSource<Int, TokenHistoryListItem>
}

@Dao
interface TokenBatchJobDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertJobIgnore(job: TokenBatchJobEntity): Long

    @Update
    suspend fun updateJob(job: TokenBatchJobEntity)

    @Query("SELECT * FROM token_batch_jobs WHERE id = :jobId LIMIT 1")
    suspend fun getJobById(jobId: Long): TokenBatchJobEntity?

    @Query("SELECT * FROM token_batch_jobs WHERE id = :jobId LIMIT 1")
    fun observeJobById(jobId: Long): Flow<TokenBatchJobEntity?>

    @Query("SELECT * FROM token_batch_jobs WHERE active_key = :activeKey AND status IN ('RUNNING', 'PAUSED') LIMIT 1")
    suspend fun findActiveByKey(activeKey: String): TokenBatchJobEntity?

    @Query("SELECT * FROM token_batch_jobs WHERE status IN ('RUNNING', 'PAUSED') ORDER BY CASE status WHEN 'RUNNING' THEN 0 ELSE 1 END, updated_at DESC")
    fun observeActiveAndPausedJobs(): Flow<List<TokenBatchJobEntity>>

    @Query("SELECT * FROM token_batch_jobs WHERE status IN ('RUNNING', 'PAUSED') ORDER BY updated_at DESC LIMIT 1")
    fun observeLatestActiveJob(): Flow<TokenBatchJobEntity?>

    @Query("SELECT * FROM token_batch_jobs ORDER BY created_at DESC LIMIT 1")
    fun observeLatestJob(): Flow<TokenBatchJobEntity?>

    @Query("SELECT * FROM token_batch_jobs WHERE status IN ('COMPLETED', 'CANCELLED', 'FAILED') ORDER BY updated_at DESC LIMIT 1")
    fun observeLatestFinishedJob(): Flow<TokenBatchJobEntity?>

    @Query("SELECT * FROM token_batch_jobs WHERE status = 'RUNNING'")
    suspend fun getRunningJobs(): List<TokenBatchJobEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertItems(items: List<TokenBatchJobItemEntity>)

    @Query(
        """
        SELECT * FROM token_batch_job_items
        WHERE job_id = :jobId AND state = 'PENDING'
        ORDER BY position ASC
        LIMIT :limit
        """
    )
    suspend fun getNextPendingItems(jobId: Long, limit: Int): List<TokenBatchJobItemEntity>

    @Query("SELECT COUNT(*) FROM token_batch_job_items WHERE job_id = :jobId AND state = 'PENDING'")
    suspend fun countPendingItems(jobId: Long): Int

    @Query("UPDATE token_batch_job_items SET state = :state, outcome = :outcome, updated_at = :now WHERE job_id = :jobId AND account_id = :accountId")
    suspend fun updateItemState(jobId: Long, accountId: Long, state: String, outcome: String?, now: Long = System.currentTimeMillis())

    @Query("UPDATE token_batch_job_items SET state = 'PENDING', updated_at = :now WHERE job_id = :jobId AND state = 'RUNNING'")
    suspend fun resetRunningItemsToPending(jobId: Long, now: Long = System.currentTimeMillis()): Int

    @Query("UPDATE token_batch_job_items SET state = 'CANCELLED', outcome = 'CANCELLED', updated_at = :now WHERE job_id = :jobId AND state IN ('PENDING', 'RUNNING')")
    suspend fun cancelRemainingItems(jobId: Long, now: Long = System.currentTimeMillis()): Int

    @Query(
        """
        UPDATE token_batch_jobs
        SET status = :status,
            active_key = :activeKey,
            updated_at = :now,
            finished_at = :finishedAt
        WHERE id = :jobId
        """
    )
    suspend fun updateJobStatus(
        jobId: Long,
        status: String,
        activeKey: String? = null,
        now: Long = System.currentTimeMillis(),
        finishedAt: Long? = null
    )

    @Query(
        """
        UPDATE token_batch_jobs
        SET status = :status,
            active_key = :activeKey,
            updated_at = :now,
            finished_at = :finishedAt
        WHERE id = :jobId AND run_epoch = :expectedEpoch
        """
    )
    suspend fun updateJobStatusIfEpoch(
        jobId: Long,
        expectedEpoch: Long,
        status: String,
        activeKey: String? = null,
        now: Long = System.currentTimeMillis(),
        finishedAt: Long? = null
    ): Int

    @Query(
        """
        UPDATE token_batch_jobs
        SET run_epoch = run_epoch + 1,
            status = 'RUNNING',
            active_key = job_key,
            updated_at = :now,
            finished_at = NULL
        WHERE id = :jobId AND status IN ('RUNNING', 'PAUSED', 'FAILED')
        """
    )
    suspend fun claimExecutionEpoch(jobId: Long, now: Long = System.currentTimeMillis()): Int

    @Query("SELECT run_epoch FROM token_batch_jobs WHERE id = :jobId LIMIT 1")
    suspend fun getRunEpoch(jobId: Long): Long?

    @Query(
        """
        UPDATE token_batch_jobs
        SET completed_count = :completed,
            rotated_count = :rotated,
            valid_unrotated_count = :validUnrotated,
            failed_count = :failed,
            skipped_count = :skipped,
            needs_auth_count = :needsAuth,
            last_email = :lastEmail,
            updated_at = :now
        WHERE id = :jobId AND run_epoch = :expectedEpoch
        """
    )
    suspend fun updateJobProgressIfEpoch(
        jobId: Long,
        expectedEpoch: Long,
        completed: Int,
        rotated: Int,
        validUnrotated: Int,
        failed: Int,
        skipped: Int,
        needsAuth: Int,
        lastEmail: String?,
        now: Long = System.currentTimeMillis()
    ): Int

    @Query(
        """
        UPDATE token_batch_jobs
        SET completed_count = :completed,
            rotated_count = :rotated,
            valid_unrotated_count = :validUnrotated,
            failed_count = :failed,
            skipped_count = :skipped,
            needs_auth_count = :needsAuth,
            last_email = :lastEmail,
            updated_at = :now
        WHERE id = :jobId
        """
    )
    suspend fun updateJobProgress(
        jobId: Long,
        completed: Int,
        rotated: Int,
        validUnrotated: Int,
        failed: Int,
        skipped: Int,
        needsAuth: Int,
        lastEmail: String?,
        now: Long = System.currentTimeMillis()
    )

    @Query("DELETE FROM token_batch_job_items WHERE account_id IN (:accountIds)")
    suspend fun deleteItemsForAccounts(accountIds: List<Long>): Int

    @Query("DELETE FROM token_batch_jobs WHERE status IN ('COMPLETED', 'CANCELLED', 'FAILED') AND updated_at < :cutoffMs")
    suspend fun pruneOldJobs(cutoffMs: Long): Int
}
