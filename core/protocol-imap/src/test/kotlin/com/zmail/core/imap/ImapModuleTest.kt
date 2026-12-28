package com.zmail.core.imap

import com.zmail.core.model.AccountCredentials
import com.zmail.core.model.FolderRole
import com.zmail.core.model.ProviderPreset
import com.zmail.core.model.ProxyConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import kotlin.concurrent.thread

class ImapModuleTest {
    @Test
    fun fullRefreshRequiredAfterTenMinutesOrClockRollback() {
        assertTrue(!ImapMailBackend.hasRecentFullSync(0, 100))
        assertTrue(ImapMailBackend.hasRecentFullSync(1000, 600999))
        assertTrue(!ImapMailBackend.hasRecentFullSync(1000, 601000))
        assertTrue(!ImapMailBackend.hasRecentFullSync(1000, 999))
    }

    @Test
    fun `modified utf7 roundtrips Chinese folder names`() {
        val original = "我的账单&通知"
        val encoded = ModifiedUtf7.encode(original)
        assertEquals(original, ModifiedUtf7.decode(encoded))
    }

    @Test fun junkFolderNames() {
        for (name in listOf("Junk Email", "[Gmail]/Spam", "垃圾郵件", "Spam")) {
            val line = """* LIST (\HasNoChildren) "/" "${ModifiedUtf7.encode(name)}""""
            assertEquals(FolderRole.JUNK, ImapResponseParser.parseListLine(line)?.role)
        }
    }

    @Test
    fun `parses list line with modified utf7 and role`() {
        val line = """* LIST (\HasNoChildren \Sent) "/" "Sent Messages""""
        val info = ImapResponseParser.parseListLine(line)!!
        assertEquals("Sent Messages", info.remoteName)
        assertEquals(FolderRole.SENT, info.role)
        assertTrue(info.selectable)
    }

    @Test
    fun `parses multipart mime message with attachment and inline image`() {
        val raw = """
            From: Alice <alice@example.com>
            To: Bob <bob@example.com>
            Subject: =?UTF-8?B?5rWL6K+V6YKu5Lu2?=
            MIME-Version: 1.0
            Content-Type: multipart/mixed; boundary="b1"

            --b1
            Content-Type: text/html; charset=UTF-8

            <p>你好 <b>zmail</b></p>
            --b1
            Content-Type: text/plain; name="note.txt"
            Content-Disposition: attachment; filename="note.txt"

            hello attachment
            --b1--
        """.trimIndent().replace("\n", "\r\n")

        val body = MimeParser.parseFullBody(raw.toByteArray())
        assertTrue(body.htmlBody!!.contains("zmail"))
        assertEquals(1, body.attachments.size)
        assertEquals("note.txt", body.attachments[0].filename)
    }

