package com.zmail.core.storage

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ZmailDatabaseMigrationTest {
    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        ZmailDatabase::class.java
    )

    private fun openAndSeedHistoricalDatabase(context: Context, dbName: String, version: Int, setup: (SQLiteDatabase) -> Unit) {
        context.deleteDatabase(dbName)
        val db = context.openOrCreateDatabase(dbName, Context.MODE_PRIVATE, null)
        try {
            setup(db)
            db.version = version
        } finally {
            db.close()
        }
    }

    /**
     * Exact v2 table DDL reconstructed from `git show 1935b75` Entities.kt and ZmailDatabase.kt.
     * Note: NOT an official exported Room JSON schema (1.json/2.json never existed in git).
     */
    private fun createV1BaseTablesInferredFromMigration1To2(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE groups (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                parent_id INTEGER,
                name TEXT NOT NULL,
                sort_order INTEGER NOT NULL,
                proxy_url TEXT,
                default_sync_tier TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX index_groups_parent_id ON groups (parent_id)")

        // Inferred v1 accounts table: omits preferred_channel & token_scope_pref (added in MIGRATION_1_2)
        // and omits access_token_expires_at (added in MIGRATION_2_3).
        db.execSQL(
            """
            CREATE TABLE accounts (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                group_id INTEGER NOT NULL DEFAULT 1,
                email TEXT NOT NULL,
                display_name TEXT NOT NULL,
                provider_preset TEXT NOT NULL,
                protocol TEXT NOT NULL,
                sync_tier TEXT NOT NULL,
                status TEXT NOT NULL,
                proxy_url_override TEXT,
                imap_host TEXT NOT NULL,
                imap_port INTEGER NOT NULL,
                imap_use_tls INTEGER NOT NULL,
                smtp_host TEXT NOT NULL,
                smtp_port INTEGER NOT NULL,
                smtp_use_tls INTEGER NOT NULL,
                client_id TEXT,
                remarks TEXT NOT NULL,
                unread_count INTEGER NOT NULL,
                last_sync_at INTEGER,
                last_sync_error TEXT,
                rt_expires_at INTEGER,
                last_refresh_at INTEGER,
                last_rotated_at INTEGER,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                FOREIGN KEY(group_id) REFERENCES groups(id) ON UPDATE NO ACTION ON DELETE SET DEFAULT
            )
            """.trimIndent()
        )
        db.execSQL("CREATE UNIQUE INDEX index_accounts_email ON accounts (email)")
        db.execSQL("CREATE INDEX index_accounts_group_id ON accounts (group_id)")
        db.execSQL("CREATE INDEX index_accounts_sync_tier ON accounts (sync_tier)")
        db.execSQL("CREATE INDEX index_accounts_status ON accounts (status)")

        db.execSQL(
            """
            CREATE TABLE account_secrets (
                account_id INTEGER NOT NULL,
                secret_type TEXT NOT NULL,
                ciphertext_blob BLOB NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY(account_id, secret_type),
                FOREIGN KEY(account_id) REFERENCES accounts(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE account_aliases (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                account_id INTEGER NOT NULL,
                alias_email TEXT NOT NULL,
                FOREIGN KEY(account_id) REFERENCES accounts(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX index_account_aliases_account_id ON account_aliases (account_id)")
        db.execSQL("CREATE INDEX index_account_aliases_alias_email ON account_aliases (alias_email)")

        db.execSQL(
            """
            CREATE TABLE tags (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                name TEXT NOT NULL,
                color_hex TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE UNIQUE INDEX index_tags_name ON tags (name)")

        db.execSQL(
            """
            CREATE TABLE account_tags (
                account_id INTEGER NOT NULL,
                tag_id INTEGER NOT NULL,
                PRIMARY KEY(account_id, tag_id),
                FOREIGN KEY(account_id) REFERENCES accounts(id) ON UPDATE NO ACTION ON DELETE CASCADE,
                FOREIGN KEY(tag_id) REFERENCES tags(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX index_account_tags_tag_id ON account_tags (tag_id)")

        db.execSQL(
            """
            CREATE TABLE folders (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                account_id INTEGER NOT NULL,
                remote_name TEXT NOT NULL,
                display_name TEXT NOT NULL,
                role TEXT NOT NULL,
                uid_validity INTEGER NOT NULL,
                uid_next INTEGER NOT NULL,
                total_count INTEGER NOT NULL,
                unread_count INTEGER NOT NULL,
                last_sync_at INTEGER NOT NULL,
                FOREIGN KEY(account_id) REFERENCES accounts(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE UNIQUE INDEX index_folders_account_id_remote_name ON folders (account_id, remote_name)")
        db.execSQL("CREATE INDEX index_folders_account_id ON folders (account_id)")

        // Inferred v1 messages table: omits remote_id (added in MIGRATION_1_2).
        db.execSQL(
            """
            CREATE TABLE messages (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                account_id INTEGER NOT NULL,
                folder_id INTEGER NOT NULL,
                uid INTEGER NOT NULL,
                uid_validity INTEGER NOT NULL,
                message_id TEXT,
                conversation_id TEXT,
                from_addr TEXT NOT NULL,
                from_name TEXT NOT NULL,
                to_json TEXT NOT NULL,
                cc_json TEXT NOT NULL,
                subject TEXT NOT NULL,
                preview_text TEXT NOT NULL,
                date_utc INTEGER NOT NULL,
                size_bytes INTEGER NOT NULL,
                has_attachments INTEGER NOT NULL,
                is_seen INTEGER NOT NULL,
                is_starred INTEGER NOT NULL,
                is_local_archived INTEGER NOT NULL,
                is_local_deleted INTEGER NOT NULL,
                body_state TEXT NOT NULL,
                body_html_blob TEXT,
                body_plain_blob TEXT,
                extracted_otp TEXT,
                FOREIGN KEY(account_id) REFERENCES accounts(id) ON UPDATE NO ACTION ON DELETE CASCADE,
                FOREIGN KEY(folder_id) REFERENCES folders(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE UNIQUE INDEX index_messages_account_id_folder_id_uid ON messages (account_id, folder_id, uid)")
        db.execSQL("CREATE INDEX index_messages_account_id_folder_id_date_utc ON messages (account_id, folder_id, date_utc)")
        db.execSQL("CREATE INDEX index_messages_folder_id ON messages (folder_id)")
        db.execSQL("CREATE INDEX index_messages_is_local_deleted_is_local_archived_date_utc ON messages (is_local_deleted, is_local_archived, date_utc)")
        db.execSQL("CREATE INDEX index_messages_account_id_conversation_id ON messages (account_id, conversation_id)")

        db.execSQL(
            """
            CREATE TABLE attachments (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                message_id INTEGER NOT NULL,
                part_id TEXT NOT NULL,
                filename TEXT NOT NULL,
                mime_type TEXT NOT NULL,
                size_bytes INTEGER NOT NULL,
                content_id TEXT,
                is_inline INTEGER NOT NULL,
                blob_key TEXT,
                FOREIGN KEY(message_id) REFERENCES messages(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX index_attachments_message_id ON attachments (message_id)")

        db.execSQL(
            """
            CREATE TABLE writeback_queue (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                account_id INTEGER NOT NULL,
                message_id INTEGER NOT NULL,
                action TEXT NOT NULL,
                payload_json TEXT NOT NULL,
                execute_after_utc INTEGER NOT NULL,
                retry_count INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX index_writeback_queue_account_id ON writeback_queue (account_id)")
        db.execSQL("CREATE INDEX index_writeback_queue_execute_after_utc ON writeback_queue (execute_after_utc)")

        // Inferred v1 outbox_queue: omits to_summary, subject, channel, draft_id, updated_at (MIGRATION_1_2)
        // and recipients_json (MIGRATION_2_3).
        db.execSQL(
            """
            CREATE TABLE outbox_queue (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                account_id INTEGER NOT NULL,
                idempotency_key TEXT NOT NULL,
                mime_blob_key TEXT NOT NULL,
                state TEXT NOT NULL,
                retry_count INTEGER NOT NULL,
                last_error TEXT,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX index_outbox_queue_account_id ON outbox_queue (account_id)")
        db.execSQL("CREATE INDEX index_outbox_queue_state ON outbox_queue (state)")

        // Legacy v1/v2 FTS4 schema from commit 1935b75 ZmailDatabase.kt.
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

    private fun seedCommonHistoricalRows(db: SQLiteDatabase, includeV2Columns: Boolean) {
        db.execSQL("INSERT INTO groups (id, parent_id, name, sort_order, default_sync_tier, created_at) VALUES (1, NULL, '默认分组', 0, 'P1_ACTIVE', 100)")
        if (includeV2Columns) {
            db.execSQL(
                """
                INSERT INTO accounts (id, group_id, email, display_name, provider_preset, protocol, sync_tier, status, imap_host, imap_port, imap_use_tls, smtp_host, smtp_port, smtp_use_tls, remarks, unread_count, preferred_channel, token_scope_pref, created_at, updated_at)
                VALUES (1, 1, 'hist@example.invalid', 'Hist', 'custom', 'IMAP_SMTP', 'P0_PINNED', 'ACTIVE', 'imap.example.invalid', 993, 1, 'smtp.example.invalid', 465, 1, 'v2-note', 1, 'GRAPH', 'AUTO', 100, 100)
                """.trimIndent()
            )
        } else {
            db.execSQL(
                """
                INSERT INTO accounts (id, group_id, email, display_name, provider_preset, protocol, sync_tier, status, imap_host, imap_port, imap_use_tls, smtp_host, smtp_port, smtp_use_tls, remarks, unread_count, created_at, updated_at)
                VALUES (1, 1, 'hist@example.invalid', 'Hist', 'custom', 'IMAP_SMTP', 'P0_PINNED', 'ACTIVE', 'imap.example.invalid', 993, 1, 'smtp.example.invalid', 465, 1, 'v1-note', 1, 100, 100)
                """.trimIndent()
            )
        }
        db.execSQL("INSERT INTO account_aliases (account_id, alias_email) VALUES (1, 'dup-hist@example.invalid')")
        db.execSQL("INSERT INTO account_aliases (account_id, alias_email) VALUES (1, 'dup-hist@example.invalid')")
        db.execSQL(
            """
            INSERT INTO folders (id, account_id, remote_name, display_name, role, uid_validity, uid_next, total_count, unread_count, last_sync_at)
            VALUES (1, 1, 'INBOX', '收件箱', 'INBOX', 10, 50, 2, 1, 99999)
            """.trimIndent()
        )
        if (includeV2Columns) {
            db.execSQL(
                """
                INSERT INTO messages (id, account_id, folder_id, uid, uid_validity, from_addr, from_name, to_json, cc_json, subject, preview_text, date_utc, size_bytes, has_attachments, is_seen, is_starred, is_local_archived, is_local_deleted, body_state, remote_id)
                VALUES (10, 1, 1, 101, 10, 'noreply@github.com', 'GitHub 安全中心', '[]', '[]', 'GitHub 登录验证码 654321', '预览', 5000, 100, 0, 0, 1, 0, 0, 'NONE', 'remote-v2-id')
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT INTO outbox_queue (id, account_id, idempotency_key, mime_blob_key, state, retry_count, to_summary, subject, channel, created_at, updated_at)
                VALUES (3, 1, 'idem-v2', 'blob-v2', 'UNKNOWN', 0, 'bob@example.invalid', 'V2 Outbox', 'SMTP', 200, 201)
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT INTO drafts (id, account_id, mode, to_json, cc_json, subject, body_text, attachments_json, revision, updated_at)
                VALUES (8, 1, 'NEW', 'bob@example.invalid', '', 'V2 Draft', 'Draft preserved', '[]', 2, 300)
                """.trimIndent()
            )
        } else {
            db.execSQL(
                """
                INSERT INTO messages (id, account_id, folder_id, uid, uid_validity, from_addr, from_name, to_json, cc_json, subject, preview_text, date_utc, size_bytes, has_attachments, is_seen, is_starred, is_local_archived, is_local_deleted, body_state)
                VALUES (10, 1, 1, 101, 10, 'noreply@github.com', 'GitHub 安全中心', '[]', '[]', 'GitHub 登录验证码 654321', '预览', 5000, 100, 0, 0, 1, 0, 0, 'NONE')
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT INTO outbox_queue (id, account_id, idempotency_key, mime_blob_key, state, retry_count, created_at)
                VALUES (3, 1, 'idem-v1', 'blob-v1', 'UNKNOWN', 0, 200)
                """.trimIndent()
            )
        }
        // Populate legacy FTS row using v1/v2 column layout.
        db.execSQL("INSERT INTO messages_fts (message_row_id, search_tokens) VALUES (10, 'oldtoken')")
    }

    private fun verifyMigratedToCurrentWithRoomAndFts(context: Context, dbName: String, expectedNote: String, expectedChannel: String, expectDraft: Boolean) {
        val roomDb = Room.databaseBuilder(context, ZmailDatabase::class.java, dbName)
            .addMigrations(*ZmailDatabase.migrations())
            .build()
        try {
            // Opening triggers Room's strict runtime schema validation against the current entities.
            val db = roomDb.openHelper.writableDatabase
            assertEquals(SCHEMA_VERSION, db.version)

            db.query("SELECT remarks, preferred_channel FROM accounts WHERE id = 1").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(expectedNote, c.getString(0))
                assertEquals(expectedChannel, c.getString(1))
            }
            db.query("SELECT COUNT(*) FROM account_aliases WHERE alias_email = 'dup-hist@example.invalid'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
            }
            db.query("SELECT last_full_sync_at FROM folders WHERE id = 1").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0L, c.getLong(0))
            }
            db.query("SELECT idempotency_key, recipients_json, next_retry_at FROM outbox_queue WHERE id = 3").use { c ->
                assertTrue(c.moveToFirst())
                assertTrue(c.getString(0).startsWith("idem-"))
                assertEquals("[]", c.getString(1))
                assertEquals(0L, c.getLong(2))
            }
            if (expectDraft) {
                db.query("SELECT subject, body_text FROM drafts WHERE id = 8").use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals("V2 Draft", c.getString(0))
                    assertEquals("Draft preserved", c.getString(1))
                }
            }

            // Verify MIGRATION_2_3 rebuilt FTS4 keyed by docid = messages.id for CJK & ASCII search.
            val cjkQuery = CjkFtsTokenizer.buildFtsQuery("验证码")!!
            db.query("SELECT docid FROM messages_fts WHERE messages_fts MATCH ?", arrayOf(cjkQuery)).use { c ->
                assertTrue("Expected CJK FTS match for $cjkQuery", c.moveToFirst())
                assertEquals(10L, c.getLong(0))
            }
            val asciiQuery = CjkFtsTokenizer.buildFtsQuery("GitHub")!!
            db.query("SELECT docid FROM messages_fts WHERE messages_fts MATCH ?", arrayOf(asciiQuery)).use { c ->
                assertTrue("Expected ASCII FTS match for $asciiQuery", c.moveToFirst())
                assertEquals(10L, c.getLong(0))
            }

            // Verify delete trigger removes row from messages_fts.
            db.execSQL("DELETE FROM messages WHERE id = 10")
            db.query("SELECT COUNT(*) FROM messages_fts WHERE docid = 10").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
        } finally {
            roomDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun migrate1ToCurrentFromInferredBaselinePreservesDataAndRebuildsFts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbName = "zmail-migration-1-to-7-inferred-test"
        openAndSeedHistoricalDatabase(context, dbName, version = 1) { db ->
            createV1BaseTablesInferredFromMigration1To2(db)
            seedCommonHistoricalRows(db, includeV2Columns = false)
        }
        verifyMigratedToCurrentWithRoomAndFts(context, dbName, expectedNote = "v1-note", expectedChannel = "AUTO", expectDraft = false)
    }

    /**
     * Applies the exact Room v2 delta from commit 1935b75 (MIGRATION_1_2) onto the base tables.
     * Matches `git show 1935b75` Entities.kt / ZmailDatabase.kt verbatim.
     */
    private fun applyExactV2DeltaFrom1935b75(db: SQLiteDatabase) {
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

    @Test
    fun migrate2ToCurrentFrom1935b75BaselinePreservesDataAndRebuildsFts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbName = "zmail-migration-2-to-7-1935b75-test"
        openAndSeedHistoricalDatabase(context, dbName, version = 2) { db ->
            createV1BaseTablesInferredFromMigration1To2(db)
            applyExactV2DeltaFrom1935b75(db)
            seedCommonHistoricalRows(db, includeV2Columns = true)
        }
        verifyMigratedToCurrentWithRoomAndFts(context, dbName, expectedNote = "v2-note", expectedChannel = "GRAPH", expectDraft = true)
    }

    @Test
    fun migrate3To7PreservesDataAndValidatesSchemas() {
        val dbName = "zmail-migration-3-to-7-test"
        helper.createDatabase(dbName, 3).apply {
            execSQL("INSERT INTO groups (id, parent_id, name, sort_order, default_sync_tier, created_at) VALUES (1, NULL, '默认分组', 0, 'P1_ACTIVE', 1)")
            execSQL(
                """
                INSERT INTO accounts (id, group_id, email, display_name, provider_preset, protocol, sync_tier, status, imap_host, imap_port, imap_use_tls, smtp_host, smtp_port, smtp_use_tls, remarks, unread_count, preferred_channel, token_scope_pref, created_at, updated_at)
                VALUES (1, 1, 'alice@example.invalid', 'Alice', 'custom', 'IMAP_SMTP', 'P0_PINNED', 'ACTIVE', 'imap.example.invalid', 993, 1, 'smtp.example.invalid', 465, 1, 'note', 2, 'AUTO', 'AUTO', 1, 1)
                """.trimIndent()
            )
            execSQL("INSERT INTO account_aliases (account_id, alias_email) VALUES (1, 'dup@example.invalid')")
            execSQL("INSERT INTO account_aliases (account_id, alias_email) VALUES (1, 'dup@example.invalid')")
            execSQL(
                """
                INSERT INTO folders (id, account_id, remote_name, display_name, role, uid_validity, uid_next, total_count, unread_count, last_sync_at)
                VALUES (1, 1, 'INBOX', '收件箱', 'INBOX', 100, 10, 5, 2, 123456)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO writeback_queue (id, account_id, message_id, action, payload_json, execute_after_utc, retry_count)
                VALUES (1, 1, 99, 'SET_SEEN', 'true', 5000, 1)
                """.trimIndent()
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            dbName,
            7,
            true,
            ZmailDatabase.MIGRATION_3_4,
            ZmailDatabase.MIGRATION_4_5,
            ZmailDatabase.MIGRATION_5_6,
            ZmailDatabase.MIGRATION_6_7
        )

        db.query("SELECT COUNT(*) FROM account_aliases WHERE alias_email = 'dup@example.invalid'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1, c.getInt(0))
        }
        db.query("SELECT last_full_sync_at FROM folders WHERE id = 1").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0L, c.getLong(0))
        }
        db.query("SELECT email, remarks FROM accounts WHERE id = 1").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("alice@example.invalid", c.getString(0))
            assertEquals("note", c.getString(1))
        }
        db.query("SELECT failed, last_error, retry_count FROM writeback_queue WHERE id = 1").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
            assertTrue(c.isNull(1))
            assertEquals(1, c.getInt(2))
        }
        db.query("PRAGMA table_info(temp_mailboxes)").use { c ->
            val columns = mutableSetOf<String>()
            while (c.moveToNext()) columns += c.getString(1)
            assertTrue("encrypted_auth_token" in columns)
        }
        db.close()
    }

    @Test
    fun migrate6To7PreservesExistingDataAndDefaults() {
        val dbName = "zmail-migration-6-to-7-test"
        helper.createDatabase(dbName, 6).apply {
            execSQL("INSERT INTO groups (id, parent_id, name, sort_order, default_sync_tier, created_at) VALUES (1, NULL, '默认分组', 0, 'P1_ACTIVE', 1)")
            execSQL(
                """
                INSERT INTO accounts (id, group_id, email, display_name, provider_preset, protocol, sync_tier, status, imap_host, imap_port, imap_use_tls, smtp_host, smtp_port, smtp_use_tls, remarks, unread_count, preferred_channel, token_scope_pref, created_at, updated_at)
                VALUES (1, 1, 'bob@example.invalid', 'Bob', 'custom', 'IMAP_SMTP', 'P0_PINNED', 'ACTIVE', 'imap.example.invalid', 993, 1, 'smtp.example.invalid', 465, 1, '', 1, 'AUTO', 'AUTO', 1, 1)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO drafts (id, account_id, mode, to_json, cc_json, subject, body_text, attachments_json, revision, updated_at)
                VALUES (10, 1, 'NEW', 'c@example.invalid', '', 'Keep Draft', 'Draft body', '[]', 2, 777)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO temp_mailboxes (id, provider, address, base_url, auth_token, created_at, last_sync_at)
                VALUES (5, 'CLOUDFLARE', 'tmp@example.invalid', 'https://cf.example.invalid', 'legacy-plain-token', 100, 200)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO writeback_queue (id, account_id, message_id, action, payload_json, execute_after_utc, retry_count)
                VALUES (7, 1, 42, 'SET_STARRED', 'true', 9000, 3)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO trusted_image_senders (id, pattern, match_type, created_at)
                VALUES (3, 'example.invalid', 'DOMAIN', 300)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO mail_rules (id, name, enabled, account_id, sender_contains, subject_contains, require_otp_only, action_type, target, trigger_count, created_at)
                VALUES (4, 'OTP Hook', 1, 1, 'noreply', 'code', 1, 'WEBHOOK', 'https://hook.example.invalid', 2, 400)
                """.trimIndent()
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            dbName,
            7,
            true,
            ZmailDatabase.MIGRATION_6_7
        )

        db.query("SELECT subject, body_text FROM drafts WHERE id = 10").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Keep Draft", c.getString(0))
            assertEquals("Draft body", c.getString(1))
        }
        db.query("SELECT auth_token, encrypted_auth_token FROM temp_mailboxes WHERE id = 5").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("legacy-plain-token", c.getString(0))
            assertTrue(c.isNull(1))
        }
        db.query("SELECT failed, last_error, retry_count, action FROM writeback_queue WHERE id = 7").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
            assertNull(if (c.isNull(1)) null else c.getString(1))
            assertEquals(3, c.getInt(2))
            assertEquals("SET_STARRED", c.getString(3))
        }
        db.query("SELECT pattern FROM trusted_image_senders WHERE id = 3").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("example.invalid", c.getString(0))
        }
        db.query("SELECT name, trigger_count FROM mail_rules WHERE id = 4").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("OTP Hook", c.getString(0))
            assertEquals(2, c.getInt(1))
        }
        db.close()
    }

    @Test
    fun migrate7To8PreservesOutboxRowsAndAddsNextRetryAtIndex() {
        val dbName = "zmail-migration-7-to-8-test"
        helper.createDatabase(dbName, 7).apply {
            execSQL("INSERT INTO groups (id, parent_id, name, sort_order, default_sync_tier, created_at) VALUES (1, NULL, '默认分组', 0, 'P1_ACTIVE', 1)")
            execSQL(
                """
                INSERT INTO accounts (id, group_id, email, display_name, provider_preset, protocol, sync_tier, status, imap_host, imap_port, imap_use_tls, smtp_host, smtp_port, smtp_use_tls, remarks, unread_count, preferred_channel, token_scope_pref, created_at, updated_at)
                VALUES (1, 1, 'carol@example.invalid', 'Carol', 'custom', 'IMAP_SMTP', 'P0_PINNED', 'ACTIVE', 'imap.example.invalid', 993, 1, 'smtp.example.invalid', 465, 1, '', 0, 'AUTO', 'AUTO', 1, 1)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO outbox_queue (id, account_id, idempotency_key, mime_blob_key, state, retry_count, last_error, to_summary, recipients_json, subject, channel, draft_id, created_at, updated_at)
                VALUES (9, 1, 'idem-7-to-8', 'blob-9', 'QUEUED', 1, '451 temp', 'sink@example.invalid', '["sink@example.invalid"]', 'Keep Outbox 7->8', 'SMTP', NULL, 500, 600)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO outbox_queue (id, account_id, idempotency_key, mime_blob_key, state, retry_count, last_error, to_summary, recipients_json, subject, channel, draft_id, created_at, updated_at)
                VALUES (10, 1, 'idem-unk-7-to-8', 'blob-10', 'UNKNOWN', 0, '连接提前断开', 'sink@example.invalid', '["sink@example.invalid"]', 'Keep Unknown', 'SMTP', NULL, 700, 800)
                """.trimIndent()
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            dbName,
            8,
            true,
            ZmailDatabase.MIGRATION_7_8
        )

        db.query("SELECT subject, state, retry_count, next_retry_at, last_error FROM outbox_queue WHERE id = 9").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Keep Outbox 7->8", c.getString(0))
            assertEquals("QUEUED", c.getString(1))
            assertEquals(1, c.getInt(2))
            assertEquals(0L, c.getLong(3))
            assertEquals("451 temp", c.getString(4))
        }
        db.query("SELECT subject, state, next_retry_at FROM outbox_queue WHERE id = 10").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Keep Unknown", c.getString(0))
            assertEquals("UNKNOWN", c.getString(1))
            assertEquals(0L, c.getLong(2))
        }
        db.query("PRAGMA index_list(outbox_queue)").use { c ->
            val indexes = mutableSetOf<String>()
            while (c.moveToNext()) indexes += c.getString(1)
            assertTrue("index_outbox_queue_state_next_retry_at" in indexes)
        }
        db.close()
    }

    @Test
    fun migrate9To10AddsUnreadIndexAndPreservesMessagesDraftsAndPendingWork() {
        val dbName = "zmail-migration-9-to-10-test"
        helper.createDatabase(dbName, 9).use { old ->
            old.execSQL("INSERT INTO groups(id, name, sort_order, default_sync_tier, created_at) VALUES (1, 'Local', 0, 'P1_ACTIVE', 1)")
            old.execSQL("""
                INSERT INTO accounts(id, email, display_name, provider_preset, protocol, sync_tier, status, imap_host,
                    imap_port, imap_use_tls, smtp_host, smtp_port, smtp_use_tls, remarks, unread_count, created_at, updated_at)
                VALUES (1, 'local@example.invalid', 'Test', 'custom', 'IMAP_SMTP', 'P1_ACTIVE', 'ACTIVE', 'localhost',
                    993, 1, 'localhost', 465, 1, 'Keep', 1, 1, 1)
            """)
            old.execSQL("""
                INSERT INTO folders(id, account_id, remote_name, display_name, role, uid_validity, uid_next, total_count, unread_count, last_sync_at)
                VALUES (1, 1, 'INBOX', 'Inbox', 'INBOX', 1, 2, 1, 1, 0)
            """)
            old.execSQL("""
                INSERT INTO messages(id, account_id, folder_id, uid, uid_validity, from_addr, from_name, to_json, cc_json,
                    subject, preview_text, date_utc, size_bytes, has_attachments, is_seen, is_starred, is_local_archived, is_local_deleted, body_state)
                VALUES (11, 1, 1, 1, 1, 'sender@example.invalid', '', '[]', '[]', 'Test', '', 1, 0, 0, 0, 1, 0, 0, 'NONE')
            """)
            old.execSQL("""
                INSERT INTO drafts(id, account_id, mode, to_json, cc_json, subject, body_text, attachments_json, revision, updated_at)
                VALUES (2, 1, 'NEW', '[]', '[]', 'Draft', 'Keep this text', '[]', 3, 9)
            """)
            old.execSQL("""
                INSERT INTO outbox_queue(id, account_id, idempotency_key, mime_blob_key, state, retry_count, created_at, next_retry_at)
                VALUES (3, 1, 'unique', 'blob-3', 'QUEUED', 2, 220, 330)
            """)
        }
        helper.runMigrationsAndValidate(dbName, 10, true, ZmailDatabase.MIGRATION_9_10).use { db ->
            db.query("PRAGMA index_info('index_messages_unread_mailbox')").use { cursor ->
                val columns = buildList { while (cursor.moveToNext()) add(cursor.getString(2)) }
                assertEquals(listOf("is_seen", "is_local_deleted", "is_local_archived", "account_id", "folder_id"), columns)
            }
            db.query("""
                SELECT m.subject, m.is_seen, m.is_starred, d.body_text, d.revision, q.state, q.next_retry_at
                FROM messages m JOIN drafts d ON d.account_id = m.account_id
                JOIN outbox_queue q ON q.account_id = m.account_id WHERE m.id = 11
            """).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("Test", c.getString(0))
                assertEquals(0, c.getInt(1))
                assertEquals(1, c.getInt(2))
                assertEquals("Keep this text", c.getString(3))
                assertEquals(3, c.getInt(4))
                assertEquals("QUEUED", c.getString(5))
                assertEquals(330L, c.getLong(6))
            }
        }
    }

    @Test
    fun migrate10To11PreservesDataAndDoesNotFabricateUnknownFields() {
        val dbName = "zmail-migration-10-to-11-test"
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(dbName)
        helper.createDatabase(dbName, 10).use { old ->
            old.execSQL("INSERT INTO groups(id, name, sort_order, default_sync_tier, created_at) VALUES (1, 'Default', 0, 'P1_ACTIVE', 1)")
            // Active Outlook with historical anchor and auto_renew=1
            old.execSQL("""
                INSERT INTO accounts(id, email, display_name, provider_preset, protocol, sync_tier, status, imap_host,
                    imap_port, imap_use_tls, smtp_host, smtp_port, smtp_use_tls, remarks, unread_count,
                    auto_renew, rt_expires_at, last_refresh_at, last_rotated_at, created_at, updated_at)
                VALUES (1, 'healthy@example.invalid', 'Healthy', 'outlook', 'OUTLOOK_GRAPH', 'P0_PINNED', 'ACTIVE', 'outlook.office365.com',
                    993, 1, 'smtp.office365.com', 587, 0, 'keep-me', 2,
                    1, 9000000000, 5000000, 4000000, 1, 1)
            """)
            // Failed Outlook with last_refresh_at set — MUST NOT fabricate last_success_at!
            old.execSQL("""
                INSERT INTO accounts(id, email, display_name, provider_preset, protocol, sync_tier, status, imap_host,
                    imap_port, imap_use_tls, smtp_host, smtp_port, smtp_use_tls, remarks, unread_count,
                    auto_renew, last_refresh_at, last_sync_error, created_at, updated_at)
                VALUES (2, 'failed@example.invalid', 'Failed', 'outlook', 'OUTLOOK_GRAPH', 'P1_ACTIVE', 'ERROR', 'outlook.office365.com',
                    993, 1, 'smtp.office365.com', 587, 0, '', 0,
                    0, 6000000, 'timeout', 1, 1)
            """)
            // AUTH_EXPIRED Outlook — MUST set needs_reauth = 1 while keeping auto_renew preserved
            old.execSQL("""
                INSERT INTO accounts(id, email, display_name, provider_preset, protocol, sync_tier, status, imap_host,
                    imap_port, imap_use_tls, smtp_host, smtp_port, smtp_use_tls, remarks, unread_count,
                    auto_renew, created_at, updated_at)
                VALUES (3, 'expired@example.invalid', 'Expired', 'outlook', 'OUTLOOK_GRAPH', 'P1_ACTIVE', 'AUTH_EXPIRED', 'outlook.office365.com',
                    993, 1, 'smtp.office365.com', 587, 0, '', 0,
                    1, 1, 1)
            """)
            // Non-Outlook IMAP account
            old.execSQL("""
                INSERT INTO accounts(id, email, display_name, provider_preset, protocol, sync_tier, status, imap_host,
                    imap_port, imap_use_tls, smtp_host, smtp_port, smtp_use_tls, remarks, unread_count,
                    auto_renew, created_at, updated_at)
                VALUES (4, 'imap@example.invalid', 'IMAP', 'custom', 'IMAP_SMTP', 'P1_ACTIVE', 'ACTIVE', 'imap.example.invalid',
                    993, 1, 'smtp.example.invalid', 465, 1, '', 0,
                    0, 1, 1)
            """)
            old.execSQL("INSERT INTO account_secrets(account_id, secret_type, ciphertext_blob, updated_at) VALUES (1, 'REFRESH_TOKEN', X'DEADBEEF', 10)")
            old.execSQL("INSERT INTO folders(id, account_id, remote_name, display_name, role, uid_validity, uid_next, total_count, unread_count, last_sync_at) VALUES (1, 1, 'INBOX', 'Inbox', 'INBOX', 1, 2, 1, 1, 0)")
            old.execSQL("INSERT INTO messages(id, account_id, folder_id, uid, uid_validity, from_addr, from_name, to_json, cc_json, subject, preview_text, date_utc, size_bytes, has_attachments, is_seen, is_starred, is_local_archived, is_local_deleted, body_state) VALUES (10, 1, 1, 1, 1, 'a@example.invalid', '', '[]', '[]', 'Hello', '', 1, 0, 0, 0, 0, 0, 0, 'NONE')")
        }

        helper.runMigrationsAndValidate(dbName, 11, true, ZmailDatabase.MIGRATION_10_11).use { db ->
            db.execSQL("PRAGMA foreign_keys=ON")
            db.query("SELECT id, auto_renew, rt_expires_at, last_refresh_at, last_rotated_at, last_attempt_at, last_success_at, next_scheduled_at, consecutive_failures, needs_reauth, remarks FROM accounts ORDER BY id").use { c ->
                assertTrue(c.moveToFirst())
                // Row 1: healthy — last_attempt_at backfilled from last_refresh_at, last_success_at NOT fabricated
                assertEquals(1, c.getInt(1))
                assertEquals(9000000000L, c.getLong(2))
                assertEquals(5000000L, c.getLong(3))
                assertEquals(4000000L, c.getLong(4))
                assertEquals(5000000L, c.getLong(5)) // last_attempt_at backfilled from known last_refresh_at
                assertTrue(c.isNull(6)) // last_success_at NOT fabricated!
                assertTrue(c.isNull(7)) // next_scheduled_at NOT fabricated!
                assertEquals(0, c.getInt(8))
                assertEquals(0, c.getInt(9))
                assertEquals("keep-me", c.getString(10))

                assertTrue(c.moveToNext())
                // Row 2: failed — last_attempt_at backfilled, last_success_at MUST remain NULL
                assertEquals(0, c.getInt(1))
                assertEquals(6000000L, c.getLong(5))
                assertTrue(c.isNull(6)) // MUST remain NULL!
                assertEquals(0, c.getInt(9))

                assertTrue(c.moveToNext())
                // Row 3: AUTH_EXPIRED — no last_refresh_at so last_attempt_at stays NULL
                assertEquals(1, c.getInt(1)) // auto_renew choice preserved
                assertTrue(c.isNull(5))
                assertTrue(c.isNull(6))
                assertEquals(1, c.getInt(9)) // needs_reauth marked true

                assertTrue(c.moveToNext())
                // Row 4: IMAP
                assertEquals(0, c.getInt(1))
                assertEquals(0, c.getInt(9))
            }

            // Encrypted secret & message preserved
            db.query("SELECT COUNT(*) FROM account_secrets WHERE account_id = 1 AND secret_type = 'REFRESH_TOKEN'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
            }
            db.query("SELECT subject FROM messages WHERE id = 10").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("Hello", c.getString(0))
            }

            // Verify FK cascade cleanup on account deletion
            db.execSQL("INSERT INTO token_refresh_history(account_id, timestamp_ms, source, trigger_type, channel, outcome, rotated, duration_ms, summary) VALUES (1, 1000, 'TOKEN_MANAGER', 'MANUAL_SINGLE', 'GRAPH', 'ROTATED', 1, 50, 'ok')")
            db.execSQL("INSERT INTO token_batch_jobs(id, job_key, mode, trigger_type, status, total_count, completed_count, rotated_count, valid_unrotated_count, failed_count, skipped_count, needs_auth_count, created_at, updated_at) VALUES (1, 'ALL', 'ALL', 'MANUAL_ALL', 'COMPLETED', 1, 1, 1, 0, 0, 0, 0, 1000, 1000)")
            db.execSQL("INSERT INTO token_batch_job_items(job_id, account_id, position, state, outcome, updated_at) VALUES (1, 1, 0, 'DONE', 'ROTATED', 1000)")
            db.execSQL("DELETE FROM accounts WHERE id = 1")
            db.query("SELECT COUNT(*) FROM token_refresh_history WHERE account_id = 1").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
            db.query("SELECT COUNT(*) FROM token_batch_job_items WHERE account_id = 1").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
        }
        context.deleteDatabase(dbName)
    }

    @Test
    fun migrate1ToCurrentFullChainPreservesLegacyDataAndValidatesSchema() {
        val dbName = "zmail-migration-1-to-8-test"
        openAndSeedHistoricalDatabase(InstrumentationRegistry.getInstrumentation().targetContext, dbName, 1) { db ->
            createV1BaseTablesInferredFromMigration1To2(db)
            db.execSQL("INSERT INTO groups (id, parent_id, name, sort_order, default_sync_tier, created_at) VALUES (1, NULL, '默认分组', 0, 'P1_ACTIVE', 1)")
            db.execSQL(
                """
                INSERT INTO accounts (id, group_id, email, display_name, provider_preset, protocol, sync_tier, status, imap_host, imap_port, imap_use_tls, smtp_host, smtp_port, smtp_use_tls, remarks, unread_count, created_at, updated_at)
                VALUES (1, 1, 'v1chain@example.invalid', 'V1Chain', 'custom', 'IMAP_SMTP', 'P0_PINNED', 'ACTIVE', 'imap.example.invalid', 993, 1, 'smtp.example.invalid', 465, 1, 'legacy', 0, 1, 1)
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT INTO outbox_queue (id, account_id, idempotency_key, mime_blob_key, state, retry_count, created_at)
                VALUES (1, 1, 'v1-outbox', 'v1-blob', 'UNKNOWN', 0, 100)
                """.trimIndent()
            )
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val roomDb = Room.databaseBuilder(context, ZmailDatabase::class.java, dbName)
            .addMigrations(*ZmailDatabase.migrations())
            .build()
        try {
            val db = roomDb.openHelper.writableDatabase
            assertEquals(SCHEMA_VERSION, db.version)
            db.query("SELECT email, remarks FROM accounts WHERE id = 1").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("v1chain@example.invalid", c.getString(0))
                assertEquals("legacy", c.getString(1))
            }
            db.query("SELECT state, next_retry_at FROM outbox_queue WHERE id = 1").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("UNKNOWN", c.getString(0))
                assertEquals(0L, c.getLong(1))
            }
        } finally {
            roomDb.close()
            context.deleteDatabase(dbName)
        }
    }
}
