package com.zmail.core.storage

import androidx.paging.PagingSource
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Update
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.zmail.core.model.AccountStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// Only sync retries transient failures. Sender selection still requires ACTIVE.
internal val SYNC_STATUSES = listOf(AccountStatus.ACTIVE.name, AccountStatus.ERROR.name)

object DraftAttachmentRefs {
    private val json = Json { ignoreUnknownKeys = true }

    fun extractBlobKeys(rawJson: String): List<String> {
        if (rawJson.isBlank() || rawJson == "[]") return emptyList()
        return runCatching {
            json.parseToJsonElement(rawJson).jsonArray.mapNotNull { el ->
                el.jsonObject["blobKey"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            }
        }.getOrDefault(emptyList())
    }
}

data class MessageAccountPair(
    @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "account_id") val accountId: Long
)

@Dao
interface GroupDao {
    @Query(
        """
        SELECT g.id, g.parent_id, g.name, g.sort_order, g.proxy_url, g.default_sync_tier,
               COUNT(a.id) AS account_count,
               COALESCE(SUM(a.unread_count), 0) AS unread_count
        FROM groups g
        LEFT JOIN accounts a ON a.group_id = g.id
        GROUP BY g.id
        ORDER BY g.sort_order ASC, g.id ASC
        """
    )
    fun observeGroupsWithCounts(): Flow<List<GroupWithCount>>

    @Query("SELECT * FROM groups ORDER BY sort_order ASC, id ASC")
    suspend fun getAll(): List<GroupEntity>

