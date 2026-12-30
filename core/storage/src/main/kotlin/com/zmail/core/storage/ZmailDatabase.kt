package com.zmail.core.storage

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal const val SCHEMA_VERSION = 11

@Database(
    entities = [
        GroupEntity::class,
        AccountEntity::class,
        AccountSecretEntity::class,
        AccountAliasEntity::class,
        TagEntity::class,
        AccountTagCrossRef::class,
        FolderEntity::class,
        MessageEntity::class,
        AttachmentEntity::class,
        DraftEntity::class,
        WritebackQueueEntity::class,
        OutboxQueueEntity::class,
        TrustedImageSenderEntity::class,
        TempMailboxEntity::class,
        TempMessageEntity::class,
        MailRuleEntity::class,
        TokenRefreshHistoryEntity::class,
        TokenBatchJobEntity::class,
        TokenBatchJobItemEntity::class
    ],
    version = SCHEMA_VERSION,
    exportSchema = true
)
abstract class ZmailDatabase : RoomDatabase() {
    abstract fun groupDao(): GroupDao
    abstract fun accountDao(): AccountDao
    abstract fun accountSecretDao(): AccountSecretDao
    abstract fun folderDao(): FolderDao
    abstract fun messageDao(): MessageDao
    abstract fun attachmentDao(): AttachmentDao
    abstract fun draftDao(): DraftDao
    abstract fun outboxDao(): OutboxDao
    abstract fun writebackDao(): WritebackDao
    abstract fun aliasDao(): AliasDao
    abstract fun tagDao(): TagDao
    abstract fun trustedImageSenderDao(): TrustedImageSenderDao
    abstract fun tempMailDao(): TempMailDao
    abstract fun mailRuleDao(): MailRuleDao
    abstract fun tokenRefreshHistoryDao(): TokenRefreshHistoryDao
    abstract fun tokenBatchJobDao(): TokenBatchJobDao

    fun upsertMessageFts(messageId: Long, searchTokens: String) {
        val db = openHelper.writableDatabase
        db.execSQL(
            "INSERT OR REPLACE INTO messages_fts (docid, search_tokens) VALUES (?, ?)",
            arrayOf<Any>(messageId, searchTokens)
        )
    }

    /** Older versions may have indexed an entire body even after discarding the cache keys. */
    fun reindexHeaders(headers: List<MessageSearchHeader>) {
        openHelper.writableDatabase.compileStatement(
            "INSERT OR REPLACE INTO messages_fts (docid, search_tokens) VALUES (?, ?)"
        ).use { statement ->
            for (header in headers) {
                val tokens = CjkFtsTokenizer.tokenizeForIndex(
                    header.subject, header.fromName, header.fromAddr, header.preview
                )
                if (tokens == header.indexedTokens) continue
                statement.bindLong(1, header.id)
                statement.bindString(2, tokens)
                statement.executeInsert()
            }
        }
    }

