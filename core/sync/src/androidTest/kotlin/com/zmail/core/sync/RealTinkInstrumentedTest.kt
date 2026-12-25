package com.zmail.core.sync

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zmail.core.backup.WebDavClient
import com.zmail.core.model.MailProtocol
import com.zmail.core.model.SecretType
import com.zmail.core.security.TinkCredentialVault
import com.zmail.core.storage.AccountAliasEntity
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.DraftEntity
import com.zmail.core.storage.GroupEntity
import com.zmail.core.storage.MailRuleEntity
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.TempMailboxEntity
import com.zmail.core.storage.TrustedImageSenderEntity
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.UUID

/**
 * End-to-end instrumented tests using REAL TinkCredentialVault + Android Keystore
 * with an isolated ephemeral key alias & SharedPreferences file (cleaned up in finally).
 */
@RunWith(AndroidJUnit4::class)
class RealTinkInstrumentedTest {
    private fun withIsolatedVault(block: suspend (Context, TinkCredentialVault) -> Unit) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val suffix = UUID.randomUUID().toString().replace("-", "").take(12)
        val keyAlias = "zmail_test_master_key_$suffix"
        val keysetName = "zmail_test_keyset_$suffix"
        val prefFile = "zmail_test_tink_prefs_$suffix"
        val vault = TinkCredentialVault(
            context = context,
            keysetName = keysetName,
            prefFileName = prefFile,
            masterKeyUri = "android-keystore://$keyAlias"
        )
        try {
            block(context, vault)
        } finally {
            context.deleteSharedPreferences(prefFile)
            runCatching {
                val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                if (ks.containsAlias(keyAlias)) ks.deleteEntry(keyAlias)
            }
        }
    }

    private fun createInMemoryDb(context: Context): ZmailDatabase =
        Room.inMemoryDatabaseBuilder(context, ZmailDatabase::class.java)
            .addCallback(object : androidx.room.RoomDatabase.Callback() {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    super.onCreate(db)
                    db.execSQL(
                        "INSERT OR IGNORE INTO groups (id, parent_id, name, sort_order, default_sync_tier, created_at) VALUES (1, NULL, '默认分组', 0, 'P1_ACTIVE', 1)"
                    )
                }
            })
            .build()

    @Test
    fun realTinkEnforcesAadBindingAndCrossDbBackupAndTokenMigration() = withIsolatedVault { context, vault ->
        // 1. Direct Tink AAD binding check (cannot transplant ciphertext across accounts/secret types).
        val c1 = vault.encryptString("top-secret-demo", "1:PASSWORD")
        assertFalse(c1.contentEquals("top-secret-demo".toByteArray(Charsets.UTF_8)))
        assertEquals("top-secret-demo", vault.decryptString(c1, "1:PASSWORD"))
        var wrongAadFailed = false
        try {
            vault.decryptString(c1, "2:PASSWORD")
        } catch (_: GeneralSecurityException) {
            wrongAadFailed = true
        }
        assertTrue("Expected AAD mismatch failure with real Tink AEAD", wrongAadFailed)

        val sourceDb = createInMemoryDb(context)
        val targetDb = createInMemoryDb(context)
        try {
            val prefs = AppPreferences(context)
            val sourceSecrets = SecretRepository(sourceDb.accountSecretDao(), vault)
            val sourceCoord = BackupCoordinator(sourceDb, sourceSecrets, vault, WebDavClient(), prefs)

            // 2. SecretRepository + BackupCoordinator cross-DB round-trip with real Tink AEAD.
            val gid = sourceDb.groupDao().insert(GroupEntity(name = "Tink组", sortOrder = 1))
            val accId = sourceDb.accountDao().insertIgnore(
                AccountEntity(
                    groupId = gid,
                    email = "tink@example.invalid",
                    displayName = "Tink",
                    providerPreset = "custom",
                    protocol = MailProtocol.IMAP_SMTP.name,
                    imapHost = "imap.example.invalid",
                    imapPort = 993,
                    smtpHost = "smtp.example.invalid",
                    smtpPort = 465
                )
            )
            sourceSecrets.putSecret(accId, SecretType.PASSWORD, "real-tink-password")
            sourceSecrets.putSecret(accId, SecretType.REFRESH_TOKEN, "real-tink-rt")
            sourceDb.aliasDao().insertIgnore(AccountAliasEntity(accountId = accId, aliasEmail = "tink-alias@example.invalid"))
            sourceDb.trustedImageSenderDao().insertIgnore(
                TrustedImageSenderEntity(pattern = "tink-domain.invalid", matchType = "DOMAIN")
            )
            sourceDb.mailRuleDao().insert(
                MailRuleEntity(
                    name = "Tink Rule",
                    accountId = accId,
                    actionType = "WEBHOOK",
                    target = "https://hook.example.invalid",
                    encryptedSecret = vault.encryptString("real-tink-rule-secret", "zmail_mail_rule_secret_v1")
                )
            )
            sourceDb.draftDao().upsert(
                DraftEntity(
                    accountId = accId,
                    subject = "Tink Draft",
                    bodyText = "Plain draft body",
                    attachmentsJson = """[{"name":"att.bin","blobKey":"k1"}]""",
                    updatedAt = 999L
                )
            )

            // Confirm mismatched secret returns null safely via SecretRepository.
            assertNull(sourceSecrets.getSecret(accId + 1, SecretType.PASSWORD))

            val encryptedBackup = sourceCoord.exportEncryptedBackup("tink-bak-pass", includeSecrets = true)
            val targetSecrets = SecretRepository(targetDb.accountSecretDao(), vault)
            val targetCoord = BackupCoordinator(targetDb, targetSecrets, vault, WebDavClient(), prefs)
            val summary = targetCoord.restoreEncryptedBackup(encryptedBackup, "tink-bak-pass")
            assertEquals(1, summary.accountsRestored)
            assertEquals(1, summary.rulesRestored)
            assertEquals(1, summary.draftsRestored)

            val restoredAcc = targetDb.accountDao().getByEmail("tink@example.invalid")!!
            assertEquals("real-tink-password", targetSecrets.getSecret(restoredAcc.id, SecretType.PASSWORD))
            assertEquals("real-tink-rt", targetSecrets.getSecret(restoredAcc.id, SecretType.REFRESH_TOKEN))
            val restoredRule = targetDb.mailRuleDao().getAll().single()
            assertEquals(
                "real-tink-rule-secret",
                vault.decryptString(restoredRule.encryptedSecret!!, "zmail_mail_rule_secret_v1")
            )
            assertEquals("[]", targetDb.draftDao().getAll().single().attachmentsJson)

            // 3. TempMailClient legacy plaintext token migration using real Tink + Keystore.
            val boxId = sourceDb.tempMailDao().insertMailbox(
                TempMailboxEntity(
                    provider = "CLOUDFLARE",
                    address = "tink-tmp@example.invalid",
                    baseUrl = "https://cf.example.invalid",
                    authToken = "plain-tink-jwt"
                )
            )
            val tempClient = TempMailClient(sourceDb, prefs, vault)
            assertEquals(1, tempClient.migrateLegacyPlaintextTokensIfNeeded())
            val migrated = sourceDb.tempMailDao().getMailboxById(boxId)!!
            assertEquals("", migrated.authToken)
            assertNotNull(migrated.encryptedAuthToken)
            assertEquals(
                "plain-tink-jwt",
                vault.decryptString(migrated.encryptedAuthToken!!, "zmail_temp_mailbox_token_v1:tink-tmp@example.invalid")
            )
        } finally {
            sourceDb.close()
            targetDb.close()
        }
    }
}