    @Query("SELECT * FROM groups WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): GroupEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(group: GroupEntity): Long

    @Update
    suspend fun update(group: GroupEntity)

    @Query("DELETE FROM groups WHERE id = :id AND id != 1")
    suspend fun deleteNonDefault(id: Long)

    @Query("UPDATE groups SET parent_id = NULL WHERE parent_id = :deletedParentId")
    suspend fun detachChildren(deletedParentId: Long)

    @Query("UPDATE groups SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("UPDATE groups SET sort_order = :sortOrder WHERE id = :id")
    suspend fun updateSortOrder(id: Long, sortOrder: Int)
}

// Match the whole filtered account set, independent of the pages loaded by the UI.
private const val ACCOUNT_FILTER = """
        FROM accounts a
        INNER JOIN groups g ON g.id = a.group_id
        WHERE (:hasGroupFilter = 0 OR a.group_id IN (:groupIds))
          AND (:syncTier IS NULL OR a.sync_tier = :syncTier)
          AND (
              :statusMode IS NULL
              OR (:statusMode = 'ISSUES' AND a.status IN ('AUTH_EXPIRED', 'ERROR'))
              OR (:statusMode = 'EXPIRING' AND a.protocol = 'OUTLOOK_GRAPH' AND a.status != 'DISABLED' AND a.rt_expires_at IS NOT NULL AND a.rt_expires_at <= :expiringBeforeUtc)
              OR a.status = :statusMode
          )
          AND (:providerPreset IS NULL OR a.provider_preset = :providerPreset)
          AND (
              :proxyFilter IS NULL
              OR (:proxyFilter = 'CUSTOM' AND a.proxy_url_override IS NOT NULL AND TRIM(a.proxy_url_override) != '')
              OR (:proxyFilter = 'DEFAULT' AND (a.proxy_url_override IS NULL OR TRIM(a.proxy_url_override) = ''))
          )
          AND (:tagId IS NULL OR EXISTS (SELECT 1 FROM account_tags at WHERE at.account_id = a.id AND at.tag_id = :tagId))
          AND (:search = '' OR instr(lower(a.email), lower(:search)) > 0 OR instr(lower(a.display_name), lower(:search)) > 0 OR instr(lower(a.remarks), lower(:search)) > 0 OR EXISTS (SELECT 1 FROM account_aliases al WHERE al.account_id = a.id AND instr(lower(al.alias_email), lower(:search)) > 0))
"""

// Allow temporary network/sync ERROR accounts to send via SMTP, while still blocking
// DISABLED, AUTH_EXPIRED, and any ERROR row whose recorded sync error indicates auth failure.
private const val SENDABLE_STATUS_FILTER = """
    (
        status = 'ACTIVE'
        OR (
            status = 'ERROR'
            AND (
                last_sync_error IS NULL
                OR (
                    instr(last_sync_error, '认证失败') = 0
                    AND instr(last_sync_error, '授权失效') = 0
                    AND instr(last_sync_error, '授权已失效') = 0
                    AND instr(last_sync_error, '授权已过期') = 0
                    AND instr(last_sync_error, '登录失败') = 0
                    AND instr(lower(last_sync_error), 'invalid_grant') = 0
                    AND instr(lower(last_sync_error), 'aadsts') = 0
                    AND instr(lower(last_sync_error), 'bad credentials') = 0
                    AND instr(lower(last_sync_error), 'invalid credentials') = 0
                    AND instr(lower(last_sync_error), 'authentication failed') = 0
                    AND instr(lower(last_sync_error), 'unauthorized') = 0
                    AND instr(lower(last_sync_error), 'interaction_required') = 0
                    AND instr(lower(last_sync_error), 'consent_required') = 0
                    AND instr(last_sync_error, '535') = 0
                    AND instr(last_sync_error, '534') = 0
                )
            )
        )
    )
"""

@Dao
interface AccountDao {
    @Query("UPDATE accounts SET auto_renew = :enabled WHERE id = :id AND protocol = 'OUTLOOK_GRAPH'")
    suspend fun setAutoRenew(id: Long, enabled: Boolean)

    @Query("SELECT id FROM accounts WHERE auto_renew = 1 AND protocol = 'OUTLOOK_GRAPH' AND status IN ('ACTIVE','ERROR') AND (last_refresh_at IS NULL OR last_refresh_at < :before)")
    suspend fun autoRenewCandidates(before: Long): List<Long>

    @Query("UPDATE accounts SET last_scope_mode = :mode WHERE id = :id")
    suspend fun rememberScope(id: Long, mode: String)

    @Query("SELECT * FROM accounts WHERE group_id = :groupId ORDER BY email COLLATE NOCASE")
    fun observeGroupMembers(groupId: Long): Flow<List<AccountEntity>>

    @Query("UPDATE accounts SET group_id = :destinationId, updated_at = :now WHERE group_id = :sourceId AND id IN (:ids)")
    suspend fun moveGroupMembers(sourceId: Long, destinationId: Long, ids: List<Long>,
        now: Long = System.currentTimeMillis()): Int

    @Query("SELECT a.id " + ACCOUNT_FILTER)
    fun observeMatchingIds(
        hasGroupFilter: Boolean,
        groupIds: List<Long>,
        syncTier: String?,
        statusMode: String?,
        expiringBeforeUtc: Long = 0L,
        providerPreset: String? = null,
        proxyFilter: String? = null,
        tagId: Long? = null,
        search: String,
    ): Flow<List<Long>>

    @Query(
        """
        SELECT a.id, a.group_id, g.name AS group_name, a.email, a.display_name, a.provider_preset,
               a.protocol, a.auto_renew, a.preferred_channel, a.token_scope_pref, a.sync_tier, a.status, a.proxy_url_override, a.unread_count,
               a.last_sync_at, a.last_sync_error, a.rt_expires_at
        """ + ACCOUNT_FILTER + """
        ORDER BY
          CASE WHEN :sortMode = 'CUSTOM' AND a.sort_order > 0 THEN 0 ELSE 1 END,
          CASE WHEN :sortMode = 'CUSTOM' THEN a.sort_order ELSE 0 END,
          CASE WHEN :sortMode = 'TIER' THEN CASE a.sync_tier WHEN 'P0_PINNED' THEN 0 WHEN 'P1_ACTIVE' THEN 1 ELSE 2 END ELSE 0 END ASC,
          CASE WHEN :sortMode = 'UNREAD' THEN a.unread_count ELSE 0 END DESC,
          CASE WHEN :sortMode = 'LAST_SYNC' THEN COALESCE(a.last_sync_at, 0) ELSE 0 END DESC,
          CASE WHEN :sortMode = 'EXPIRING' THEN CASE WHEN a.protocol = 'OUTLOOK_GRAPH' AND a.rt_expires_at IS NOT NULL THEN 0 ELSE 1 END ELSE 0 END ASC,
          CASE WHEN :sortMode = 'EXPIRING' THEN COALESCE(a.rt_expires_at, 9223372036854775807) ELSE 0 END ASC,
          a.email ASC
        """
    )
    fun pagingAccounts(
        hasGroupFilter: Boolean,
        groupIds: List<Long>,
        syncTier: String?,
        statusMode: String?,
        expiringBeforeUtc: Long = 0L,
        providerPreset: String? = null,
        proxyFilter: String? = null,
        tagId: Long? = null,
        search: String,
        sortMode: String = "TIER"
    ): PagingSource<Int, AccountListItem>

    @Query(
        """
        SELECT
            COUNT(*) AS total,
            COALESCE(SUM(CASE WHEN sync_tier = 'P0_PINNED' THEN 1 ELSE 0 END), 0) AS p0Count,
            COALESCE(SUM(CASE WHEN sync_tier = 'P1_ACTIVE' THEN 1 ELSE 0 END), 0) AS p1Count,
            COALESCE(SUM(CASE WHEN sync_tier = 'P2_DORMANT' THEN 1 ELSE 0 END), 0) AS p2Count,
            COALESCE(SUM(CASE WHEN status = 'ACTIVE' THEN 1 ELSE 0 END), 0) AS activeCount,
            COALESCE(SUM(CASE WHEN status = 'AUTH_EXPIRED' THEN 1 ELSE 0 END), 0) AS authExpiredCount,
            COALESCE(SUM(CASE WHEN status = 'ERROR' THEN 1 ELSE 0 END), 0) AS errorCount,
            COALESCE(SUM(CASE WHEN status = 'DISABLED' THEN 1 ELSE 0 END), 0) AS disabledCount,
            COALESCE(SUM(CASE WHEN proxy_url_override IS NOT NULL AND TRIM(proxy_url_override) != '' THEN 1 ELSE 0 END), 0) AS customProxyCount
        FROM accounts
        """
    )
    fun observeCategoryCounts(): Flow<AccountCategoryCounts>

    @Query(
        """
        SELECT provider_preset, COUNT(*) AS count
        FROM accounts
        GROUP BY provider_preset
        ORDER BY count DESC, provider_preset ASC
        """
    )
    fun observeProviderCounts(): Flow<List<ProviderCountItem>>

    @Query(
        """
        SELECT COUNT(*) FROM accounts
        WHERE protocol = 'OUTLOOK_GRAPH'
          AND status != 'DISABLED'
          AND rt_expires_at IS NOT NULL
          AND rt_expires_at <= :beforeUtc
        """
    )
    fun observeExpiringOutlookCount(beforeUtc: Long): Flow<Int>

    @Query("SELECT * FROM accounts ORDER BY id ASC")
    suspend fun getAll(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE sync_tier = :tier AND status = 'ACTIVE' ORDER BY id ASC")
    suspend fun getActiveByTier(tier: String): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE sync_tier = :tier AND " + SENDABLE_STATUS_FILTER + " ORDER BY CASE status WHEN 'ACTIVE' THEN 0 ELSE 1 END, id ASC")
    suspend fun getSendableByTier(tier: String): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE sync_tier = :tier AND status IN (:statuses) ORDER BY id ASC")
    suspend fun getForTierSync(tier: String, statuses: List<String> = SYNC_STATUSES): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE group_id IN (:groupIds) AND status IN (:statuses) ORDER BY id ASC")
    suspend fun getForGroupSync(groupIds: List<Long>, statuses: List<String> = SYNC_STATUSES): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE sync_tier = 'P0_PINNED' ORDER BY email ASC")
    fun observePinnedAccounts(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE sync_tier = 'P1_ACTIVE' ORDER BY email ASC")
    fun observeActiveTierAccounts(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE status = 'ACTIVE' ORDER BY CASE sync_tier WHEN 'P0_PINNED' THEN 0 WHEN 'P1_ACTIVE' THEN 1 ELSE 2 END, email ASC")
    fun observeAllActiveAccounts(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE " + SENDABLE_STATUS_FILTER + " ORDER BY CASE sync_tier WHEN 'P0_PINNED' THEN 0 WHEN 'P1_ACTIVE' THEN 1 ELSE 2 END, CASE status WHEN 'ACTIVE' THEN 0 ELSE 1 END, email ASC")
    fun observeSendableAccounts(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE protocol = 'OUTLOOK_GRAPH' ORDER BY CASE WHEN status = 'AUTH_EXPIRED' THEN 0 WHEN status = 'ERROR' THEN 1 ELSE 2 END, COALESCE(rt_expires_at, 0) ASC, email ASC")
    fun observeOutlookAccounts(): Flow<List<AccountEntity>>

    @Query(
        """
        SELECT * FROM accounts
        WHERE protocol = 'OUTLOOK_GRAPH'
          AND status != 'DISABLED'
          AND (rt_expires_at IS NULL OR rt_expires_at <= :expiringBeforeUtc OR status = 'AUTH_EXPIRED')
        ORDER BY COALESCE(rt_expires_at, 0) ASC
        """
    )
    suspend fun getOutlookRefreshCandidates(expiringBeforeUtc: Long): List<AccountEntity>

    @Query("UPDATE accounts SET rt_expires_at = :rtExpiresAt, last_refresh_at = :lastRefreshAt, last_rotated_at = :lastRotatedAt, status = :status, last_sync_error = :error, updated_at = :lastRefreshAt WHERE id = :accountId")
    suspend fun updateTokenRefreshResult(
        accountId: Long,
        rtExpiresAt: Long?,
        lastRefreshAt: Long,
        lastRotatedAt: Long?,
        status: String,
        error: String?
    )

    @Query("UPDATE accounts SET preferred_channel = :channel, updated_at = :now WHERE id = :accountId")
    suspend fun updatePreferredChannel(accountId: Long, channel: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE accounts SET access_token_expires_at = :expiresAt, token_scope_pref = :tokenScope, updated_at = :now WHERE id = :accountId")
    suspend fun updateAccessTokenCache(accountId: Long, expiresAt: Long, tokenScope: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE accounts SET unread_count = :unread, updated_at = :now WHERE id = :accountId")
    suspend fun updateUnreadCount(accountId: Long, unread: Int, now: Long = System.currentTimeMillis())

    @Query("UPDATE accounts SET last_sync_at = :syncAt, last_sync_error = :error, status = :status, updated_at = :syncAt WHERE id = :accountId")
    suspend fun updateSyncStatusOnly(accountId: Long, syncAt: Long, error: String?, status: String)

    @Query("SELECT * FROM accounts WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): AccountEntity?

    @Query("SELECT * FROM accounts WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE email = :email LIMIT 1")
    suspend fun getByEmail(email: String): AccountEntity?

    @Query("SELECT COUNT(*) FROM accounts")
    fun observeTotalCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(account: AccountEntity): Long

    @Update
    suspend fun update(account: AccountEntity)

    @Query("UPDATE accounts SET sync_tier = :tier, updated_at = :now WHERE id IN (:ids)")
    suspend fun batchUpdateTier(ids: List<Long>, tier: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE accounts SET group_id = :groupId, updated_at = :now WHERE id IN (:ids)")
    suspend fun batchUpdateGroup(ids: List<Long>, groupId: Long, now: Long = System.currentTimeMillis())

    @Query("UPDATE accounts SET proxy_url_override = :proxyUrl, updated_at = :now WHERE id IN (:ids)")
    suspend fun batchUpdateProxy(ids: List<Long>, proxyUrl: String?, now: Long = System.currentTimeMillis())

    @Query("UPDATE accounts SET status = :status, updated_at = :now WHERE id IN (:ids)")
    suspend fun batchUpdateStatus(ids: List<Long>, status: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE accounts SET unread_count = :unread, last_sync_at = :syncAt, last_sync_error = :error, status = :status, updated_at = :syncAt WHERE id = :accountId")
    suspend fun updateSyncResult(accountId: Long, unread: Int, syncAt: Long, error: String?, status: String)

    @Query("DELETE FROM accounts WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)
}

@Dao
interface AccountSecretDao {
    @Query("SELECT * FROM account_secrets")
    suspend fun getAll(): List<AccountSecretEntity>

    @Query("SELECT * FROM account_secrets WHERE account_id = :accountId AND secret_type = :secretType LIMIT 1")
    suspend fun get(accountId: Long, secretType: String): AccountSecretEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AccountSecretEntity)

    @Query("DELETE FROM account_secrets WHERE account_id = :accountId")
    suspend fun deleteForAccount(accountId: Long)
}

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders WHERE account_id = :accountId ORDER BY CASE role WHEN 'INBOX' THEN 0 WHEN 'SENT' THEN 1 WHEN 'DRAFTS' THEN 2 WHEN 'JUNK' THEN 3 WHEN 'TRASH' THEN 4 WHEN 'ARCHIVE' THEN 5 ELSE 6 END, display_name ASC")
    fun observeForAccount(accountId: Long): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders WHERE account_id = :accountId AND role = 'INBOX' LIMIT 1")
    suspend fun getInboxForAccount(accountId: Long): FolderEntity?

    @Query("SELECT * FROM folders WHERE account_id = :accountId AND role = :role LIMIT 1")
    suspend fun getByRole(accountId: Long, role: String): FolderEntity?

    @Query("SELECT * FROM folders WHERE id = :folderId LIMIT 1")
    suspend fun getById(folderId: Long): FolderEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(folder: FolderEntity): Long

    @Query("SELECT * FROM folders WHERE account_id = :accountId AND remote_name = :remoteName LIMIT 1")
    suspend fun getByRemoteName(accountId: Long, remoteName: String): FolderEntity?

    @Query("SELECT COUNT(*) FROM folders WHERE account_id = :accountId")
    suspend fun countForAccount(accountId: Long): Int

    @Update
    suspend fun update(folder: FolderEntity)
}

@Dao
interface MessageDao {
    @Query("SELECT m.* FROM messages m JOIN folders f ON m.folder_id=f.id WHERE m.account_id=:id AND m.is_local_deleted=0 AND f.role='INBOX' ORDER BY m.date_utc DESC LIMIT 5")
    suspend fun recentInbox(id: Long): List<MessageEntity>

    @Query(
        """
        SELECT m.id, m.account_id, a.email AS account_email, m.folder_id,
               m.from_addr, m.from_name, m.subject, m.preview_text, m.date_utc,
               m.has_attachments, m.is_seen, m.is_starred, m.extracted_otp,
               (SELECT COUNT(*) FROM messages t WHERE t.account_id = m.account_id AND t.conversation_id IS NOT NULL AND t.conversation_id = m.conversation_id AND t.is_local_deleted = 0) AS thread_count
        FROM messages m
        INNER JOIN accounts a ON a.id = m.account_id
        INNER JOIN folders f ON f.id = m.folder_id
        WHERE m.is_local_deleted = 0
          AND m.is_local_archived = 0
          AND f.role = 'INBOX'
          AND a.sync_tier = 'P0_PINNED'
        ORDER BY m.date_utc DESC
        """
    )
    fun pagingUnifiedP0Inbox(): PagingSource<Int, MessageListItem>

    @Query(
        """
        SELECT m.id, m.account_id, a.email AS account_email, m.folder_id,
               m.from_addr, m.from_name, m.subject, m.preview_text, m.date_utc,
               m.has_attachments, m.is_seen, m.is_starred, m.extracted_otp,
               (SELECT COUNT(*) FROM messages t WHERE t.account_id = m.account_id AND t.conversation_id IS NOT NULL AND t.conversation_id = m.conversation_id AND t.is_local_deleted = 0) AS thread_count
        FROM messages m
        INNER JOIN accounts a ON a.id = m.account_id
        INNER JOIN folders f ON f.id = m.folder_id
        WHERE m.is_local_deleted = 0
          AND m.is_local_archived = 0
          AND m.is_seen = 0
          AND f.role = 'INBOX'
          AND a.sync_tier = 'P0_PINNED'
        ORDER BY m.date_utc DESC
        """
    )
    fun pagingUnreadP0Inbox(): PagingSource<Int, MessageListItem>

    @Query(
        """
        SELECT m.id, m.account_id, a.email AS account_email, m.folder_id,
               m.from_addr, m.from_name, m.subject, m.preview_text, m.date_utc,
               m.has_attachments, m.is_seen, m.is_starred, m.extracted_otp,
               (SELECT COUNT(*) FROM messages t WHERE t.account_id = m.account_id AND t.conversation_id IS NOT NULL AND t.conversation_id = m.conversation_id AND t.is_local_deleted = 0) AS thread_count
        FROM messages m
        INNER JOIN accounts a ON a.id = m.account_id
        INNER JOIN folders f ON f.id = m.folder_id
        WHERE m.is_local_deleted = 0
          AND m.is_local_archived = 0
          AND f.role = 'INBOX'
          AND a.sync_tier = 'P0_PINNED'
          AND m.extracted_otp IS NOT NULL
          AND m.extracted_otp != ''
        ORDER BY m.date_utc DESC
        """
    )
    fun pagingOtpP0Inbox(): PagingSource<Int, MessageListItem>

    @Query(
        """
        SELECT m.id, m.account_id, a.email AS account_email, m.folder_id,
               m.from_addr, m.from_name, m.subject, m.preview_text, m.date_utc,
               m.has_attachments, m.is_seen, m.is_starred, m.extracted_otp,
               (SELECT COUNT(*) FROM messages t WHERE t.account_id = m.account_id AND t.conversation_id IS NOT NULL AND t.conversation_id = m.conversation_id AND t.is_local_deleted = 0) AS thread_count
        FROM messages m
        INNER JOIN accounts a ON a.id = m.account_id
        WHERE m.is_local_deleted = 0
          AND m.is_starred = 1
        ORDER BY m.date_utc DESC
        """
    )
    fun pagingStarredMessages(): PagingSource<Int, MessageListItem>

    @Query(
        """
        SELECT m.id, m.account_id, a.email AS account_email, m.folder_id,
               m.from_addr, m.from_name, m.subject, m.preview_text, m.date_utc,
               m.has_attachments, m.is_seen, m.is_starred, m.extracted_otp,
               (SELECT COUNT(*) FROM messages t WHERE t.account_id = m.account_id AND t.conversation_id IS NOT NULL AND t.conversation_id = m.conversation_id AND t.is_local_deleted = 0) AS thread_count
        FROM messages m
        INNER JOIN accounts a ON a.id = m.account_id
        INNER JOIN folders f ON f.id = m.folder_id
        WHERE m.is_local_deleted = 0
          AND m.is_local_archived = 0
          AND f.role = 'INBOX'
          AND a.sync_tier IN (:tiers)
        ORDER BY m.date_utc DESC
        """
    )
    fun pagingUnifiedInboxByTiers(tiers: List<String>): PagingSource<Int, MessageListItem>

    @Query(
        """
        SELECT m.id, m.account_id, a.email AS account_email, m.folder_id,
               m.from_addr, m.from_name, m.subject, m.preview_text, m.date_utc,
               m.has_attachments, m.is_seen, m.is_starred, m.extracted_otp,
               (SELECT COUNT(*) FROM messages t WHERE t.account_id = m.account_id AND t.conversation_id IS NOT NULL AND t.conversation_id = m.conversation_id AND t.is_local_deleted = 0) AS thread_count
        FROM messages m
        INNER JOIN accounts a ON a.id = m.account_id
        INNER JOIN folders f ON f.id = m.folder_id
        WHERE m.is_local_deleted = 0
          AND m.is_local_archived = 0
          AND m.is_seen = 0
          AND f.role = 'INBOX'
          AND a.sync_tier IN (:tiers)
        ORDER BY m.date_utc DESC
        """
    )
    fun pagingUnreadInboxByTiers(tiers: List<String>): PagingSource<Int, MessageListItem>

    @Query(
        """
        SELECT m.id, m.account_id, a.email AS account_email, m.folder_id,
               m.from_addr, m.from_name, m.subject, m.preview_text, m.date_utc,
               m.has_attachments, m.is_seen, m.is_starred, m.extracted_otp,
               (SELECT COUNT(*) FROM messages t WHERE t.account_id = m.account_id AND t.conversation_id IS NOT NULL AND t.conversation_id = m.conversation_id AND t.is_local_deleted = 0) AS thread_count
        FROM messages m
        INNER JOIN accounts a ON a.id = m.account_id
        INNER JOIN folders f ON f.id = m.folder_id
        WHERE m.is_local_deleted = 0
          AND m.is_local_archived = 0
          AND f.role = 'INBOX'
          AND a.sync_tier IN (:tiers)
          AND m.extracted_otp IS NOT NULL
          AND m.extracted_otp != ''
        ORDER BY m.date_utc DESC
        """
    )
    fun pagingOtpInboxByTiers(tiers: List<String>): PagingSource<Int, MessageListItem>

    @Query(
        """
        SELECT COUNT(*)
        FROM messages m
        INNER JOIN accounts a ON a.id = m.account_id
        INNER JOIN folders f ON f.id = m.folder_id
        WHERE m.is_local_deleted = 0
          AND m.is_local_archived = 0
          AND m.is_seen = 0
          AND f.role = 'INBOX'
          AND a.sync_tier IN (:tiers)
        """
    )
    fun observeUnreadCountByTiers(tiers: List<String>): Flow<Int>

    @Query(
        """
        SELECT COUNT(*)
        FROM messages m
        INNER JOIN accounts a ON a.id = m.account_id
        INNER JOIN folders f ON f.id = m.folder_id
        WHERE m.is_local_deleted = 0
          AND m.is_local_archived = 0
          AND m.is_seen = 0
          AND f.role = 'INBOX'
          AND a.sync_tier = 'P0_PINNED'
        """
    )
    fun observeP0UnreadCount(): Flow<Int>

    @Query(
        """
        SELECT m.id, m.account_id, a.email AS account_email, m.folder_id,
               m.from_addr, m.from_name, m.subject, m.preview_text, m.date_utc,
               m.has_attachments, m.is_seen, m.is_starred, m.extracted_otp,
               (SELECT COUNT(*) FROM messages t WHERE t.account_id = m.account_id AND t.conversation_id IS NOT NULL AND t.conversation_id = m.conversation_id AND t.is_local_deleted = 0) AS thread_count
        FROM messages m
        INNER JOIN accounts a ON a.id = m.account_id
        INNER JOIN folders f ON f.id = m.folder_id
        WHERE m.is_local_deleted = 0
          AND f.role = 'INBOX'
          AND a.group_id IN (:groupIds)
        ORDER BY m.date_utc DESC
        """
    )
    fun pagingGroupInbox(groupIds: List<Long>): PagingSource<Int, MessageListItem>

    @Query(
        """
        SELECT m.id, m.account_id, a.email AS account_email, m.folder_id,
               m.from_addr, m.from_name, m.subject, m.preview_text, m.date_utc,
               m.has_attachments, m.is_seen, m.is_starred, m.extracted_otp,
               (SELECT COUNT(*) FROM messages t WHERE t.account_id = m.account_id AND t.conversation_id IS NOT NULL AND t.conversation_id = m.conversation_id AND t.is_local_deleted = 0) AS thread_count
        FROM messages m
        INNER JOIN accounts a ON a.id = m.account_id
        WHERE m.is_local_deleted = 0
          AND m.account_id = :accountId
          AND m.folder_id = :folderId
        ORDER BY m.date_utc DESC
        """
    )
    fun pagingAccountFolder(accountId: Long, folderId: Long): PagingSource<Int, MessageListItem>

    @Query(
        """
        SELECT m.id, m.account_id, a.email AS account_email, m.folder_id,
               m.from_addr, m.from_name, m.subject, m.preview_text, m.date_utc,
               m.has_attachments, m.is_seen, m.is_starred, m.extracted_otp,
               (SELECT COUNT(*) FROM messages t WHERE t.account_id = m.account_id AND t.conversation_id IS NOT NULL AND t.conversation_id = m.conversation_id AND t.is_local_deleted = 0) AS thread_count
        FROM messages m
        INNER JOIN accounts a ON a.id = m.account_id
        WHERE m.is_local_deleted = 0
          AND (m.subject LIKE '%' || :query || '%' OR m.from_addr LIKE '%' || :query || '%' OR m.from_name LIKE '%' || :query || '%' OR m.preview_text LIKE '%' || :query || '%')
        ORDER BY m.date_utc DESC
        """
    )
    fun pagingSearchFallback(query: String): PagingSource<Int, MessageListItem>

    @RawQuery(observedEntities = [MessageEntity::class, AccountEntity::class])
    fun pagingSearchFtsRaw(query: SupportSQLiteQuery): PagingSource<Int, MessageListItem>

    fun pagingSearchFts(ftsQuery: String): PagingSource<Int, MessageListItem> {
        val sql = """
            SELECT m.id, m.account_id, a.email AS account_email, m.folder_id,
                   m.from_addr, m.from_name, m.subject, m.preview_text, m.date_utc,
                   m.has_attachments, m.is_seen, m.is_starred, m.extracted_otp,
               (SELECT COUNT(*) FROM messages t WHERE t.account_id = m.account_id AND t.conversation_id IS NOT NULL AND t.conversation_id = m.conversation_id AND t.is_local_deleted = 0) AS thread_count
            FROM messages m
            INNER JOIN accounts a ON a.id = m.account_id
            INNER JOIN messages_fts fts ON fts.docid = m.id
            WHERE m.is_local_deleted = 0
              AND messages_fts MATCH ?
            ORDER BY m.date_utc DESC
        """.trimIndent()
        return pagingSearchFtsRaw(SimpleSQLiteQuery(sql, arrayOf(ftsQuery)))
    }

    @Query("SELECT * FROM messages WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): MessageEntity?

    @Query("SELECT * FROM messages WHERE account_id = :accountId AND conversation_id = :conversationId AND is_local_deleted = 0 ORDER BY date_utc ASC, id ASC")
    fun observeConversationMessages(accountId: Long, conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE account_id = :accountId AND folder_id = :folderId AND uid = :uid LIMIT 1")
    suspend fun getByUid(accountId: Long, folderId: Long, uid: Long): MessageEntity?

    @Query("SELECT * FROM messages WHERE account_id = :accountId AND folder_id = :folderId AND uid IN (:uids)")
    suspend fun getByUids(accountId: Long, folderId: Long, uids: List<Long>): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(message: MessageEntity): Long

    @Update
    suspend fun update(message: MessageEntity)

    @Query("UPDATE messages SET is_seen = :seen WHERE id = :id")
    suspend fun setSeen(id: Long, seen: Boolean)

    @Query("UPDATE messages SET is_starred = :starred WHERE id = :id")
    suspend fun setStarred(id: Long, starred: Boolean)

    @Query("UPDATE messages SET is_local_archived = 1 WHERE id = :id")
    suspend fun archiveLocal(id: Long)

    @Query("UPDATE messages SET is_local_deleted = 1 WHERE id = :id")
    suspend fun softDeleteLocal(id: Long)

    @Query("UPDATE messages SET is_local_deleted = 0 WHERE id = :id")
    suspend fun undoDeleteLocal(id: Long)

    @Query("SELECT body_html_blob FROM messages WHERE body_html_blob IS NOT NULL AND account_id IN (SELECT id FROM accounts WHERE sync_tier = 'P0_PINNED')")
    suspend fun getP0HtmlBlobKeys(): List<String>

    @Query("SELECT body_plain_blob FROM messages WHERE body_plain_blob IS NOT NULL AND account_id IN (SELECT id FROM accounts WHERE sync_tier = 'P0_PINNED')")
    suspend fun getP0PlainBlobKeys(): List<String>

    @Query("UPDATE messages SET body_state = 'NONE', body_html_blob = NULL, body_plain_blob = NULL WHERE account_id IN (SELECT id FROM accounts WHERE sync_tier != 'P0_PINNED')")
    suspend fun clearNonP0BodyReferences()

    @Query("UPDATE messages SET body_state = 'NONE', body_html_blob = NULL, body_plain_blob = NULL WHERE body_html_blob IN (:keys) OR body_plain_blob IN (:keys)")
    suspend fun clearBodyReferencesForKeys(keys: List<String>)

    @Query("DELETE FROM messages WHERE account_id = :accountId AND folder_id = :folderId")
    suspend fun deleteForFolder(accountId: Long, folderId: Long)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM messages WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("SELECT id, uid, date_utc FROM messages WHERE account_id = :accountId AND folder_id = :folderId AND is_local_deleted = 0")
    suspend fun getSyncRefsForFolder(accountId: Long, folderId: Long): List<MessageSyncRef>

    @Query("UPDATE messages SET preview_text = :preview WHERE id = :id")
    suspend fun updatePreview(id: Long, preview: String)

    @Query("SELECT body_html_blob FROM messages WHERE body_html_blob IS NOT NULL AND account_id IN (:accountIds)")
    suspend fun getHtmlBlobKeysForAccounts(accountIds: List<Long>): List<String>

    @Query("SELECT body_plain_blob FROM messages WHERE body_plain_blob IS NOT NULL AND account_id IN (:accountIds)")
    suspend fun getPlainBlobKeysForAccounts(accountIds: List<Long>): List<String>

    @Query("SELECT COUNT(*) FROM messages m INNER JOIN folders f ON f.id = m.folder_id WHERE m.account_id = :accountId AND f.role = 'INBOX' AND m.is_local_deleted = 0 AND m.is_local_archived = 0 AND m.is_seen = 0")
    suspend fun countLocalInboxUnread(accountId: Long): Int

    @Query("UPDATE messages SET body_state = 'NONE' WHERE id IN (:messageIds)")
    suspend fun resetBodyStateForIds(messageIds: List<Long>)

    @Query(
        """
        SELECT m.id, m.account_id
        FROM messages m
        INNER JOIN accounts a ON a.id = m.account_id
        INNER JOIN folders f ON f.id = m.folder_id
        WHERE m.is_local_deleted = 0
          AND m.is_local_archived = 0
          AND m.is_seen = 0
          AND f.role = 'INBOX'
          AND a.sync_tier IN (:tiers)
        """
    )
    suspend fun getUnreadMessagePairsByTiers(tiers: List<String>): List<MessageAccountPair>

    @Query(
        """
        SELECT m.id, m.account_id
        FROM messages m
        INNER JOIN accounts a ON a.id = m.account_id
        INNER JOIN folders f ON f.id = m.folder_id
        WHERE m.is_local_deleted = 0
          AND m.is_local_archived = 0
          AND m.is_seen = 0
          AND f.role = 'INBOX'
          AND a.sync_tier = 'P0_PINNED'
        """
    )
    suspend fun getUnreadP0MessagePairs(): List<MessageAccountPair>

    @Query(
        """
        SELECT m.id, m.account_id
        FROM messages m
        INNER JOIN accounts a ON a.id = m.account_id
        INNER JOIN folders f ON f.id = m.folder_id
        WHERE m.is_local_deleted = 0
          AND m.is_seen = 0
          AND f.role = 'INBOX'
          AND a.group_id IN (:groupIds)
        """
    )
    suspend fun getUnreadGroupMessagePairs(groupIds: List<Long>): List<MessageAccountPair>

    @Query(
        """
        SELECT m.id, m.account_id
        FROM messages m
        WHERE m.is_local_deleted = 0
          AND m.is_seen = 0
          AND m.account_id = :accountId
          AND m.folder_id = :folderId
        """
    )
    suspend fun getUnreadAccountFolderMessagePairs(accountId: Long, folderId: Long): List<MessageAccountPair>

    @Query(
        """
        SELECT from_addr
        FROM messages
        WHERE from_addr != ''
          AND is_local_deleted = 0
        GROUP BY LOWER(from_addr)
        ORDER BY MAX(date_utc) DESC
        LIMIT :limit
        """
    )
    suspend fun getRecentSenderEmails(limit: Int = 12): List<String>
}

@Dao
interface AttachmentDao {
    @Query("SELECT * FROM attachments WHERE message_id = :messageId ORDER BY is_inline ASC, id ASC")
    suspend fun getForMessage(messageId: Long): List<AttachmentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<AttachmentEntity>)

    @Query("DELETE FROM attachments WHERE message_id = :messageId")
    suspend fun deleteForMessage(messageId: Long)

    @Query("SELECT blob_key FROM attachments WHERE blob_key IS NOT NULL AND message_id IN (SELECT m.id FROM messages m INNER JOIN accounts a ON a.id = m.account_id WHERE a.sync_tier = 'P0_PINNED')")
    suspend fun getP0AttachmentBlobKeys(): List<String>

    @Query("SELECT message_id FROM attachments WHERE blob_key IN (:keys)")
    suspend fun getMessageIdsForBlobKeys(keys: List<String>): List<Long>

    @Query("UPDATE attachments SET blob_key = NULL WHERE blob_key IN (:keys)")
    suspend fun clearBlobKeys(keys: List<String>)

    @Query("SELECT blob_key FROM attachments WHERE blob_key IS NOT NULL AND message_id IN (SELECT id FROM messages WHERE account_id IN (:accountIds))")
    suspend fun getAttachmentBlobKeysForAccounts(accountIds: List<Long>): List<String>
}

@Dao
interface DraftDao {
    @Query("SELECT * FROM drafts ORDER BY updated_at DESC")
    fun observeAll(): Flow<List<DraftEntity>>

    @Query("SELECT * FROM drafts ORDER BY updated_at DESC")
    suspend fun getAll(): List<DraftEntity>

    @Query("SELECT * FROM drafts WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): DraftEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(draft: DraftEntity): Long

    @Query("DELETE FROM drafts WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM drafts WHERE account_id IN (:accountIds)")
    suspend fun deleteForAccounts(accountIds: List<Long>)

    @Query("SELECT attachments_json FROM drafts")
    suspend fun getAllAttachmentJsons(): List<String>

    @Query("SELECT attachments_json FROM drafts WHERE account_id IN (:accountIds)")
    suspend fun getAttachmentJsonsForAccounts(accountIds: List<Long>): List<String>
}

@Dao
interface OutboxDao {
    @Query("SELECT * FROM outbox_queue WHERE account_id = :id AND forward_rule IS NOT NULL ORDER BY created_at DESC LIMIT 100")
    fun forwardHistory(id: Long): Flow<List<OutboxQueueEntity>>

    @Query(
        """
        SELECT o.id, o.account_id, a.email AS account_email, o.to_summary, o.subject,
               o.channel, o.state, o.retry_count, o.next_retry_at, o.last_error, o.created_at, o.updated_at
        FROM outbox_queue o
        INNER JOIN accounts a ON a.id = o.account_id
        ORDER BY o.created_at DESC
        """
    )
    fun observeAll(): Flow<List<OutboxItemView>>

    @Query("SELECT * FROM outbox_queue WHERE state = 'QUEUED' AND next_retry_at <= :nowUtc ORDER BY next_retry_at ASC, created_at ASC")
    suspend fun getDueQueued(nowUtc: Long = System.currentTimeMillis()): List<OutboxQueueEntity>

    @Query("SELECT MIN(next_retry_at) FROM outbox_queue WHERE state = 'QUEUED'")
    suspend fun getNextQueuedTime(): Long?

    @Query("SELECT COUNT(*) FROM outbox_queue WHERE state = 'QUEUED' AND next_retry_at <= :nowUtc")
    suspend fun countDueQueued(nowUtc: Long = System.currentTimeMillis()): Int

    @Query("SELECT * FROM outbox_queue WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): OutboxQueueEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: OutboxQueueEntity): Long

    @Query("UPDATE outbox_queue SET state = 'SENDING', last_error = NULL, updated_at = :nowUtc WHERE id = :id AND state = 'QUEUED' AND next_retry_at <= :nowUtc")
    suspend fun claimForSending(id: Long, nowUtc: Long): Int

    @Query("UPDATE outbox_queue SET state = :state, retry_count = :retryCount, last_error = :lastError, next_retry_at = :nextRetryAt, updated_at = :updatedAt WHERE id = :id AND state = 'SENDING'")
    suspend fun updateFromSending(
        id: Long,
        state: String,
        retryCount: Int,
        lastError: String?,
        nextRetryAt: Long,
        updatedAt: Long = System.currentTimeMillis()
    ): Int

    @Query("UPDATE outbox_queue SET state = 'QUEUED', retry_count = 0, last_error = NULL, next_retry_at = 0, updated_at = :nowUtc WHERE id = :id AND state IN (:allowedStates)")
    suspend fun requeueManuallyFromAllowedState(id: Long, allowedStates: List<String>, nowUtc: Long): Int

    @Query("UPDATE outbox_queue SET state = 'FAILED', last_error = :error, next_retry_at = 0, updated_at = :nowUtc WHERE id = :id AND state IN (:allowedStates)")
    suspend fun markFailedIfAllowed(id: Long, allowedStates: List<String>, error: String, nowUtc: Long): Int

    @Query("UPDATE outbox_queue SET state = :state, retry_count = :retryCount, last_error = :lastError, next_retry_at = :nextRetryAt, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateState(
        id: Long,
        state: String,
        retryCount: Int,
        lastError: String?,
        nextRetryAt: Long = 0L,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("SELECT COUNT(*) FROM outbox_queue WHERE state IN ('QUEUED', 'SENDING')")
    suspend fun countPending(): Int

    @Query("SELECT mime_blob_key FROM outbox_queue WHERE state IN ('QUEUED', 'SENDING', 'UNKNOWN', 'FAILED')")
    suspend fun getActiveBlobKeys(): List<String>

    @Query("UPDATE outbox_queue SET state = 'UNKNOWN', next_retry_at = 0, last_error = '应用异常中止，发送状态未知，请确认后再决定是否重发', updated_at = :now WHERE state = 'SENDING'")
    suspend fun recoverStaleSendingToUnknown(now: Long = System.currentTimeMillis()): Int

    @Query("DELETE FROM outbox_queue WHERE id = :id AND state IN ('UNKNOWN', 'FAILED', 'ACCEPTED')")
    suspend fun deleteIfResolvable(id: Long): Int

    @Query("DELETE FROM outbox_queue WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT mime_blob_key FROM outbox_queue WHERE account_id IN (:accountIds)")
    suspend fun getBlobKeysForAccounts(accountIds: List<Long>): List<String>

    @Query("DELETE FROM outbox_queue WHERE account_id IN (:accountIds)")
    suspend fun deleteForAccounts(accountIds: List<Long>)

    @Query("DELETE FROM outbox_queue WHERE state = 'ACCEPTED'")
    suspend fun clearAccepted(): Int
}

@Dao
interface WritebackDao {
    @Query("SELECT * FROM writeback_queue WHERE failed = 0 AND execute_after_utc <= :nowUtc ORDER BY execute_after_utc ASC LIMIT 50")
    suspend fun getDue(nowUtc: Long): List<WritebackQueueEntity>

    @Query("SELECT COUNT(*) FROM writeback_queue WHERE failed = 0")
    suspend fun countPending(): Int

    @Query("SELECT COUNT(*) FROM writeback_queue WHERE failed = 0")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM writeback_queue WHERE failed = 1")
    fun observeFailedCount(): Flow<Int>

    @Query("UPDATE writeback_queue SET failed = 1, last_error = :error WHERE id = :id")
    suspend fun markFailed(id: Long, error: String?)

    @Query("UPDATE writeback_queue SET failed = 0, retry_count = 0, last_error = NULL, execute_after_utc = :nowUtc WHERE failed = 1")
    suspend fun retryAllFailed(nowUtc: Long = System.currentTimeMillis()): Int

    @Query("DELETE FROM writeback_queue WHERE failed = 1")
    suspend fun clearFailed(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: WritebackQueueEntity): Long

    @Query("DELETE FROM writeback_queue WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM writeback_queue WHERE message_id = :messageId AND action = :action")
    suspend fun cancelForMessage(messageId: Long, action: String)

    @Query("UPDATE writeback_queue SET retry_count = retry_count + 1, execute_after_utc = :nextRunUtc WHERE id = :id")
    suspend fun incrementRetry(id: Long, nextRunUtc: Long)

    @Query("DELETE FROM writeback_queue WHERE account_id IN (:accountIds)")
    suspend fun deleteForAccounts(accountIds: List<Long>)
}

@Dao
interface AliasDao {
    @Query("SELECT * FROM account_aliases WHERE account_id = :accountId ORDER BY alias_email ASC")
    fun observeForAccount(accountId: Long): Flow<List<AccountAliasEntity>>

    @Query("SELECT * FROM account_aliases WHERE account_id = :accountId ORDER BY alias_email ASC")
    suspend fun getForAccount(accountId: Long): List<AccountAliasEntity>

    @Query("SELECT * FROM account_aliases ORDER BY account_id ASC, alias_email ASC")
    suspend fun getAll(): List<AccountAliasEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entity: AccountAliasEntity): Long

    @Query("DELETE FROM account_aliases WHERE account_id = :accountId")
    suspend fun deleteForAccount(accountId: Long)

    @Query("DELETE FROM account_aliases WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface TagDao {
    @Query("SELECT * FROM tags ORDER BY name ASC")
    fun observeAll(): Flow<List<TagEntity>>

    @Query(
        """
        SELECT t.id, t.name, t.color_hex, COUNT(at.account_id) AS account_count
        FROM tags t
        LEFT JOIN account_tags at ON at.tag_id = t.id
        GROUP BY t.id
        ORDER BY account_count DESC, t.name ASC
        """
    )
    fun observeAllWithCounts(): Flow<List<TagWithCount>>

    @Query("SELECT * FROM tags ORDER BY name ASC")
    suspend fun getAll(): List<TagEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(tag: TagEntity): Long

    @Query("UPDATE tags SET name = :name, color_hex = :colorHex WHERE id = :id")
    suspend fun updateTag(id: Long, name: String, colorHex: String)

    @Query("SELECT * FROM tags WHERE name = :name LIMIT 1")
    suspend fun getByName(name: String): TagEntity?

    @Query("DELETE FROM tags WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addAccountTag(ref: AccountTagCrossRef)

    @Query("DELETE FROM account_tags WHERE account_id = :accountId AND tag_id = :tagId")
    suspend fun removeAccountTag(accountId: Long, tagId: Long)

    @Query("SELECT * FROM account_tags")
    suspend fun getAllCrossRefs(): List<AccountTagCrossRef>

    @Query("SELECT * FROM account_tags")
    fun observeAllCrossRefs(): Flow<List<AccountTagCrossRef>>

    @Query("SELECT tag_id FROM account_tags WHERE account_id = :accountId")
    suspend fun getTagIdsForAccount(accountId: Long): List<Long>
}

@Dao
interface TrustedImageSenderDao {
    @Query("SELECT * FROM trusted_image_senders ORDER BY created_at DESC")
    fun observeAll(): Flow<List<TrustedImageSenderEntity>>

    @Query("SELECT * FROM trusted_image_senders ORDER BY created_at DESC")
    suspend fun getAll(): List<TrustedImageSenderEntity>

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM trusted_image_senders
            WHERE (match_type = 'SENDER' AND LOWER(pattern) = LOWER(:senderEmail))
               OR (match_type = 'DOMAIN' AND LOWER(pattern) = LOWER(:senderDomain))
        )
        """
    )
    suspend fun isTrusted(senderEmail: String, senderDomain: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entity: TrustedImageSenderEntity): Long

    @Query("DELETE FROM trusted_image_senders WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface TempMailDao {
    @Query("SELECT * FROM temp_mailboxes ORDER BY created_at DESC")
    fun observeMailboxes(): Flow<List<TempMailboxEntity>>

    @Query("SELECT * FROM temp_mailboxes WHERE id = :id LIMIT 1")
    suspend fun getMailboxById(id: Long): TempMailboxEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMailbox(entity: TempMailboxEntity): Long

    @Query("DELETE FROM temp_mailboxes WHERE id = :id")
    suspend fun deleteMailbox(id: Long)

    @Query("UPDATE temp_mailboxes SET last_sync_at = :now WHERE id = :id")
    suspend fun updateMailboxSyncAt(id: Long, now: Long)

    @Query("SELECT * FROM temp_mailboxes WHERE auth_token != ''")
    suspend fun getLegacyPlaintextMailboxes(): List<TempMailboxEntity>

    @Query("UPDATE temp_mailboxes SET encrypted_auth_token = :cipher, auth_token = '' WHERE id = :id")
    suspend fun updateEncryptedAuthToken(id: Long, cipher: ByteArray)

    @Query("SELECT * FROM temp_messages WHERE mailbox_id = :mailboxId ORDER BY received_at DESC, id DESC")
    fun observeMessages(mailboxId: Long): Flow<List<TempMessageEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessageIgnore(entity: TempMessageEntity): Long
}

@Dao
interface MailRuleDao {
    @Query("SELECT * FROM mail_rules ORDER BY created_at DESC")
    fun observeAll(): Flow<List<MailRuleEntity>>

    @Query("SELECT * FROM mail_rules ORDER BY created_at DESC")
    suspend fun getAll(): List<MailRuleEntity>

    @Query("SELECT * FROM mail_rules WHERE enabled = 1 ORDER BY id ASC")
    suspend fun getEnabledRules(): List<MailRuleEntity>

    @Query("SELECT * FROM mail_rules WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): MailRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(rule: MailRuleEntity): Long

    @Update
    suspend fun update(rule: MailRuleEntity)

    @Query("UPDATE mail_rules SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)

    @Query("UPDATE mail_rules SET trigger_count = trigger_count + 1, last_triggered_at = :now WHERE id = :id")
    suspend fun recordTriggered(id: Long, now: Long = System.currentTimeMillis())

    @Query("DELETE FROM mail_rules WHERE id = :id")
    suspend fun deleteById(id: Long)
}