    @Test
    fun `imap client loopback handshake lists folders and fetches headers`() {
        val server = ServerSocket(0)
        val port = server.localPort
        var sawIdCommand = false

        val t = thread {
            server.accept().use { socket ->
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                val writer = OutputStreamWriter(socket.getOutputStream())
                fun send(s: String) { writer.write("$s\r\n"); writer.flush() }

                send("* OK [CAPABILITY IMAP4rev1 ID] Fake IMAP ready")
                while (true) {
                    val line = reader.readLine() ?: break
                    val tag = line.substringBefore(' ')
                    val cmd = line.substringAfter(' ')
                    when {
                        cmd.startsWith("CAPABILITY") -> {
                            send("* CAPABILITY IMAP4rev1 ID")
                            send("$tag OK CAPABILITY completed")
                        }
                        cmd.startsWith("LOGIN") -> send("$tag OK LOGIN completed")
                        cmd.startsWith("ID ") -> {
                            sawIdCommand = true
                            send("* ID (\"name\" \"fake\")")
                            send("$tag OK ID completed")
                        }
                        cmd.startsWith("LIST") -> {
                            send("""* LIST (\HasNoChildren) "/" "INBOX"""")
                            send("$tag OK LIST completed")
                        }
                        cmd.startsWith("EXAMINE") -> {
                            send("* 1 EXISTS")
                            send("* OK [UIDVALIDITY 100] UIDs valid")
                            send("* OK [UIDNEXT 2] Predicted next UID")
                            send("$tag OK [READ-ONLY] EXAMINE completed")
                        }
                        cmd.startsWith("UID SEARCH ALL") -> {
                            send("* SEARCH 1")
                            send("$tag OK SEARCH completed")
                        }
                        cmd.startsWith("UID FETCH 1 ") -> {
                            val hdr = "From: test@163.com\r\nSubject: Hello Loopback\r\n\r\n"
                            val hdrBytes = hdr.toByteArray()
                            send("* 1 FETCH (UID 1 FLAGS (\\Seen) RFC822.SIZE ${hdrBytes.size} BODY[HEADER.FIELDS (DATE SUBJECT FROM)] {${hdrBytes.size}}")
                            writer.write(hdr)
                            send(")")
                            send("$tag OK FETCH completed")
                        }
                        cmd.startsWith("LOGOUT") -> {
                            send("* BYE Logging out")
                            send("$tag OK LOGOUT completed")
                            break
                        }
                        else -> send("$tag OK done")
                    }
                }
            }
        }

        ImapClient().use { client ->
            client.connect("127.0.0.1", port, useImplicitTls = true.not(), proxy = ProxyConfig.DIRECT)
            client.login(AccountCredentials("u@163.com", password = "pw"), ProviderPreset.NETEASE_163)
            val folders = client.listFolders()
            assertEquals(1, folders.size)
            assertEquals("INBOX", folders[0].remoteName)
            val (exists, validity, _) = client.examine("INBOX")
            assertEquals(1, exists)
            assertEquals(100L, validity)
            val uids = client.uidSearchAll()
            assertEquals(listOf(1L), uids)
            val items = client.fetchHeaders(uids)
            assertEquals(1, items.size)
            val parsed = MimeParser.parseHeaderBlock(
                items[0].uid, validity, items[0].headerBytes!!, items[0].sizeBytes, items[0].flags, items[0].hasAttachments
            )
            assertEquals("Hello Loopback", parsed.subject)
            assertTrue(parsed.isSeen)
            client.logoutQuietly()
        }

        t.join(2000)
        server.close()
        assertTrue(sawIdCommand)
    }

    @Test
    fun `imap client writeback uses UID STORE and UID MOVE without bare EXPUNGE`() {
        val server = ServerSocket(0)
        val commands = mutableListOf<String>()

        val t = thread {
            server.accept().use { socket ->
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                val writer = OutputStreamWriter(socket.getOutputStream())
                fun send(s: String) { writer.write("$s\r\n"); writer.flush() }

                send("* OK Fake IMAP writeback")
                while (true) {
                    val line = reader.readLine() ?: break
                    val tag = line.substringBefore(' ')
                    val cmd = line.substringAfter(' ')
                    commands += cmd
                    when {
                        cmd.startsWith("CAPABILITY") -> {
                            send("* CAPABILITY IMAP4rev1 MOVE UIDPLUS")
                            send("$tag OK CAPABILITY completed")
                        }
                        cmd.startsWith("LOGIN") -> send("$tag OK LOGIN completed")
                        cmd.startsWith("SELECT") -> {
                            send("* 5 EXISTS")
                            send("* OK [UIDVALIDITY 42] valid")
                            send("$tag OK [READ-WRITE] SELECT completed")
                        }
                        cmd.startsWith("UID STORE") -> send("$tag OK STORE completed")
                        cmd.startsWith("UID MOVE") -> send("$tag OK MOVE completed")
                        cmd.startsWith("LOGOUT") -> {
                            send("* BYE")
                            send("$tag OK LOGOUT completed")
                            break
                        }
                        else -> send("$tag OK done")
                    }
                }
            }
        }

        ImapClient().use { client ->
            client.connect("127.0.0.1", server.localPort, useImplicitTls = false, proxy = ProxyConfig.DIRECT)
            client.login(AccountCredentials("u@example.com", password = "pw"), ProviderPreset.CUSTOM_IMAP)
            val (_, validity, _) = client.select("INBOX")
            assertEquals(42L, validity)
            client.uidStoreFlags(7L, addFlags = setOf("\\Seen"))
            client.uidMoveOrDelete(7L, "Trash")
            client.logoutQuietly()
        }

        t.join(2000)
        server.close()

        assertTrue(commands.any { it.contains("UID STORE 7 +FLAGS.SILENT (\\Seen)") })
        assertTrue(commands.any { it.contains("UID MOVE 7 \"Trash\"") })
        assertTrue(commands.none { it.trim().equals("EXPUNGE", ignoreCase = true) })
    }

    @Test
    fun `handles malformed modified utf7 and literal list mailbox name`() {
        assertEquals("Bad&*!-Folder", ModifiedUtf7.decode("Bad&*!-Folder"))

        val literalLine = ImapLine(
            text = """* LIST (\HasNoChildren) "/" {12} """,
            literals = listOf("中文目录".toByteArray(Charsets.UTF_8))
        )
        val info = ImapResponseParser.parseListLine(literalLine)!!
        assertEquals("中文目录", info.remoteName)
        assertEquals("中文目录", info.displayName)
    }

    @Test
    fun `refreshes capabilities after login so hidden MOVE is used`() {
        val server = ServerSocket(0)
        val commands = mutableListOf<String>()
        var loggedIn = false

        val t = thread {
            server.accept().use { socket ->
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                val writer = OutputStreamWriter(socket.getOutputStream())
                fun send(s: String) { writer.write("$s\r\n"); writer.flush() }

                send("* OK Post-auth CAPABILITY test")
                while (true) {
                    val line = reader.readLine() ?: break
                    val tag = line.substringBefore(' ')
                    val cmd = line.substringAfter(' ')
                    commands += cmd
                    when {
                        cmd.startsWith("CAPABILITY") -> {
                            if (loggedIn) send("* CAPABILITY IMAP4rev1 MOVE UIDPLUS")
                            else send("* CAPABILITY IMAP4rev1 AUTH=PLAIN")
                            send("$tag OK CAPABILITY completed")
                        }
                        cmd.startsWith("LOGIN") -> {
                            loggedIn = true
                            send("$tag OK LOGIN completed")
                        }
                        cmd.startsWith("SELECT") -> {
                            send("* 1 EXISTS")
                            send("* OK [UIDVALIDITY 9] valid")
                            send("$tag OK SELECT completed")
                        }
                        cmd.startsWith("UID MOVE") -> send("$tag OK MOVE completed")
                        cmd.startsWith("LOGOUT") -> {
                            send("* BYE")
                            send("$tag OK LOGOUT completed")
                            break
                        }
                        else -> send("$tag OK done")
                    }
                }
            }
        }

        ImapClient().use { client ->
            client.connect("127.0.0.1", server.localPort, useImplicitTls = false, proxy = ProxyConfig.DIRECT)
            client.login(AccountCredentials("u@example.com", password = "pw"), ProviderPreset.CUSTOM_IMAP)
            client.select("INBOX")
            client.uidMoveOrDelete(3L, "Trash")
            client.logoutQuietly()
        }

        t.join(2000)
        server.close()

        assertTrue("Expected UID MOVE using post-login capability", commands.any { it.contains("UID MOVE 3 \"Trash\"") })
    }

    @Test
    fun `mime parser preserves image attachment with content-id and joins multiple html parts`() {
        val raw = """
            From: Alice <alice@example.com>
            To: Bob <bob@example.com>
            Subject: Multi HTML and Image Attachment
            MIME-Version: 1.0
            Content-Type: multipart/mixed; boundary="b1"

            --b1
            Content-Type: text/html; charset=UTF-8

            <p>Part 1</p>
            --b1
            Content-Type: text/html; charset=UTF-8

            <p>Part 2</p>
            --b1
            Content-Type: image/png; name="photo.png"
            Content-Disposition: attachment; filename="photo.png"
            Content-ID: <IMG-123@example.com>
            Content-Transfer-Encoding: base64

            iVBORw0KGgo=
            --b1--
        """.trimIndent().replace("\n", "\r\n")

        val body = MimeParser.parseFullBody(raw.toByteArray())
        assertTrue(body.htmlBody!!.contains("Part 1"))
        assertTrue(body.htmlBody!!.contains("Part 2"))
        assertEquals(1, body.attachments.size)
        assertEquals("photo.png", body.attachments[0].filename)
        assertTrue(!body.attachments[0].isInline)
    }

    @Test
    fun `imap client uses AUTHENTICATE PLAIN when LOGINDISABLED with SASL-IR`() {
        val server = ServerSocket(0)
        val commands = mutableListOf<String>()
        val t = thread {
            server.accept().use { socket ->
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                val writer = OutputStreamWriter(socket.getOutputStream())
                fun send(s: String) { writer.write("$s\r\n"); writer.flush() }

                send("* OK SASL-IR IMAP ready")
                while (true) {
                    val line = reader.readLine() ?: break
                    val tag = line.substringBefore(' ')
                    val cmd = line.substringAfter(' ')
                    commands += cmd
                    when {
                        cmd.startsWith("CAPABILITY") -> {
                            send("* CAPABILITY IMAP4rev1 LOGINDISABLED AUTH=PLAIN SASL-IR")
                            send("$tag OK CAPABILITY completed")
                        }
                        cmd.startsWith("AUTHENTICATE PLAIN ") -> send("$tag OK authenticated")
                        cmd.startsWith("LOGOUT") -> {
                            send("* BYE")
                            send("$tag OK LOGOUT completed")
                            break
                        }
                        else -> send("$tag OK done")
                    }
                }
            }
        }

        ImapClient().use { client ->
            client.connect("127.0.0.1", server.localPort, useImplicitTls = false, proxy = ProxyConfig.DIRECT)
            client.login(AccountCredentials("u@example.com", password = "secret"), ProviderPreset.CUSTOM_IMAP)
            client.logoutQuietly()
        }
        t.join(2000)
        server.close()

        assertTrue(commands.any { it.startsWith("AUTHENTICATE PLAIN ") })
        assertTrue(commands.none { it.startsWith("LOGIN ") })
    }

    @Test
    fun `imap client falls back to two-step AUTHENTICATE PLAIN when LOGIN fails`() {
        val server = ServerSocket(0)
        val commands = mutableListOf<String>()
        var gotContinuationPayload = false
        val t = thread {
            server.accept().use { socket ->
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                val writer = OutputStreamWriter(socket.getOutputStream())
                fun send(s: String) { writer.write("$s\r\n"); writer.flush() }

                send("* OK Two-step PLAIN IMAP ready")
                while (true) {
                    val line = reader.readLine() ?: break
                    val tag = line.substringBefore(' ')
                    val cmd = line.substringAfter(' ')
                    commands += cmd
                    when {
                        cmd.startsWith("CAPABILITY") -> {
                            send("* CAPABILITY IMAP4rev1 AUTH=PLAIN")
                            send("$tag OK CAPABILITY completed")
                        }
                        cmd.startsWith("LOGIN ") -> send("$tag NO LOGIN disabled")
                        cmd == "AUTHENTICATE PLAIN" -> {
                            send("+ ")
                            val b64 = reader.readLine().orEmpty()
                            gotContinuationPayload = b64.isNotBlank()
                            send("$tag OK PLAIN authenticated")
                        }
                        cmd.startsWith("LOGOUT") -> {
                            send("* BYE")
                            send("$tag OK LOGOUT completed")
                            break
                        }
                        else -> send("$tag OK done")
                    }
                }
            }
        }

        ImapClient().use { client ->
            client.connect("127.0.0.1", server.localPort, useImplicitTls = false, proxy = ProxyConfig.DIRECT)
            client.login(AccountCredentials("u@example.com", password = "secret"), ProviderPreset.CUSTOM_IMAP)
            client.logoutQuietly()
        }
        t.join(2000)
        server.close()

        assertTrue(commands.any { it.startsWith("LOGIN ") })
        assertTrue(gotContinuationPayload)
    }
}
