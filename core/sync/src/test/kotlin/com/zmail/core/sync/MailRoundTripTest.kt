package com.zmail.core.sync

import com.zmail.core.imap.ImapMailBackend
import com.zmail.core.model.*
import com.zmail.core.network.BucketedRateLimiter
import com.zmail.core.network.RoutedSocketFactory
import com.zmail.core.smtp.MimeBuilder
import com.zmail.core.smtp.SmtpClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.FutureTask
import kotlin.concurrent.thread

/** Only the servers are simulated. Both clients use the production protocol and MIME code. */
class MailRoundTripTest {
    private val sender = AccountCredentials("alice@example.invalid", password = "fake-alice")
    private val receiver = AccountCredentials("bob@example.invalid", password = "fake-bob")
    private val direct = ProxyConfig.DIRECT
    private val sockets = RoutedSocketFactory(3000, 5000)
    private val imap = ImapMailBackend(sockets, BucketedRateLimiter())
    private val smtp = SmtpClient(sockets)
    private val account = MailAccount(
        id = 1, groupId = 1, email = sender.email, displayName = "Alice",
        providerPreset = "custom", protocol = MailProtocol.IMAP_SMTP,
        syncTier = SyncTier.P0_PINNED, status = AccountStatus.ACTIVE,
        imapHost = "127.0.0.1", imapPort = 0, imapUseTls = false,
        smtpHost = "127.0.0.1", smtpPort = 0, smtpUseTls = false
    )
    private val mailbox = mutableListOf<String>()