    companion object {
        private const val DB_NAME = "zmail.db"

        private fun ensureFtsSchema(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS messages_fts USING fts4(
                    search_tokens,
                    tokenize=unicode61
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TRIGGER IF NOT EXISTS trg_messages_fts_delete
                AFTER DELETE ON messages
                BEGIN
                    DELETE FROM messages_fts WHERE docid = OLD.id;
                END
                """.trimIndent()
            )
        }

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE accounts ADD COLUMN preferred_channel TEXT NOT NULL DEFAULT 'AUTO'")
                db.execSQL("ALTER TABLE accounts ADD COLUMN token_scope_pref TEXT NOT NULL DEFAULT 'AUTO'")
                db.execSQL("ALTER TABLE messages ADD COLUMN remote_id TEXT")
                db.execSQL("ALTER TABLE outbox_queue ADD COLUMN to_summary TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE outbox_queue ADD COLUMN subject TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE outbox_queue ADD COLUMN channel TEXT NOT NULL DEFAULT 'SMTP'")
                db.execSQL("ALTER TABLE outbox_queue ADD COLUMN draft_id INTEGER")
                db.execSQL("ALTER TABLE outbox_queue ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS drafts (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        account_id INTEGER NOT NULL,
                        reply_to_message_id INTEGER,
                        mode TEXT NOT NULL,
                        to_json TEXT NOT NULL,
                        cc_json TEXT NOT NULL,
                        subject TEXT NOT NULL,
                        body_text TEXT NOT NULL,
                        attachments_json TEXT NOT NULL,
                        revision INTEGER NOT NULL,
                        updated_at INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_drafts_account_id ON drafts (account_id)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE accounts ADD COLUMN access_token_expires_at INTEGER")
                db.execSQL("ALTER TABLE folders ADD COLUMN delta_link TEXT")
                db.execSQL("ALTER TABLE outbox_queue ADD COLUMN recipients_json TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_accounts_protocol_status_rt_expires_at ON accounts (protocol, status, rt_expires_at)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_accounts_sync_tier_status ON accounts (sync_tier, status)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_folders_account_id_role ON folders (account_id, role)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_messages_account_id_is_starred_date_utc ON messages (account_id, is_starred, date_utc)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_messages_body_state ON messages (body_state)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_writeback_queue_message_id_action ON writeback_queue (message_id, action)")

                // Rebuild FTS4 table keyed by native docid = messages.id for O(log N) deletes & joins
                db.execSQL("DROP TABLE IF EXISTS messages_fts")
                ensureFtsSchema(db)
                try {
                    db.query("SELECT id, subject, from_name, from_addr FROM messages").use { c ->
                        while (c.moveToNext()) {
                            val id = c.getLong(0)
                            val tokens = CjkFtsTokenizer.tokenizeForIndex(
                                c.getString(1).orEmpty(),
                                c.getString(2).orEmpty(),
                                c.getString(3).orEmpty()
                            )
                            db.execSQL(
                                "INSERT INTO messages_fts (docid, search_tokens) VALUES (?, ?)",
                                arrayOf<Any>(id, tokens)
                            )
                        }
                    }
                } catch (e: Exception) {
                    android.util.Log.w("ZmailDatabase", "MIGRATION_2_3 FTS4 rebuild failed; search index may require re-sync", e)
                }
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    DELETE FROM account_aliases
                    WHERE id NOT IN (
                        SELECT MIN(id) FROM account_aliases GROUP BY account_id, alias_email
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_account_aliases_account_id_alias_email ON account_aliases (account_id, alias_email)"
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Existing timestamps may be STATUS checks. Force one full refresh after upgrade.
                db.execSQL("ALTER TABLE folders ADD COLUMN last_full_sync_at INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS trusted_image_senders (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        pattern TEXT NOT NULL,
                        match_type TEXT NOT NULL,
                        created_at INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_trusted_image_senders_pattern ON trusted_image_senders (pattern)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS temp_mailboxes (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        provider TEXT NOT NULL,
                        address TEXT NOT NULL,
                        base_url TEXT NOT NULL,
                        auth_token TEXT NOT NULL,
                        created_at INTEGER NOT NULL,
                        last_sync_at INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_temp_mailboxes_address ON temp_mailboxes (address)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS temp_messages (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        mailbox_id INTEGER NOT NULL,
                        remote_id TEXT NOT NULL,
                        from_addr TEXT NOT NULL,
                        subject TEXT NOT NULL,
                        body_html TEXT NOT NULL,
                        body_text TEXT NOT NULL,
                        extracted_otp TEXT,
                        received_at INTEGER NOT NULL,
                        FOREIGN KEY(mailbox_id) REFERENCES temp_mailboxes(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_temp_messages_mailbox_id_remote_id ON temp_messages (mailbox_id, remote_id)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_temp_messages_mailbox_id_received_at ON temp_messages (mailbox_id, received_at)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS mail_rules (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT NOT NULL,
                        enabled INTEGER NOT NULL,
                        account_id INTEGER,
                        sender_contains TEXT NOT NULL,
                        subject_contains TEXT NOT NULL,
                        require_otp_only INTEGER NOT NULL,
                        action_type TEXT NOT NULL,
                        target TEXT NOT NULL,
                        encrypted_secret BLOB,
                        trigger_count INTEGER NOT NULL,
                        last_triggered_at INTEGER,
                        created_at INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_mail_rules_enabled ON mail_rules (enabled)")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE writeback_queue ADD COLUMN failed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE writeback_queue ADD COLUMN last_error TEXT")
                db.execSQL("ALTER TABLE temp_mailboxes ADD COLUMN encrypted_auth_token BLOB")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE outbox_queue ADD COLUMN next_retry_at INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_outbox_queue_state_next_retry_at ON outbox_queue (state, next_retry_at)")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE accounts ADD COLUMN sort_order INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE accounts ADD COLUMN mail_alerts INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE accounts ADD COLUMN auto_renew INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE accounts ADD COLUMN scope_mode TEXT NOT NULL DEFAULT 'AUTO'")
                db.execSQL("ALTER TABLE accounts ADD COLUMN last_scope_mode TEXT NOT NULL DEFAULT 'FULL'")
                db.execSQL("ALTER TABLE outbox_queue ADD COLUMN forward_rule TEXT")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_messages_unread_mailbox " +
                        "ON messages (is_seen, is_local_deleted, is_local_archived, account_id, folder_id)"
                )
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Non-destructive additions. Backfill known last_refresh_at into last_attempt_at only;
                // never infer last_success_at because v10 wrote last_refresh_at on failures too.
                db.execSQL("ALTER TABLE accounts ADD COLUMN last_attempt_at INTEGER")
                db.execSQL("ALTER TABLE accounts ADD COLUMN last_success_at INTEGER")
                db.execSQL("ALTER TABLE accounts ADD COLUMN next_scheduled_at INTEGER")
                db.execSQL("ALTER TABLE accounts ADD COLUMN consecutive_failures INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE accounts ADD COLUMN next_retry_at INTEGER")
                db.execSQL("ALTER TABLE accounts ADD COLUMN last_refresh_outcome TEXT")
                db.execSQL("ALTER TABLE accounts ADD COLUMN needs_reauth INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "UPDATE accounts SET last_attempt_at = last_refresh_at WHERE last_refresh_at IS NOT NULL"
                )
                db.execSQL(
                    "UPDATE accounts SET needs_reauth = 1 WHERE protocol = 'OUTLOOK_GRAPH' AND status = 'AUTH_EXPIRED'"
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS token_refresh_history (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        account_id INTEGER NOT NULL,
                        timestamp_ms INTEGER NOT NULL,
                        source TEXT NOT NULL,
                        trigger_type TEXT NOT NULL,
                        channel TEXT NOT NULL,
                        outcome TEXT NOT NULL,
                        rotated INTEGER NOT NULL,
                        http_status INTEGER,
                        retry_after_ms INTEGER,
                        duration_ms INTEGER NOT NULL,
                        summary TEXT NOT NULL,
                        FOREIGN KEY(account_id) REFERENCES accounts(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_token_refresh_history_account_id ON token_refresh_history (account_id)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_token_refresh_history_timestamp_ms ON token_refresh_history (timestamp_ms)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_token_refresh_history_outcome_timestamp_ms ON token_refresh_history (outcome, timestamp_ms)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS token_batch_jobs (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        job_key TEXT NOT NULL,
                        active_key TEXT,
                        run_epoch INTEGER NOT NULL DEFAULT 0,
                        mode TEXT NOT NULL,
                        trigger_type TEXT NOT NULL,
                        status TEXT NOT NULL,
                        total_count INTEGER NOT NULL,
                        completed_count INTEGER NOT NULL,
                        rotated_count INTEGER NOT NULL,
                        valid_unrotated_count INTEGER NOT NULL,
                        failed_count INTEGER NOT NULL,
                        skipped_count INTEGER NOT NULL,
                        needs_auth_count INTEGER NOT NULL,
                        last_email TEXT,
                        created_at INTEGER NOT NULL,
                        updated_at INTEGER NOT NULL,
                        finished_at INTEGER
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_token_batch_jobs_active_key ON token_batch_jobs (active_key)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_token_batch_jobs_job_key ON token_batch_jobs (job_key)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_token_batch_jobs_status ON token_batch_jobs (status)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_token_batch_jobs_created_at ON token_batch_jobs (created_at)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS token_batch_job_items (
                        job_id INTEGER NOT NULL,
                        account_id INTEGER NOT NULL,
                        position INTEGER NOT NULL,
                        state TEXT NOT NULL,
                        outcome TEXT,
                        updated_at INTEGER NOT NULL,
                        PRIMARY KEY(job_id, account_id),
                        FOREIGN KEY(job_id) REFERENCES token_batch_jobs(id) ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(account_id) REFERENCES accounts(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_token_batch_job_items_job_id_state_position ON token_batch_job_items (job_id, state, position)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_token_batch_job_items_account_id ON token_batch_job_items (account_id)")
            }
        }

        internal fun migrations(): Array<Migration> = arrayOf(
            MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6,
            MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11
        )

        fun create(context: Context): ZmailDatabase {
            return Room.databaseBuilder(context.applicationContext, ZmailDatabase::class.java, DB_NAME)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .addMigrations(*migrations())
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        super.onCreate(db)
                        db.execSQL(
                            """
                            INSERT OR IGNORE INTO groups (id, parent_id, name, sort_order, default_sync_tier, created_at)
                            VALUES (1, NULL, '默认分组', 0, 'P1_ACTIVE', ${System.currentTimeMillis()})
                            """.trimIndent()
                        )
                        ensureFtsSchema(db)
                    }

                    override fun onOpen(db: SupportSQLiteDatabase) {
                        super.onOpen(db)
                        ensureFtsSchema(db)
                    }
                })
                .build()
        }
    }
}
