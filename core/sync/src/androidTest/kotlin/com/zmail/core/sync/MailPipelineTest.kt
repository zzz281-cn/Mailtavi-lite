package com.zmail.core.sync

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zmail.core.graph.OutlookGraphClient
import com.zmail.core.graph.OutlookOAuthClient
import com.zmail.core.imap.ImapMailBackend
import com.zmail.core.imap.UidValidityMismatchException
import com.zmail.core.model.*
import com.zmail.core.network.BucketedRateLimiter
import com.zmail.core.network.RoutedSocketFactory
import com.zmail.core.security.BodyTokenStore
import com.zmail.core.security.CredentialVault
import com.zmail.core.smtp.SmtpClient
import com.zmail.core.storage.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Local-only fixture. Actual Room, MIME, SMTP, IMAP, reader cache, and writeback code. */
@RunWith(AndroidJUnit4::class)
class MailPipelineTest {
    private val vault = object : CredentialVault {
        override fun encrypt(plain: ByteArray, associatedData: ByteArray) = plain
        override fun decrypt(cipher: ByteArray, associatedData: ByteArray) = cipher
    }

    @Test fun draftToSmtpToImapToReaderAndBack() = runBlocking(Dispatchers.IO) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ZmailDatabase::class.java).build()
        val root = File(context.cacheDir, "mail-pipeline-${System.nanoTime()}")
        try {
            val inbox = LoopbackMailbox()
            Listener(inbox::smtp).use { smtp ->
                Listener(inbox::imap).use { imap ->
                    val prefs = AppPreferences(context)
                    val secrets = SecretRepository(db.accountSecretDao(), vault)
                    val blobs = BlobStore(root)
                    val sockets = RoutedSocketFactory(3000, 5000)
                    val limiter = BucketedRateLimiter()
                    val graph = OutlookGraphClient(sockets, limiter)
                    val hybrid = HybridMailBackend(ImapMailBackend(sockets, limiter), graph,
                        OutlookOAuthClient(sockets), db, secrets, prefs)
                    val proxy = ProxyResolverHelper(db, prefs)
                    val sender = SmtpClient(sockets, limiter)
                    val outbox = OutboxCoordinator(db, secrets, blobs, sender, graph, hybrid, proxy)
                    val writes = WritebackCoordinator(db, secrets, hybrid, proxy, blobs)
                    val sync = TieredSyncCoordinator(db, secrets, hybrid, hybrid, limiter, blobs,
                        BodyTokenStore(), prefs, writes, proxy, MailRuleEngine(db, vault, outbox, prefs),
                        sender, sockets)
                    db.openHelper.writableDatabase.execSQL("CREATE VIRTUAL TABLE messages_fts USING fts4(search_tokens)")
                    db.groupDao().insert(GroupEntity(id = 1, name = "Example"))
                    val address = "demo@example.invalid"
                    val id = db.accountDao().insertIgnore(AccountEntity(
                        groupId = 1, email = address, displayName = "Demo", providerPreset = "custom",
                        imapHost = "127.0.0.1", imapPort = imap.port, imapUseTls = false,
                        smtpHost = "127.0.0.1", smtpPort = smtp.port, smtpUseTls = false))
                    secrets.putSecret(id, SecretType.PASSWORD, "fixture")
                    val draft = db.draftDao().upsert(DraftEntity(accountId = id, subject = "Test", revision = 3))
                    val attachment = ByteArray(16_387) { it.toByte() }
                    val message = OutgoingMessage(MailAddress("Demo", address), listOf(MailAddress("", address)),
                        subject = "收发通路", plainBody = "Hello from the emulator " + "body ".repeat(45) + "bodyonly478",
                        attachments = listOf(OutgoingAttachment("test.bin", "application/octet-stream", attachment)))

                    assertTrue(runCatching { outbox.enqueueSend(id, message, draftId = draft, draftRevision = 2) }.isFailure)
                    assertNotNull(db.draftDao().getById(draft))
                    assertEquals(0L, blobs.totalBytes())
                    val queued = outbox.enqueueSend(id, message, draftId = draft, draftRevision = 3)
                    outbox.drainOutbox()
                    val item = db.outboxDao().getById(queued)!!
                    assertEquals(item.lastError, "ACCEPTED", item.state)
                    assertTrue(runCatching { outbox.enqueueSend(id, message, draftId = draft) }.isFailure)
                    assertEquals(1, inbox.deliveries.get())
                    assertNull(db.draftDao().getById(draft))
                    assertEquals(0L, blobs.totalBytes())

                    val first = sync.syncAccounts(listOf(id, id)).single()
                    assertTrue(first.error, first.success)
                    assertEquals(1, first.newMessages)
                    val stored = db.messageDao().recentInbox(id).single()
                    assertEquals(2, inbox.logins.get()) // LIST, then headers + previews together
                    assertEquals("收发通路", stored.subject)
                    val reader = sync.loadMessageForReader(stored.id)
                    assertArrayEquals(attachment, blobs.read(reader.attachments.single().blobKey))
                    assertTrue(blobs.read(reader.message.bodyPlainBlob)!!.decodeToString().contains("Hello from the emulator"))
                    assertEquals(0, sync.syncAccount(id, stored.folderId).newMessages)
                    assertEquals(1, inbox.lists.get())
                    assertEquals(1, inbox.searches.get())

                    writes.enqueueSetSeen(id, stored.id, true)
                    writes.enqueueSetStarred(id, stored.id, true)
                    assertEquals(2, writes.drainDueWritebacks())
                    assertTrue(inbox.seen && inbox.starred)
                    assertEquals(0, db.writebackDao().countPending())
                    assertTrue(sync.syncAccount(id).success)
                    val saved = db.messageDao().getById(stored.id)!!
                    assertTrue(saved.isSeen && saved.isStarred)
                    assertEquals(0, db.accountDao().getById(id)!!.unreadCount)
                    val deletion = writes.enqueueBatchDelete(listOf(id to stored.id))!!
                    assertEquals(1, writes.cancelUndoableDeletes(deletion))
                    assertEquals(0, writes.drainDueWritebacks())
                    assertFalse(db.messageDao().getById(stored.id)!!.isLocalDeleted)

                    // The next 49 local mailboxes share the same test host. On the second pull
                    // all 50 should use STATUS without repeating LIST, SEARCH or body downloads.
                    val many = (2..50).map { index ->
                        val newId = db.accountDao().insertIgnore(AccountEntity(
                            email = "box$index@example.invalid", displayName = "Demo $index", providerPreset = "custom",
                            imapHost = "127.0.0.1", imapPort = imap.port, imapUseTls = false))
                        secrets.putSecret(newId, SecretType.PASSWORD, "fixture")
                        newId
                    } + id
                    val cold = sync.syncAccounts(many + many)
                    assertEquals(many, cold.map { it.accountId })
                    assertTrue(cold.mapNotNull { it.error }.toString(), cold.all { it.success })
                    assertEquals(49, cold.sumOf { it.newMessages })
                    val lists = inbox.lists.get()
                    val searches = inbox.searches.get()
                    val stats = inbox.statuses.get()
                    val logins = inbox.logins.get()
                    val warm = sync.syncAccountsBatch(many + many).toList()
                    assertEquals((0..50).toList(), warm.map { it.completed })
                    assertEquals(50, warm.last().succeeded)
                    assertEquals(0, warm.last().newMessages)
                    assertEquals(50, inbox.statuses.get() - stats)
                    assertEquals(50, inbox.logins.get() - logins)
                    assertEquals(lists, inbox.lists.get())
                    assertEquals(searches, inbox.searches.get())
                    assertEquals(1, inbox.bodyFetches.get())

                    // Offline access must not send another FETCH when only the attachments were partial.
                    db.messageDao().update(db.messageDao().getById(stored.id)!!.copy(bodyState = BodyState.PARTIAL.name))
                    inbox.validity++
                    val offline = sync.loadMessageForReader(stored.id)
                    assertEquals(BodyState.PARTIAL.name, offline.message.bodyState)
                    assertArrayEquals(attachment, blobs.read(offline.attachments.single().blobKey))
                    val retry = runCatching { sync.loadMessageForReader(stored.id, retryAttachments = true) }
                    assertTrue(retry.exceptionOrNull() is UidValidityMismatchException)
                    assertEquals(1, inbox.bodyFetches.get())
                    assertNotNull(blobs.read(offline.message.bodyPlainBlob))
                    // Reproduce a quota eviction from a prior version: the file is gone and
                    // the body state is NONE even though its plaintext remains intact.
                    blobs.delete(offline.attachments.single().blobKey)
                    db.messageDao().update(db.messageDao().getById(stored.id)!!.copy(bodyState = BodyState.NONE.name))
                    val repaired = sync.loadMessageForReader(stored.id)
                    assertEquals(BodyState.PARTIAL.name, repaired.message.bodyState)
                    assertTrue(repaired.attachments.isEmpty())
                    assertEquals(1, inbox.bodyFetches.get())
                    fun indexed(word: String) = db.openHelper.readableDatabase.query(
                        "SELECT docid FROM messages_fts WHERE docid=? AND messages_fts MATCH ?",
                        arrayOf<Any>(stored.id, word)
                    ).use { it.moveToFirst() }
                    assertTrue(indexed("bodyonly478"))
                    sync.clearNonP0BodyCache()
                    assertFalse("Cached body words must disappear after manual cleanup", indexed("bodyonly478"))
                    assertTrue(indexed("emulator"))
                    assertNull(db.attachmentDao().getForMessage(stored.id).single().blobKey)
                    val stale = runCatching { sync.loadMessageForReader(stored.id) }.exceptionOrNull()
                    assertTrue(stale.toString(), stale is UidValidityMismatchException)
                    assertEquals(1, inbox.bodyFetches.get())
                    assertFalse(sync.isSyncing.value)

                    // Validate queue pagination and recovery of work left by the previous process.
                    val batch = many.map { it to db.messageDao().recentInbox(it).single().id }
                    db.accountDao().batchUpdateStatus(many, "DISABLED")
                    writes.enqueueBatchSetSeen(batch, false)
                    writes.enqueueBatchSetStarred(batch, false)
                    assertEquals(100, db.writebackDao().countPending())
                    val watcher = launch { writes.watchQueue { error("no future tasks") } }
                    try {
                        withTimeout(15_000L) {
                            while (db.writebackDao().countPending() != 0) delay(20L)
                        }
                        assertEquals(100, db.writebackDao().observeFailedCount().first())
                    } finally {
                        watcher.cancelAndJoin()
                    }
                }
            }
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }

    private class Listener(val serve: (Socket) -> Unit) : Closeable {
        private val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        private val worker = thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: java.net.SocketException) { break }
                socket.use {
                    it.soTimeout = 5000
                    it.tcpNoDelay = true
                    try { serve(it) } catch (_: java.io.IOException) { /* reader may abort on a stale UID */ }
                }
            }
        }
        override fun close() {
            server.close()
            worker.join(1000)
        }
    }

    private class LoopbackMailbox {
        @Volatile var raw = ""
        @Volatile var seen = false
        @Volatile var starred = false
        @Volatile var validity = 42L
        val deliveries = AtomicInteger()
        val logins = AtomicInteger()
        val searches = AtomicInteger()
        val statuses = AtomicInteger()
        val lists = AtomicInteger()
        val bodyFetches = AtomicInteger()

        fun smtp(socket: Socket) {
            val input = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            fun reply(line: String) = socket.getOutputStream().write((line + "\r\n").toByteArray())
            reply("220 local ESMTP")
            while (true) {
                val cmd = input.readLine() ?: break
                when {
                    cmd.startsWith("EHLO ") -> reply("250 AUTH PLAIN")
                    cmd.startsWith("AUTH PLAIN ") -> reply("235 OK")
                    cmd.startsWith("MAIL FROM:") || cmd.startsWith("RCPT TO:") -> reply("250 OK")
                    cmd == "QUIT" -> { reply("221 Bye"); return }
                    cmd == "DATA" -> {
                        reply("354 Begin")
                        val body = StringBuilder()
                        while (true) {
                            val line = input.readLine() ?: return
                            if (line == ".") break
                            body.append(line.removePrefix(".")).append("\r\n")
                        }
                        raw = body.toString()
                        deliveries.incrementAndGet()
                        reply("250 Accepted")
                    }
                    else -> reply("500 Unexpected command")
                }
            }
        }

        fun imap(socket: Socket) {
            val input = socket.getInputStream().bufferedReader()
            fun reply(line: String) = socket.getOutputStream().write((line + "\r\n").toByteArray(Charsets.ISO_8859_1))
            reply("* OK local IMAP")
            while (true) {
                val line = input.readLine() ?: break
                val tag = line.substringBefore(' ')
                val cmd = line.substringAfter(' ')
                when {
                    cmd == "CAPABILITY" -> reply("* CAPABILITY IMAP4rev1")
                    cmd.startsWith("LOGIN ") -> logins.incrementAndGet()
                    cmd == "LOGOUT" -> { reply("* BYE"); reply("$tag OK logout"); return }
                    cmd.startsWith("LIST ") -> {
                        lists.incrementAndGet()
                        reply("* LIST (\\HasNoChildren) \"/\" \"INBOX\"")
                    }
                    cmd.startsWith("STATUS ") -> {
                        statuses.incrementAndGet()
                        reply("* STATUS INBOX (MESSAGES 1 UNSEEN ${if (seen) 0 else 1} UIDVALIDITY $validity UIDNEXT 8)")
                    }
                    cmd.startsWith("EXAMINE ") || cmd.startsWith("SELECT ") -> {
                        reply("* 1 EXISTS")
                        reply("* OK [UIDVALIDITY $validity] valid")
                        reply("* OK [UIDNEXT 8] next")
                    }
                    cmd.startsWith("UID STORE 7 ") -> {
                        if ("\\Seen" in cmd) seen = "+FLAGS" in cmd
                        if ("\\Flagged" in cmd) starred = "+FLAGS" in cmd
                    }
                    cmd == "UID SEARCH ALL" -> { searches.incrementAndGet(); reply("* SEARCH 7") }
                    cmd.startsWith("UID FETCH 7 ") -> {
                        val header = "HEADER.FIELDS" in cmd
                        val partial = "BODY.PEEK[]<" in cmd
                        val section = if (header) "HEADER.FIELDS (DATE FROM TO SUBJECT MESSAGE-ID CONTENT-TYPE)" else ""
                        val data = when {
                            header -> raw.substringBefore("\r\n\r\n") + "\r\n\r\n"
                            partial -> raw.take(16384)
                            else -> { bodyFetches.incrementAndGet(); raw }
                        }
                        val flags = listOfNotNull(if (seen) "\\Seen" else null, if (starred) "\\Flagged" else null).joinToString(" ")
                        val origin = if (partial) "<0>" else ""
                        reply("* 1 FETCH (UID 7 FLAGS ($flags) RFC822.SIZE ${raw.length} BODY[$section]$origin {${data.length}}")
                        reply("$data)")
                    }
                    else -> { reply("$tag BAD unexpected"); continue }
                }
                reply("$tag OK done")
            }
        }
    }
}
