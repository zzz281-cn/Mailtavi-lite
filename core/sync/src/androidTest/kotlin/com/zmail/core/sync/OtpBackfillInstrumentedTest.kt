package com.zmail.core.sync

import androidx.paging.PagingSource
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zmail.core.model.BodyState
import com.zmail.core.model.FetchedMessageBody
import com.zmail.core.model.FolderRole
import com.zmail.core.model.FolderSyncOutcome
import com.zmail.core.model.MailAddress
import com.zmail.core.model.MessageHeader
import com.zmail.core.model.SyncWindow
import com.zmail.core.otp.OtpExtractor
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.BlobStore
import com.zmail.core.storage.FolderEntity
import com.zmail.core.storage.GroupEntity
import com.zmail.core.storage.MailRuleEntity
import com.zmail.core.storage.MessageEntity
import com.zmail.core.storage.TempMailboxEntity
import com.zmail.core.storage.TempMessageEntity
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Verifies local batched OTP backfill, checkpoint resumption, concurrent-update safety,
 * preview-vs-body precedence, hidden-only HTML decoy suppression, temp mail backfill,
 * and OTP filter consistency on real Room + BlobStore + live loopback rule listener.
 * Strictly local synthetic data; zero network calls, zero notifications, zero outbound sends.
 */
@RunWith(AndroidJUnit4::class)
class OtpBackfillInstrumentedTest {