    private fun session(serve: (Socket) -> Unit, client: suspend (Int) -> Unit) {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5000
            val task = FutureTask<Unit> {
                server.accept().use { it.soTimeout = 5000; serve(it) }
            }
            thread(isDaemon = true) { task.run() }
            runBlocking { client(server.localPort) }
            task.get()
        }
    }

    private fun smtpServer(socket: Socket) {
        val input = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        fun send(line: String) = socket.getOutputStream().write(("$line\r\n").toByteArray())
        val expected = Base64.getEncoder().encodeToString("\u0000${sender.email}\u0000${sender.password}".toByteArray())
        var authenticated = false
        var from = false
        var to = false
        send("220 localhost ESMTP")
        while (true) {
            val line = input.readLine() ?: return
            when {
                line.startsWith("EHLO ") -> send("250 AUTH PLAIN")
                line.startsWith("AUTH PLAIN ") -> {
                    authenticated = line == "AUTH PLAIN $expected"
                    send(if (authenticated) "235 authenticated" else "535 bad credentials")
                }
                line == "QUIT" -> { send("221 bye"); return }
                !authenticated -> send("530 authentication required")
                line == "MAIL FROM:<${sender.email}>" -> { from = true; send("250 sender ok") }
                from && line == "RCPT TO:<${receiver.email}>" -> { to = true; send("250 recipient ok") }
                to && line == "DATA" -> {
                    send("354 send message")
                    mailbox += buildString {
                        while (true) {
                            val data = checkNotNull(input.readLine())
                            if (data == ".") break
                            append(data.removePrefix(".")).append("\r\n")
                        }
                    }
                    send("250 queued")
                }
                else -> send("550 rejected")
            }
        }
    }

    private fun imapServer(socket: Socket) {
        val input = socket.getInputStream().bufferedReader()
        fun send(line: String) = socket.getOutputStream().write(("$line\r\n").toByteArray(Charsets.ISO_8859_1))
        var authenticated = false
        send("* OK local IMAP")
        while (true) {
            val line = input.readLine() ?: return
            val tag = line.substringBefore(' ')
            val cmd = line.substringAfter(' ')
            when {
                cmd == "CAPABILITY" -> send("* CAPABILITY IMAP4rev1")
                cmd.startsWith("LOGIN ") -> {
                    authenticated = cmd == "LOGIN \"${receiver.email}\" \"${receiver.password}\""
                    if (!authenticated) { send("$tag NO bad credentials"); continue }
                }
                cmd == "LOGOUT" -> { send("* BYE"); send("$tag OK logout"); return }
                !authenticated -> { send("$tag NO login required"); continue }
                cmd.startsWith("LIST ") -> send("* LIST (\\HasNoChildren) \"/\" \"INBOX\"")
                cmd.startsWith("STATUS ") -> send("* STATUS INBOX (MESSAGES 1 UNSEEN 1 UIDVALIDITY 42 UIDNEXT 8)")
                cmd.startsWith("EXAMINE ") -> {
                    send("* 1 EXISTS")
                    send("* OK [UIDVALIDITY 42] valid")
                    send("* OK [UIDNEXT 8] next")
                }
                cmd == "UID SEARCH ALL" -> send("* SEARCH 7")
                cmd.startsWith("UID FETCH 7 ") -> {
                    val raw = mailbox.single()
                    val header = "HEADER.FIELDS" in cmd
                    val section = if (header) "HEADER.FIELDS (DATE FROM TO SUBJECT MESSAGE-ID CONTENT-TYPE)" else ""
                    val partial = cmd.contains("BODY.PEEK[]<0.16384>")
                    val data = when {
                        header -> raw.substringBefore("\r\n\r\n") + "\r\n\r\n"
                        partial -> raw.take(16384)
                        cmd.contains("BODY.PEEK[]") -> raw
                        else -> error("Unexpected FETCH: $cmd")
                    }
                    val origin = if (partial) "<0>" else ""
                    send("* 1 FETCH (UID 7 FLAGS () RFC822.SIZE ${raw.length} BODY[$section]$origin {${data.length}}")
                    send("$data)")
                }
                else -> { send("$tag BAD unsupported"); continue }
            }
            send("$tag OK done")
        }
    }

    @Test fun oauthSessionsNeverFallBackToTheStoredPassword() {
        // Both fixtures advertise only password authentication and would accept the password.
        session(::smtpServer) { port ->
            val result = smtp.verifyAuth(account.copy(smtpPort = port), sender.copy(accessToken = "fixture"), direct)
            assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("OAuth"))
        }
        session(::smtpServer) { port ->
            val result = smtp.send(account.copy(smtpPort = port), sender.copy(accessToken = "fixture"),
                direct, listOf(receiver.email), "unused".toByteArray())
            assertTrue(result is SendOutcome.Failed && !result.retryable && "OAuth" in result.reason)
        }
        assertTrue(mailbox.isEmpty())
        session(::imapServer) { port ->
            val result = imap.testConnection(account.copy(email = receiver.email, imapPort = port),
                receiver.copy(accessToken = "fixture"), direct)
            assertFalse(result.success)
            assertTrue(result.message, "OAuth" in result.message)
        }
    }

    @Test fun imapOAuthUsesServerContinuationWhenSaslIrIsAbsent() {
        val server: (Socket) -> Unit = { peer ->
            val reader = peer.getInputStream().bufferedReader()
            fun reply(line: String) = peer.getOutputStream().write(("$line\r\n").toByteArray())
            reply("* OK local IMAP")
            var authenticated = false
            while (true) {
                val line = reader.readLine() ?: break
                val tag = line.substringBefore(' ')
                when (val cmd = line.substringAfter(' ')) {
                    "CAPABILITY" -> reply("* CAPABILITY IMAP4rev1 AUTH=XOAUTH2")
                    "AUTHENTICATE XOAUTH2" -> {
                        reply("+ ")
                        val response = Base64.getDecoder().decode(reader.readLine()).decodeToString()
                        assertTrue("auth=Bearer fixture" in response)
                        authenticated = true
                    }
                    "LOGOUT" -> { reply("$tag OK logged out"); break }
                    else -> {
                        check(authenticated && cmd.startsWith("LIST "))
                        reply("* LIST () \"/\" \"INBOX\"")
                    }
                }
                reply("$tag OK done")
            }
            assertTrue(authenticated)
        }
        session(server) { port ->
            val result = imap.testConnection(account.copy(email = receiver.email, imapPort = port),
                receiver.copy(accessToken = "fixture"), direct)
            assertTrue(result.message, result.success)
        }
    }

    @Test fun acceptsValidAccountsAndListsInbox() {
        session(::smtpServer) { port ->
            smtp.verifyAuth(account.copy(smtpPort = port), sender, direct).getOrThrow()
        }
        session(::imapServer) { port ->
            val result = imap.testConnection(account.copy(email = receiver.email, imapPort = port), receiver, direct)
            assertTrue(result.message, result.success)
            assertEquals(1, result.folderCount)
        }
    }

    @Test fun wrongPasswordsAreRejectedWithoutDelivery() {
        session(::imapServer) { port ->
            val result = imap.testConnection(account.copy(email = receiver.email, imapPort = port),
                receiver.copy(password = "wrong"), direct)
            assertFalse(result.success)
            assertTrue(result.message, "bad credentials" in result.message)
        }
        session(::smtpServer) { port ->
            val result = smtp.send(account.copy(smtpPort = port), sender.copy(password = "wrong"),
                direct, listOf(receiver.email), "Subject: blocked\r\n\r\nblocked".toByteArray())
            assertTrue("$result", result is SendOutcome.Failed && !result.retryable && "535" in result.reason)
        }
        assertTrue(mailbox.isEmpty())
    }

    @Test fun imapPreviewDecodesTheSmtpMessageBeforeOpeningIt() {
        val message = OutgoingMessage(
            from = MailAddress("Alice", sender.email), to = listOf(MailAddress("Bob", receiver.email)),
            subject = "Preview", plainBody = "测试预览 637215",
            attachments = listOf(OutgoingAttachment("data.bin", "application/octet-stream", ByteArray(18000)))
        )
        mailbox += MimeBuilder.build(message).toString(Charsets.ISO_8859_1)
        session(::imapServer) { port ->
            val bob = account.copy(email = receiver.email, imapPort = port)
            assertEquals(message.plainBody, imap.fetchPreviews(bob, receiver, direct, "INBOX", listOf(7L))[7L])
        }
    }

    @Test fun sameCountWithChangedUidNextReconcilesAnExpungeAndDeliveryTogether() {
        mailbox += "From: test@example.invalid\r\nSubject: new\r\n\r\nbody"
        session(::imapServer) { port ->
            val bob = account.copy(email = receiver.email, imapPort = port)
            val snapshot = imap.syncFolderHeaders(bob, receiver, direct, "INBOX",
                42, 7, 1, 1, System.currentTimeMillis(), 20)
            assertEquals(SyncWindow.IMAP_FULL, snapshot.window)
            assertTrue(snapshot.coversEntireFolder)
            assertEquals(7L, snapshot.headers.single().uid)
        }
    }

    @Test fun smtpSubmissionReachesImapInboxWithBodyAndAttachmentIntact() {
        val bytes = byteArrayOf(0, 1, 13, 10, -1, 127)
        val message = OutgoingMessage(
            from = MailAddress("Alice", sender.email), to = listOf(MailAddress("Bob", receiver.email)),
            subject = "收发验证 123", plainBody = "你好，Bob！验证码 234567",
            attachments = listOf(OutgoingAttachment("sample.bin", "application/octet-stream", bytes))
        )
        val mime = MimeBuilder.build(message)
        session(::smtpServer) { port ->
            val result = smtp.send(account.copy(smtpPort = port), sender, direct, listOf(receiver.email), mime)
            assertTrue("$result", result is SendOutcome.Accepted)
        }
        assertEquals(1, mailbox.size)
        val bob = account.copy(id = 2, email = receiver.email, displayName = "Bob")
        session(::imapServer) { port ->
            val inbox = imap.syncFolderHeaders(bob.copy(imapPort = port), receiver, direct, "INBOX", 0, 0, 0, 0, 0, 20)
            assertEquals(1, inbox.unreadCount)
            val header = inbox.headers.single()
            assertEquals(7L, header.uid)
            assertEquals(sender.email, header.fromAddr)
            assertEquals(receiver.email, header.to.single().address)
            assertEquals(message.subject, header.subject)
            assertFalse(header.isSeen)
        }
        session(::imapServer) { port ->
            val body = imap.fetchMessageBody(bob.copy(imapPort = port), receiver, direct, "INBOX", 7)
            assertEquals(message.plainBody, body.plainText.trimEnd())
            val attachment = body.attachments.single()
            assertEquals("sample.bin", attachment.filename)
            assertArrayEquals(bytes, attachment.bytes)
        }
    }
}
