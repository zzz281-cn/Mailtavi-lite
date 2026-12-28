package com.zmail.core.sync

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zmail.core.backup.BackupCrypto
import com.zmail.core.backup.WebDavClient
import com.zmail.core.model.MailProtocol
import com.zmail.core.model.SecretType
import com.zmail.core.security.CredentialVault
import com.zmail.core.storage.AccountAliasEntity
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.AccountTagCrossRef
import com.zmail.core.storage.AppLockPinHasher
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.DraftEntity
import com.zmail.core.storage.GroupEntity
import com.zmail.core.storage.MailRuleEntity
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.TagEntity
import com.zmail.core.storage.TempMailboxEntity
import com.zmail.core.storage.TrustedImageSenderEntity
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@RunWith(AndroidJUnit4::class)
class BackupCoordinatorInstrumentedTest {
    private class AadCheckingTestVault : CredentialVault {
        override fun encrypt(plain: ByteArray, associatedData: ByteArray): ByteArray {
            val tag = associatedData.fold(0x5A) { acc, b -> (acc xor b.toInt()) and 0xFF }.toByte()
            return byteArrayOf(tag) + plain.map { (it.toInt() xor tag.toInt()).toByte() }.toByteArray()
        }

        override fun decrypt(cipher: ByteArray, associatedData: ByteArray): ByteArray {
            require(cipher.isNotEmpty()) { "Empty cipher" }
            val expectedTag = associatedData.fold(0x5A) { acc, b -> (acc xor b.toInt()) and 0xFF }.toByte()
            require(cipher[0] == expectedTag) { "AAD mismatch" }
            return cipher.copyOfRange(1, cipher.size)
                .map { (it.toInt() xor expectedTag.toInt()).toByte() }
                .toByteArray()
        }
    }