    @Test
    fun backfillUpdatesLegacyAndFalsePositivesWithoutTouchingFlagsOrQueues() = runBlocking(Dispatchers.IO) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ZmailDatabase::class.java).build()
        val blobRoot = File(context.cacheDir, "otp-backfill-${System.nanoTime()}")
        val blobs = BlobStore(blobRoot)
        val prefs = AppPreferences(context)
        val hookServer = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 250 }
        val hookConnections = AtomicInteger(0)
        val keepAccepting = AtomicBoolean(true)
        val hookThread = thread(isDaemon = true) {
            while (keepAccepting.get()) {
                try {
                    hookServer.accept().use {
                        hookConnections.incrementAndGet()
                        it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok".toByteArray())
                    }
                } catch (_: SocketTimeoutException) {
                    // loop
                } catch (_: Exception) {
                    break
                }
            }
        }
        try {
            db.openHelper.writableDatabase.execSQL("CREATE VIRTUAL TABLE messages_fts USING fts4(search_tokens)")
            prefs.saveOtpBackfillCheckpoint(version = 0, messageCursor = 0L, tempCursor = 0L, completed = false)

            db.groupDao().insert(GroupEntity(id = 1L, name = "Default"))
            val accountId = db.accountDao().insertIgnore(
                AccountEntity(
                    groupId = 1L,
                    email = "synthetic@example.invalid",
                    displayName = "Synthetic",
                    providerPreset = "custom",
                    syncTier = "P0_PINNED",
                    imapHost = "127.0.0.1",
                    imapPort = 143,
                    imapUseTls = false
                )
            )
            val inboxId = db.folderDao().insertIgnore(
                FolderEntity(
                    accountId = accountId,
                    remoteName = "INBOX",
                    displayName = "收件箱",
                    role = FolderRole.INBOX.name
                )
            )
            val ruleId = db.mailRuleDao().insert(
                MailRuleEntity(
                    name = "Synthetic OTP Webhook",
                    enabled = true,
                    accountId = accountId,
                    requireOtpOnly = true,
                    actionType = MailRuleAction.WEBHOOK.name,
                    target = "http://127.0.0.1:${hookServer.localPort}/hook"
                )
            )

            // 1. Legacy Korean row with null OTP (no body) -> should become 062714; flags preserved.
            val koreanId = db.messageDao().insertIgnore(
                MessageEntity(
                    accountId = accountId, folderId = inboxId, uid = 1L, uidValidity = 10L,
                    fromAddr = "noreply@example.invalid",
                    subject = "062714 코드를 사용하여 로그인하세요",
                    previewText = "안녕하세요.",
                    dateUtc = 1_700_000_001_000L,
                    isSeen = true, isStarred = true,
                    extractedOtp = null
                )
            )
            // 2. Old false-positive promo row -> should be cleared to null.
            val promoId = db.messageDao().insertIgnore(
                MessageEntity(
                    accountId = accountId, folderId = inboxId, uid = 2L, uidValidity = 10L,
                    fromAddr = "shop@example.invalid",
                    subject = "Use code 123456 to save 20% on your order",
                    previewText = "Summer sale!",
                    dateUtc = 1_700_000_002_000L,
                    isSeen = false, isStarred = false,
                    extractedOtp = "123456"
                )
            )
            // 3. Cached HTML body with hidden decoy OTP and real visible OTP; old preview stored decoy.
            val htmlKey = blobs.write(
                """<html><body><div style="display:none">OTP: 999888</div><p>Ваш код подтверждения: 048291</p></body></html>""".toByteArray(),
                "html"
            )
            val htmlMsgId = db.messageDao().insertIgnore(
                MessageEntity(
                    accountId = accountId, folderId = inboxId, uid = 3L, uidValidity = 10L,
                    fromAddr = "auth@example.invalid",
                    subject = "Sign in",
                    previewText = "OTP: 999888",
                    dateUtc = 1_700_000_003_000L,
                    bodyState = BodyState.READY.name,
                    bodyHtmlBlob = htmlKey,
                    extractedOtp = "999888"
                )
            )
            // 4. Hidden-only HTML body whose legacy plain blob, preview, and extractedOtp all hold the decoy 498735.
            val hiddenOnlyHtmlKey = blobs.write(
                "<div style='display:none'>Your verification code: 498735</div>".toByteArray(),
                "html"
            )
            val decoyPlainKey = blobs.write("Your verification code: 498735".toByteArray(), "txt")
            val hiddenOnlyId = db.messageDao().insertIgnore(
                MessageEntity(
                    accountId = accountId, folderId = inboxId, uid = 4L, uidValidity = 10L,
                    fromAddr = "auth@example.invalid",
                    subject = "Login",
                    previewText = "Your verification code: 498735",
                    dateUtc = 1_700_000_004_000L,
                    bodyState = BodyState.READY.name,
                    bodyHtmlBlob = hiddenOnlyHtmlKey,
                    bodyPlainBlob = decoyPlainKey,
                    extractedOtp = "498735"
                )
            )
            // 5. Temp mail legacy row with hidden decoy HTML OTP.
            val boxId = db.tempMailDao().insertMailbox(
                TempMailboxEntity(provider = "GPTMAIL", address = "tmp@example.invalid", baseUrl = "https://mock.example.invalid")
            )
            db.tempMailDao().insertMessageIgnore(
                TempMessageEntity(
                    mailboxId = boxId, remoteId = "t1", fromAddr = "auth@example.invalid",
                    subject = "Verify",
                    bodyHtml = """<div style="opacity:0">OTP: 111222</div><p>인증 코드는 073915입니다.</p>""",
                    bodyText = "OTP: 111222",
                    extractedOtp = "111222",
                    receivedAt = 1_700_000_004_000L
                )
            )

            // Simulate an interrupted checkpoint after message 1, then resume.
            prefs.saveOtpBackfillCheckpoint(
                version = OtpExtractor.ALGORITHM_VERSION,
                messageCursor = koreanId,
                tempCursor = 0L,
                completed = false
            )
            val coordinator = OtpBackfillCoordinator(db, blobs, prefs)
            val resumed = coordinator.runIfNeeded(batchSize = 2)
            assertFalse(resumed.alreadyCompleted)
            assertEquals(3, resumed.scannedMessages) // skipped koreanId due to cursor
            assertEquals(3, resumed.updatedMessages) // promoId cleared + htmlMsgId fixed + hiddenOnlyId cleared
            assertEquals(1, resumed.updatedTempMessages)
            assertNull(db.messageDao().getById(koreanId)!!.extractedOtp)
            assertNull(db.messageDao().getById(hiddenOnlyId)!!.extractedOtp)

            // Now simulate version bump -> full re-scan from cursor 0 catches koreanId too.
            prefs.saveOtpBackfillCheckpoint(
                version = OtpExtractor.ALGORITHM_VERSION - 1,
                messageCursor = 999_999L,
                tempCursor = 999_999L,
                completed = true
            )
            val fullRun = coordinator.runIfNeeded(batchSize = 2)
            assertFalse(fullRun.alreadyCompleted)
            assertEquals(4, fullRun.scannedMessages)
            assertEquals(1, fullRun.updatedMessages)

            // Verify flags, preview, body blobs preserved and OTPs accurate.
            val korean = db.messageDao().getById(koreanId)!!
            assertEquals("062714", korean.extractedOtp)
            assertTrue(korean.isSeen)
            assertTrue(korean.isStarred)

            val promo = db.messageDao().getById(promoId)!!
            assertNull(promo.extractedOtp)
            assertFalse(promo.isSeen)

            val htmlMsg = db.messageDao().getById(htmlMsgId)!!
            assertEquals("048291", htmlMsg.extractedOtp)
            assertEquals(htmlKey, htmlMsg.bodyHtmlBlob)

            val hiddenOnlyMsg = db.messageDao().getById(hiddenOnlyId)!!
            assertNull(hiddenOnlyMsg.extractedOtp)
            assertEquals(hiddenOnlyHtmlKey, hiddenOnlyMsg.bodyHtmlBlob)

            val tempMsg = db.tempMailDao().observeMessages(boxId).first().single()
            assertEquals("073915", tempMsg.extractedOtp)

            // OTP filter query matches exact set {koreanId, htmlMsgId} (NOT promoId, NOT hiddenOnlyId).
            val filterSource = db.messageDao().pagingOtpInboxByTiers(listOf("P0_PINNED"))
            val page = filterSource.load(PagingSource.LoadParams.Refresh(null, 20, false))
                as PagingSource.LoadResult.Page
            assertEquals(setOf(koreanId, htmlMsgId), page.data.map { it.id }.toSet())

            // Zero rule triggers, zero outbound TCP connections, zero outbox forwards, zero writebacks.
            assertEquals(0, hookConnections.get())
            assertEquals(0, db.mailRuleDao().getById(ruleId)!!.triggerCount)
            assertEquals(0, db.outboxDao().countPending())
            assertEquals(0, db.writebackDao().countPending())

            // Re-running after completion is an instant no-op.
            val noop = coordinator.runIfNeeded()
            assertTrue(noop.alreadyCompleted)
            assertEquals(0, noop.scannedMessages)
        } finally {
            keepAccepting.set(false)
            hookServer.close()
            hookThread.join(1000)
            db.close()
            blobRoot.deleteRecursively()
        }
    }

    @Test
    fun conditionalUpdateRespectsConcurrentBodyAndHeaderPreviewNeverOverwritesBody() = runBlocking(Dispatchers.IO) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ZmailDatabase::class.java).build()
        val blobRoot = File(context.cacheDir, "otp-race-${System.nanoTime()}")
        val blobs = BlobStore(blobRoot)
        try {
            db.openHelper.writableDatabase.execSQL("CREATE VIRTUAL TABLE messages_fts USING fts4(search_tokens)")
            db.groupDao().insert(GroupEntity(id = 1L, name = "Default"))
            val accId = db.accountDao().insertIgnore(
                AccountEntity(
                    groupId = 1L, email = "race@example.invalid", displayName = "Race",
                    providerPreset = "custom", imapHost = "127.0.0.1", imapPort = 143, imapUseTls = false
                )
            )
            val folderId = db.folderDao().insertIgnore(
                FolderEntity(accountId = accId, remoteName = "INBOX", displayName = "收件箱", role = FolderRole.INBOX.name)
            )
            val account = db.accountDao().getById(accId)!!
            val folder = db.folderDao().getById(folderId)!!

            // Insert header with false-positive preview OTP.
            val msgId = db.messageDao().insertIgnore(
                MessageEntity(
                    accountId = accId, folderId = folderId, uid = 42L, uidValidity = 7L,
                    fromAddr = "noreply@example.invalid",
                    subject = "Sign in",
                    previewText = "Use code 123456 to save 20%",
                    dateUtc = 1_700_000_010_000L,
                    extractedOtp = "123456"
                )
            )
            val original = db.messageDao().getById(msgId)!!

            // Stale conditional update fails if extractedOtp/preview changed concurrently.
            val staleRows = db.messageDao().updateOtpIfUnchanged(
                id = msgId, newOtp = "999999",
                expectedSubject = "Sign in", expectedPreview = "different",
                expectedPlainBlob = null, expectedHtmlBlob = null, expectedOtp = "123456"
            )
            assertEquals(0, staleRows)

            // MessageBodyStore replaces preview false-positive with full body OTP (and clears if body has none).
            val bodyStore = MessageBodyStore(db, blobs)
            val stored = bodyStore.save(
                original = original,
                fetched = FetchedMessageBody(
                    plainText = "Your verification code is 051234.",
                    htmlBody = null,
                    attachments = emptyList(),
                    attachmentsComplete = true
                ),
                plain = "Your verification code is 051234."
            )
            assertEquals("051234", stored.message.extractedOtp)

            // FolderHeaderStore applying a preview update MUST NOT overwrite the cached body's OTP.
            val headerStore = FolderHeaderStore(db, blobs)
            headerStore.apply(
                account = account,
                targetFolder = folder,
                outcome = FolderSyncOutcome(
                    window = SyncWindow.IMAP_INCREMENTAL,
                    folderRemoteName = "INBOX",
                    coversEntireFolder = false,
                    uidValidity = 7L,
                    uidNext = 43L,
                    totalCount = 1,
                    unreadCount = 1,
                    headers = listOf(
                        MessageHeader(
                            uid = 42L,
                            uidValidity = 7L,
                            messageId = "<m42@example.invalid>",
                            inReplyTo = null,
                            references = null,
                            fromAddr = "noreply@example.invalid",
                            fromName = "Auth",
                            to = listOf(MailAddress("", "race@example.invalid")),
                            cc = emptyList(),
                            subject = "Sign in",
                            previewText = "OTP: 777777",
                            dateUtc = 1_700_000_010_000L,
                            sizeBytes = 100L,
                            hasAttachments = false,
                            isSeen = false,
                            isStarred = false
                        )
                    )
                ),
                now = 1_700_000_020_000L
            )
            assertEquals("051234", db.messageDao().getById(msgId)!!.extractedOtp)
        } finally {
            db.close()
            blobRoot.deleteRecursively()
        }
    }
}
