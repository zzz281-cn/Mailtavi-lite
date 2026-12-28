package com.zmail.core.sync

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.SecretType
import com.zmail.core.model.TokenRefreshOutcome
import com.zmail.core.security.CredentialVault
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.GroupEntity
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OutlookSessionStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, ZmailDatabase::class.java).build()
    private val vault = object : CredentialVault {
        override fun encrypt(plain: ByteArray, associatedData: ByteArray) = plain
        override fun decrypt(cipher: ByteArray, associatedData: ByteArray) = cipher
    }
    private val secrets = SecretRepository(db.accountSecretDao(), vault)
    private val sessions = OutlookSessionStore(db, secrets)
    private val account = AccountEntity(id = 1, email = "example@example.invalid", displayName = "Example",
        protocol = "OUTLOOK_GRAPH", providerPreset = "outlook", imapHost = "example.invalid")
    private val refreshed = TokenRefreshOutcome("access", "rotated", true, 3600L)

    @Before fun setUp() = runBlocking {
        db.groupDao().insert(GroupEntity(id = 1, name = "Default"))
        db.accountDao().insertIgnore(account)
        secrets.putSecret(1, SecretType.REFRESH_TOKEN, "initial")
    }
    @After fun close() = db.close()

    @Test fun refreshCommitsAllFieldsAndUnrotatedRefreshKeepsExpiry() = runBlocking {
        sessions.accept(account, "initial", "GRAPH", "READ", refreshed, now = 100L)
        val updated = db.accountDao().getById(1)!!
        assertEquals(3_600_100L, updated.accessTokenExpiresAt)
        assertEquals("READ", updated.lastScopeMode)
        assertEquals("AUTO", updated.preferredChannel)
        assertEquals("rotated", secrets.getSecret(1, SecretType.REFRESH_TOKEN))
        assertEquals("access", secrets.getSecret(1, SecretType.ACCESS_TOKEN))
        sessions.accept(updated, "rotated", "GRAPH", "READ", refreshed.copy(rotated = false), now = 200L)
        val next = db.accountDao().getById(1)!!
        assertEquals(updated.rtExpiresAt, next.rtExpiresAt)
        assertEquals(100L, next.lastRotatedAt)
        assertEquals(200L, next.lastRefreshAt)
    }

    @Test fun lateResultCannotReplaceReauthorizationOrMarkItExpired() = runBlocking {
        secrets.putSecret(1, SecretType.REFRESH_TOKEN, "updated")
        val error = runCatching { sessions.accept(account, "initial", "GRAPH", "FULL", refreshed) }.exceptionOrNull()
        assertTrue(error is StaleAuthorizationException)
        sessions.recordFailure(account, "initial", AccountStatus.AUTH_EXPIRED, "stale")
        assertEquals("updated", secrets.getSecret(1, SecretType.REFRESH_TOKEN))
        assertNull(secrets.getSecret(1, SecretType.ACCESS_TOKEN))
        assertEquals("ACTIVE", db.accountDao().getById(1)!!.status)
    }

    @Test fun accessWriteFailureDoesNotLeaveHalfRotatedCredentials() = runBlocking {
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_access BEFORE INSERT ON account_secrets WHEN NEW.secret_type='ACCESS_TOKEN' " +
                "BEGIN SELECT RAISE(ABORT,'fixture'); END"
        )
        assertTrue(runCatching { sessions.accept(account, "initial", "GRAPH", "READ", refreshed) }.isFailure)
        assertEquals("initial", secrets.getSecret(1, SecretType.REFRESH_TOKEN))
        assertNull(db.accountDao().getById(1)!!.lastRefreshAt)
    }
}
