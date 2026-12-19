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
    version = 2,
    exportSchema = false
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
        db.execSQL("DELETE FROM messages_fts WHERE message_row_id = ?", arrayOf<Any>(messageId))
        db.execSQL(
            "INSERT INTO messages_fts (message_row_id, search_tokens) VALUES (?, ?)",
            arrayOf<Any>(messageId, searchTokens)
        )
    }

    companion object {
        private const val DB_NAME = "zmail.db"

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

        fun create(context: Context): ZmailDatabase {
            return Room.databaseBuilder(context.applicationContext, ZmailDatabase::class.java, DB_NAME)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .addMigrations(MIGRATION_1_2)
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        super.onCreate(db)
                        db.execSQL(
                            """
                            INSERT OR IGNORE INTO groups (id, parent_id, name, sort_order, default_sync_tier, created_at)
                            VALUES (1, NULL, '默认分组', 0, 'P1_ACTIVE', ${System.currentTimeMillis()})
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE VIRTUAL TABLE IF NOT EXISTS messages_fts USING fts4(
                                message_row_id,
                                search_tokens,
                                notindexed=message_row_id,
                                tokenize=unicode61
                            )
                            """.trimIndent()
                        )
                    }

                    override fun onOpen(db: SupportSQLiteDatabase) {
                        super.onOpen(db)
                        db.execSQL(
                            """
                            CREATE VIRTUAL TABLE IF NOT EXISTS messages_fts USING fts4(
                                message_row_id,
                                search_tokens,
                                notindexed=message_row_id,
                                tokenize=unicode61
                            )
                            """.trimIndent()
                        )
                    }
                })
                .build()
        }
    }
}
