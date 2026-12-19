package com.zmail.core.storage

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Update
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

@Dao
interface GroupDao {
    @Query(
        """
        SELECT g.id, g.parent_id, g.name, g.sort_order, g.proxy_url, g.default_sync_tier,
               COUNT(a.id) AS account_count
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
}

@Dao
interface AccountDao {
    @Query(
        """
        SELECT a.id, a.group_id, g.name AS group_name, a.email, a.display_name, a.provider_preset,
               a.protocol, a.sync_tier, a.status, a.proxy_url_override, a.unread_count,
               a.last_sync_at, a.last_sync_error, a.rt_expires_at
        FROM accounts a
        INNER JOIN groups g ON g.id = a.group_id
        WHERE (:groupId IS NULL OR a.group_id = :groupId)
          AND (:syncTier IS NULL OR a.sync_tier = :syncTier)
          AND (:status IS NULL OR a.status = :status)
          AND (:tagId IS NULL OR EXISTS (SELECT 1 FROM account_tags at WHERE at.account_id = a.id AND at.tag_id = :tagId))
          AND (:search = '' OR a.email LIKE '%' || :search || '%' OR a.display_name LIKE '%' || :search || '%' OR a.remarks LIKE '%' || :search || '%' OR EXISTS (SELECT 1 FROM account_aliases al WHERE al.account_id = a.id AND al.alias_email LIKE '%' || :search || '%'))
        ORDER BY CASE a.sync_tier WHEN 'P0_PINNED' THEN 0 WHEN 'P1_ACTIVE' THEN 1 ELSE 2 END, a.email ASC
        """
    )
    fun pagingAccounts(
        groupId: Long?,
        syncTier: String?,
        status: String?,
        tagId: Long? = null,
        search: String
    ): PagingSource<Int, AccountListItem>

    @Query("SELECT * FROM accounts ORDER BY id ASC")
    suspend fun getAll(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE sync_tier = :tier AND status = 'ACTIVE' ORDER BY id ASC")
    suspend fun getActiveByTier(tier: String): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE sync_tier = 'P0_PINNED' ORDER BY email ASC")
    fun observePinnedAccounts(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE status = 'ACTIVE' ORDER BY CASE sync_tier WHEN 'P0_PINNED' THEN 0 WHEN 'P1_ACTIVE' THEN 1 ELSE 2 END, email ASC")
    fun observeAllActiveAccounts(): Flow<List<AccountEntity>>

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

    @Query("UPDATE accounts SET access_token_expires_at = :expiresAt, updated_at = :now WHERE id = :accountId")
    suspend fun updateAccessTokenCache(accountId: Long, expiresAt: Long, now: Long = System.currentTimeMillis())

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

    @Update
    suspend fun update(folder: FolderEntity)
}

@Dao
interface MessageDao {
    @Query(
        """
        SELECT m.id, m.account_id, a.email AS account_email, m.folder_id,
               m.from_addr, m.from_name, m.subject, m.preview_text, m.date_utc,
               m.has_attachments, m.is_seen, m.is_starred, m.extracted_otp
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
               m.has_attachments, m.is_seen, m.is_starred, m.extracted_otp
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
               m.has_attachments, m.is_seen, m.is_starred, m.extracted_otp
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
               m.has_attachments, m.is_seen, m.is_starred, m.extracted_otp
        FROM messages m
        INNER JOIN accounts a ON a.id = m.account_id
        INNER JOIN folders f ON f.id = m.folder_id
        WHERE m.is_local_deleted = 0
          AND f.role = 'INBOX'
          AND a.group_id = :groupId
        ORDER BY m.date_utc DESC
        """
    )
    fun pagingGroupInbox(groupId: Long): PagingSource<Int, MessageListItem>

    @Query(
        """
        SELECT m.id, m.account_id, a.email AS account_email, m.folder_id,
               m.from_addr, m.from_name, m.subject, m.preview_text, m.date_utc,
               m.has_attachments, m.is_seen, m.is_starred, m.extracted_otp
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
               m.has_attachments, m.is_seen, m.is_starred, m.extracted_otp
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
                   m.has_attachments, m.is_seen, m.is_starred, m.extracted_otp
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
}

@Dao
interface DraftDao {
    @Query("SELECT * FROM drafts ORDER BY updated_at DESC")
    fun observeAll(): Flow<List<DraftEntity>>

    @Query("SELECT * FROM drafts WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): DraftEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(draft: DraftEntity): Long

    @Query("DELETE FROM drafts WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface OutboxDao {
    @Query(
        """
        SELECT o.id, o.account_id, a.email AS account_email, o.to_summary, o.subject,
               o.channel, o.state, o.retry_count, o.last_error, o.created_at, o.updated_at
        FROM outbox_queue o
        INNER JOIN accounts a ON a.id = o.account_id
        ORDER BY o.created_at DESC
        """
    )
    fun observeAll(): Flow<List<OutboxItemView>>

    @Query("SELECT * FROM outbox_queue WHERE state = 'QUEUED' ORDER BY created_at ASC")
    suspend fun getDueQueued(): List<OutboxQueueEntity>

    @Query("SELECT * FROM outbox_queue WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): OutboxQueueEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: OutboxQueueEntity): Long

    @Query("UPDATE outbox_queue SET state = :state, retry_count = :retryCount, last_error = :lastError, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateState(id: Long, state: String, retryCount: Int, lastError: String?, updatedAt: Long = System.currentTimeMillis())

    @Query("SELECT COUNT(*) FROM outbox_queue WHERE state IN ('QUEUED', 'SENDING')")
    suspend fun countPending(): Int

    @Query("SELECT mime_blob_key FROM outbox_queue WHERE state IN ('QUEUED', 'SENDING', 'UNKNOWN', 'FAILED')")
    suspend fun getActiveBlobKeys(): List<String>

    @Query("UPDATE outbox_queue SET state = 'UNKNOWN', last_error = '应用异常中止，发送状态未知，请确认后再决定是否重发', updated_at = :now WHERE state = 'SENDING'")
    suspend fun recoverStaleSendingToUnknown(now: Long = System.currentTimeMillis()): Int

    @Query("DELETE FROM outbox_queue WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface WritebackDao {
    @Query("SELECT * FROM writeback_queue WHERE execute_after_utc <= :nowUtc ORDER BY execute_after_utc ASC LIMIT 50")
    suspend fun getDue(nowUtc: Long): List<WritebackQueueEntity>

    @Query("SELECT COUNT(*) FROM writeback_queue")
    suspend fun countPending(): Int

    @Query("SELECT COUNT(*) FROM writeback_queue")
    fun observePendingCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: WritebackQueueEntity): Long

    @Query("DELETE FROM writeback_queue WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM writeback_queue WHERE message_id = :messageId AND action = :action")
    suspend fun cancelForMessage(messageId: Long, action: String)

    @Query("UPDATE writeback_queue SET retry_count = retry_count + 1, execute_after_utc = :nextRunUtc WHERE id = :id")
    suspend fun incrementRetry(id: Long, nextRunUtc: Long)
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

    @Query("SELECT * FROM tags ORDER BY name ASC")
    suspend fun getAll(): List<TagEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(tag: TagEntity): Long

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

    @Query("SELECT tag_id FROM account_tags WHERE account_id = :accountId")
    suspend fun getTagIdsForAccount(accountId: Long): List<Long>
}
