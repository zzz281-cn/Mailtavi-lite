package com.zmail.core.storage

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.SyncTier
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression test ensuring temporary IMAP ERROR accounts remain sendable via SMTP
 * in Composer without relaxing DISABLED / AUTH_EXPIRED exclusions or unrelated queries.
 */
@RunWith(AndroidJUnit4::class)
class AccountDaoSendableTest {
    @Test
    fun sendableQueriesIncludeActiveAndErrorOnlyAndKeepActiveQueriesUnchanged() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ZmailDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            db.groupDao().insert(GroupEntity(id = 1L, name = "默认分组"))
            val dao = db.accountDao()

            fun acc(email: String, status: AccountStatus, tier: SyncTier = SyncTier.P0_PINNED, lastSyncError: String? = null) =
                AccountEntity(
                    groupId = 1L,
                    email = email,
                    displayName = email.substringBefore('@'),
                    providerPreset = "custom",
                    syncTier = tier.name,
                    status = status.name,
                    imapHost = "127.0.0.1",
                    imapPort = 21143,
                    imapUseTls = false,
                    smtpHost = "127.0.0.1",
                    smtpPort = 21025,
                    smtpUseTls = false,
                    lastSyncError = lastSyncError
                )

            // Insert ERROR before ACTIVE to prove explicit ordering puts ACTIVE first.
            dao.insertIgnore(acc("err-net-p0@example.invalid", AccountStatus.ERROR, SyncTier.P0_PINNED, "IMAP 收信连接提前断开，请检查服务器地址、端口和加密方式后重试"))
            dao.insertIgnore(acc("err-auth-p0@example.invalid", AccountStatus.ERROR, SyncTier.P0_PINNED, "认证失败：535 Authentication failed"))
            dao.insertIgnore(acc("err-oauth-p0@example.invalid", AccountStatus.ERROR, SyncTier.P0_PINNED, "invalid_grant: token expired"))
            dao.insertIgnore(acc("active-p0@example.invalid", AccountStatus.ACTIVE, SyncTier.P0_PINNED))
            dao.insertIgnore(acc("auth-p0@example.invalid", AccountStatus.AUTH_EXPIRED, SyncTier.P0_PINNED))
            dao.insertIgnore(acc("disabled-p0@example.invalid", AccountStatus.DISABLED, SyncTier.P0_PINNED))
            dao.insertIgnore(acc("err-p1@example.invalid", AccountStatus.ERROR, SyncTier.P1_ACTIVE, "无法连接服务器，请检查主机名、端口及网络/代理"))

            // Dedicated sendable queries allow ACTIVE + non-auth ERROR (ACTIVE first),
            // exclude AUTH_EXPIRED, DISABLED, and any ERROR row whose error text indicates auth failure.
            val sendableAll = dao.observeSendableAccounts().first().map { it.email }
            assertEquals(
                listOf("active-p0@example.invalid", "err-net-p0@example.invalid", "err-p1@example.invalid"),
                sendableAll
            )

            val sendableP0 = dao.getSendableByTier(SyncTier.P0_PINNED.name).map { it.email }
            assertEquals(
                listOf("active-p0@example.invalid", "err-net-p0@example.invalid"),
                sendableP0
            )

            // Unrelated active-only queries MUST remain strictly ACTIVE-only.
            val activeOnlyAll = dao.observeAllActiveAccounts().first().map { it.email }
            assertEquals(listOf("active-p0@example.invalid"), activeOnlyAll)

            val activeOnlyP0 = dao.getActiveByTier(SyncTier.P0_PINNED.name).map { it.email }
            assertEquals(listOf("active-p0@example.invalid"), activeOnlyP0)
        } finally {
            db.close()
        }
    }
}