    private fun createInMemoryDb(context: Context): ZmailDatabase {
        return Room.inMemoryDatabaseBuilder(context, ZmailDatabase::class.java)
            .addCallback(object : androidx.room.RoomDatabase.Callback() {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    super.onCreate(db)
                    db.execSQL(
                        "INSERT OR IGNORE INTO groups (id, parent_id, name, sort_order, default_sync_tier, created_at) VALUES (1, NULL, '默认分组', 0, 'P1_ACTIVE', 1)"
                    )
                }
            })
            .build()
    }

    @Test
    fun protectedTextExportRequiresCurrentPinEvenWithoutUiState() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = createInMemoryDb(context)
        val prefs = AppPreferences(context)
        val before = prefs.snapshot()
        try {
            val vault = AadCheckingTestVault()
            val coordinator = BackupCoordinator(db, SecretRepository(db.accountSecretDao(), vault),
                vault, WebDavClient(), prefs)
            val (hash, salt) = AppLockPinHasher.hashPin("1234")
            prefs.setAppLockPin(hash, salt, 4)
            prefs.setAppLock(true, 0)
            val missing = runCatching { coordinator.exportAccountsAsText(emptyList(), true) }
            val invalid = runCatching { coordinator.exportAccountsAsTextDetailed(emptyList(), true, "0000") }
            assertTrue(missing.exceptionOrNull() is SecurityException)
            assertTrue(invalid.exceptionOrNull() is SecurityException)
            assertEquals("", coordinator.exportAccountsAsTextDetailed(emptyList(), true, "1234").text)
            assertEquals("", coordinator.exportAccountsAsText(emptyList(), false))
            prefs.setAppLockPin("", "", 0)
            assertTrue(runCatching { coordinator.exportAccountsAsTextDetailed(emptyList(), true, "1234") }
                .exceptionOrNull() is SecurityException)
        } finally {
            prefs.setAppLockPin(before.appLockPinHash, before.appLockPinSalt, before.appLockPinLength)
            prefs.setAppLock(before.appLockEnabled, before.appLockTimeoutSec)
            db.close()
        }
    }

    @Test
    fun backupCoordinatorRoundTripV2AndIdempotentRestoreAndLegacyV1() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val vault = AadCheckingTestVault()
        val prefs = AppPreferences(context)
        val sourceDb = createInMemoryDb(context)
        val targetDb = createInMemoryDb(context)

        try {
            val sourceSecrets = SecretRepository(sourceDb.accountSecretDao(), vault)
            val sourceCoord = BackupCoordinator(sourceDb, sourceSecrets, vault, WebDavClient(), prefs)

            val parentGid = sourceDb.groupDao().insert(GroupEntity(name = "工作", sortOrder = 1))
            val childGid = sourceDb.groupDao().insert(GroupEntity(parentId = parentGid, name = "项目A", sortOrder = 2))
            val tagId = sourceDb.tagDao().insertIgnore(TagEntity(name = "重要", colorHex = "#FF0000"))

            val customId = sourceDb.accountDao().insertIgnore(
                AccountEntity(
                    groupId = childGid,
                    email = "alice@example.invalid",
                    displayName = "Alice",
                    providerPreset = "custom",
                    protocol = MailProtocol.IMAP_SMTP.name,
                    imapHost = "imap.example.invalid",
                    imapPort = 21143,
                    smtpHost = "smtp.example.invalid",
                    smtpPort = 21025,
                    remarks = "test remark"
                )
            )
            sourceSecrets.putSecret(customId, SecretType.PASSWORD, "demo-pass-1")
            sourceDb.aliasDao().insertIgnore(AccountAliasEntity(accountId = customId, aliasEmail = "alias1@example.invalid"))
            sourceDb.tagDao().addAccountTag(AccountTagCrossRef(customId, tagId))

            val outlookNoRtId = sourceDb.accountDao().insertIgnore(
                AccountEntity(
                    groupId = 1L,
                    email = "no-rt@outlook.invalid",
                    displayName = "NoRT",
                    providerPreset = "outlook",
                    protocol = MailProtocol.OUTLOOK_GRAPH.name,
                    imapHost = "outlook.office365.com",
                    smtpHost = "smtp.office365.com",
                    clientId = "cid-demo"
                )
            )
            sourceSecrets.putSecret(outlookNoRtId, SecretType.PASSWORD, "pw-no-rt")

            val badDelimId = sourceDb.accountDao().insertIgnore(
                AccountEntity(
                    groupId = 1L,
                    email = "delim@example.invalid",
                    displayName = "Delim",
                    providerPreset = "custom",
                    protocol = MailProtocol.IMAP_SMTP.name,
                    imapHost = "imap.example.invalid",
                    smtpHost = "smtp.example.invalid"
                )
            )
            sourceSecrets.putSecret(badDelimId, SecretType.PASSWORD, "bad----secret")

            sourceDb.trustedImageSenderDao().insertIgnore(
                TrustedImageSenderEntity(pattern = "trusted.example.invalid", matchType = "DOMAIN")
            )
            sourceDb.mailRuleDao().insert(
                MailRuleEntity(
                    name = "OTP Webhook",
                    enabled = true,
                    accountId = customId,
                    requireOtpOnly = true,
                    actionType = "WEBHOOK",
                    target = "https://hook.example.invalid/otp",
                    encryptedSecret = vault.encryptString("rule-secret-demo", "zmail_mail_rule_secret_v1")
                )
            )
            sourceDb.draftDao().upsert(
                DraftEntity(
                    accountId = customId,
                    toJson = "bob@example.invalid",
                    subject = "Draft Title",
                    bodyText = "Draft Body Text",
                    attachmentsJson = """[{"name":"big.bin","blobKey":"draft_att_ignored"}]""",
                    updatedAt = 123456L
                )
            )

            // Verify detailed text export skips delimiter collision & Outlook missing RT.
            val textExport = sourceCoord.exportAccountsAsTextDetailed(
                listOf(customId, outlookNoRtId, badDelimId),
                includeSecrets = true
            )
            assertTrue(textExport.text.contains("alice@example.invalid----demo-pass-1----imap.example.invalid----21143----smtp.example.invalid----21025"))
            assertEquals(2, textExport.skipped.size)

            // Export encrypted ZMBK v2 backup.
            val backupBytes = sourceCoord.exportEncryptedBackup("backup-pass-123", includeSecrets = true)
            assertEquals(0x02.toByte(), backupBytes[4])

            // Restore into fresh target DB.
            val targetSecrets = SecretRepository(targetDb.accountSecretDao(), vault)
            val targetCoord = BackupCoordinator(targetDb, targetSecrets, vault, WebDavClient(), prefs)
            val first = targetCoord.restoreEncryptedBackup(backupBytes, "backup-pass-123")
            assertEquals(2, first.groupsRestored)
            assertEquals(1, first.tagsRestored)
            assertEquals(3, first.accountsRestored)
            assertEquals(1, first.aliasesRestored)
            assertEquals(1, first.trustedSendersRestored)
            assertEquals(1, first.rulesRestored)
            assertEquals(1, first.draftsRestored)
            assertEquals(0, first.skippedDuplicates)

            val restoredAlice = targetDb.accountDao().getByEmail("alice@example.invalid")
            assertNotNull(restoredAlice)
            assertEquals("demo-pass-1", targetSecrets.getSecret(restoredAlice!!.id, SecretType.PASSWORD))
            val restoredParent = targetDb.groupDao().getAll().first { it.name == "工作" }
            val restoredChild = targetDb.groupDao().getAll().first { it.name == "项目A" }
            assertEquals(restoredParent.id, restoredChild.parentId)
            assertEquals(restoredChild.id, restoredAlice.groupId)

            val restoredRule = targetDb.mailRuleDao().getAll().single()
            assertEquals(restoredAlice.id, restoredRule.accountId)
            assertEquals(
                "rule-secret-demo",
                vault.decryptString(restoredRule.encryptedSecret!!, "zmail_mail_rule_secret_v1")
            )

            // Text-only draft must strip attachment blob references.
            val restoredDraft = targetDb.draftDao().getAll().single()
            assertEquals("Draft Title", restoredDraft.subject)
            assertEquals("Draft Body Text", restoredDraft.bodyText)
            assertEquals("[]", restoredDraft.attachmentsJson)

            // Second restore must be idempotent.
            val second = targetCoord.restoreEncryptedBackup(backupBytes, "backup-pass-123")
            assertEquals(0, second.accountsRestored)
            assertEquals(3, second.skippedDuplicates)
            assertEquals(0, second.trustedSendersRestored)
            assertEquals(0, second.rulesRestored)
            assertEquals(0, second.draftsRestored)

            // Legacy ZMBK v1 backup still restores cleanly into v7 DB.
            val v1Bytes = buildLegacyV1Backup(
                """{"version":1,"groups":[{"oldId":1,"name":"默认分组"}],"tags":[],"accounts":[{"email":"v1@example.invalid","displayName":"V1","oldGroupId":1,"providerPreset":"custom","protocol":"IMAP_SMTP","syncTier":"P1_ACTIVE","status":"ACTIVE","imapHost":"imap.v1.invalid","smtpHost":"smtp.v1.invalid"}]}""",
                "v1-pass-123"
            )
            val v1Summary = targetCoord.restoreEncryptedBackup(v1Bytes, "v1-pass-123")
            assertEquals(1, v1Summary.accountsRestored)
            assertNotNull(targetDb.accountDao().getByEmail("v1@example.invalid"))
        } finally {
            sourceDb.close()
            targetDb.close()
        }
    }

    @Test
    fun backupPreservesMailboxPreferencesAndRuleScopeWithAndWithoutSecrets() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val vault = AadCheckingTestVault()
        val prefs = AppPreferences(context)
        val source = createInMemoryDb(context)
        val secrets = SecretRepository(source.accountSecretDao(), vault)
        val coordinator = BackupCoordinator(source, secrets, vault, WebDavClient(), prefs)
        try {
            val id = source.accountDao().insertIgnore(AccountEntity(
                email = "demo@example.invalid", displayName = "Demo", providerPreset = "outlook",
                protocol = "OUTLOOK_GRAPH", imapHost = "mail.example.invalid", mailAlerts = false,
                sortOrder = 27, autoRenew = true, scopeMode = "READ", lastScopeMode = "READ", tokenScopePref = "GRAPH"
            ))
            secrets.putSecret(id, SecretType.REFRESH_TOKEN, "fixture")
            val rule = MailRuleEntity(name = "test", actionType = "WEBHOOK", target = "https://example.invalid",
                accountId = id, encryptedSecret = vault.encryptString("demo", "zmail_mail_rule_secret_v1"))
            source.mailRuleDao().insert(rule)
            source.mailRuleDao().insert(rule.copy(subjectContains = "different"))
            source.mailRuleDao().insert(rule.copy(name = "orphan", accountId = 999))
            for (body in listOf("one", "two")) {
                source.draftDao().upsert(DraftEntity(accountId = id, subject = "duplicate", updatedAt = 200L, bodyText = body))
            }
            for (include in listOf(false, true)) {
                val bytes = coordinator.exportEncryptedBackup("fixture-test", include)
                val target = createInMemoryDb(context)
                try {
                    val restored = BackupCoordinator(target, SecretRepository(target.accountSecretDao(), vault), vault, WebDavClient(), prefs)
                    val summary = restored.restoreEncryptedBackup(bytes, "fixture-test")
                    assertEquals(2, summary.rulesRestored)
                    assertEquals(2, summary.draftsRestored)
                    val acc = target.accountDao().getAll().single()
                    assertEquals(27, acc.sortOrder)
                    assertEquals(false, acc.mailAlerts)
                    assertEquals(include, acc.autoRenew)
                    assertEquals("READ", acc.scopeMode)
                    assertEquals("READ", acc.lastScopeMode)
                    assertEquals("GRAPH", acc.tokenScopePref)
                    assertTrue(target.mailRuleDao().getAll().all { it.accountId == acc.id && it.enabled == include })
                    val again = restored.restoreEncryptedBackup(bytes, "fixture-test")
                    assertEquals(0, again.draftsRestored)
                    assertEquals(0, again.rulesRestored)
                } finally {
                    target.close()
                }
            }
        } finally {
            source.close()
        }
    }

    @Test
    fun tempMailLegacyPlaintextTokenMigratesToEncryptedColumn() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val vault = AadCheckingTestVault()
        val db = createInMemoryDb(context)
        try {
            val id = db.tempMailDao().insertMailbox(
                TempMailboxEntity(
                    provider = "CLOUDFLARE",
                    address = "legacy@temp.invalid",
                    baseUrl = "https://cf.example.invalid",
                    authToken = "plain-secret-jwt"
                )
            )
            val client = TempMailClient(db, AppPreferences(context), vault)
            val migratedCount = client.migrateLegacyPlaintextTokensIfNeeded()
            assertEquals(1, migratedCount)

            val after = db.tempMailDao().getMailboxById(id)!!
            assertEquals("", after.authToken)
            assertNotNull(after.encryptedAuthToken)
            val decrypted = vault.decryptString(
                after.encryptedAuthToken!!,
                "zmail_temp_mailbox_token_v1:legacy@temp.invalid"
            )
            assertEquals("plain-secret-jwt", decrypted)
            // Running again is a no-op.
            assertEquals(0, client.migrateLegacyPlaintextTokensIfNeeded())
        } finally {
            db.close()
        }
    }

    private fun buildLegacyV1Backup(jsonText: String, passphrase: String): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(jsonText.toByteArray(Charsets.UTF_8)) }
        val salt = ByteArray(16) { 5 }
        val iv = ByteArray(12) { 9 }
        val header = ByteBuffer.allocate(37)
            .put("ZMBK".toByteArray(Charsets.US_ASCII))
            .put(0x01.toByte())
            .putInt(2000)
            .put(salt)
            .put(iv)
            .array()
        val chars = passphrase.toCharArray()
        val derived = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(chars, salt, 2000, 256)).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(derived, "AES"), GCMParameterSpec(128, iv))
            updateAAD(header)
        }
        val encrypted = header + cipher.doFinal(bos.toByteArray())
        // Sanity check that our helper generates a valid v1 header.
        assertArrayEquals("ZMBK".toByteArray(Charsets.US_ASCII), encrypted.copyOfRange(0, 4))
        assertEquals(0x01.toByte(), encrypted[4])
        // Also double check BackupCrypto accepts it.
        assertEquals(1, BackupCrypto.decrypt(encrypted, passphrase).version)
        return encrypted
    }
}
