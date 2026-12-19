package com.zmail.core.storage

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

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
        OutboxQueueEntity::class
    ],
    version = 5,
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

    fun upsertMessageFts(messageId: Long, searchTokens: String) {
        val db = openHelper.writableDatabase
        db.execSQL("DELETE FROM messages_fts WHERE docid = ?", arrayOf<Any>(messageId))
        db.execSQL(
            "INSERT INTO messages_fts (docid, search_tokens) VALUES (?, ?)",
            arrayOf<Any>(messageId, searchTokens)
        )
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
                runCatching {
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

        fun create(context: Context): ZmailDatabase {
            return Room.databaseBuilder(context.applicationContext, ZmailDatabase::class.java, DB_NAME)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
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
