package com.zmail.core.backup

import com.zmail.core.model.ProxyConfig
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStreamWriter
import java.net.ServerSocket
import kotlin.concurrent.thread

class BackupModuleTest {
    @Test
    fun `encrypts and decrypts 1000-account payload with aliases compactly`() {
        val accounts = (1..1000).map { i ->
            BackupAccount(
                email = "user$i@outlook.com",
                displayName = "User $i",
                oldGroupId = 1L,
                providerPreset = "outlook",
                protocol = "OUTLOOK_GRAPH",
                syncTier = if (i <= 10) "P0_PINNED" else "P2_DORMANT",
                status = "ACTIVE",
                imapHost = "outlook.office365.com",
                aliases = listOf("alias${i}a@outlook.com", "alias${i}b@outlook.com"),
                tagNames = listOf("work"),
                refreshToken = "0.AXEA_RT_$i"
            )
        }
        val payload = ZmailBackupPayload(
            groups = listOf(BackupGroup(oldId = 1L, name = "默认分组")),
            tags = listOf(BackupTag(name = "work")),
            accounts = accounts
        )

        val encrypted = BackupCrypto.encrypt(payload, "correct-horse-battery", iterations = 2000)
        assertTrue("Expected compact backup < 1MB, got ${encrypted.size}", encrypted.size < 1_000_000)

        val decrypted = BackupCrypto.decrypt(encrypted, "correct-horse-battery")
        assertEquals(1000, decrypted.accounts.size)
        assertEquals(2, decrypted.accounts[0].aliases.size)
        assertEquals("0.AXEA_RT_1000", decrypted.accounts[999].refreshToken)
    }

    @Test
    fun `default iterations roundtrip succeeds and rejects wrong passphrase or tampering`() {
        val payload = ZmailBackupPayload(
            groups = listOf(BackupGroup(1L, name = "Test")),
            accounts = emptyList()
        )
        val encrypted = BackupCrypto.encrypt(payload, "strongPassphrase!")
        val ok = BackupCrypto.decrypt(encrypted, "strongPassphrase!")
        assertEquals("Test", ok.groups.first().name)

        var wrongPassFailed = false
        try {
            BackupCrypto.decrypt(encrypted, "wrongPassphrase!")
        } catch (_: BackupDecryptionException) {
            wrongPassFailed = true
        }
        assertTrue(wrongPassFailed)

        val tampered = encrypted.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0x01).toByte()
        var tamperedFailed = false
        try {
            BackupCrypto.decrypt(tampered, "strongPassphrase!")
        } catch (_: BackupDecryptionException) {
            tamperedFailed = true
        }
        assertTrue(tamperedFailed)
    }

    @Test
    fun `webdav client handles put, propfind, get, and delete against loopback server`() = runTest {
        val server = ServerSocket(0)
        val store = mutableMapOf<String, ByteArray>()

        val t = thread {
            repeat(5) {
                server.accept().use { sock ->
                    val inp = BufferedInputStream(sock.getInputStream())
                    val headerBytes = ByteArrayOutputStream()
                    var prev = -1
                    var match = 0
                    while (true) {
                        val b = inp.read()
                        if (b < 0) break
                        headerBytes.write(b)
                        if (b == '\r'.code && (match == 0 || match == 2)) match++
                        else if (b == '\n'.code && (match == 1 || match == 3)) match++
                        else match = 0
                        if (match == 4) break
                        prev = b
                    }
                    val headerText = String(headerBytes.toByteArray())
                    val reqLine = headerText.lineSequence().firstOrNull().orEmpty()
                    val method = reqLine.substringBefore(' ')
                    val path = reqLine.substringAfter(' ').substringBefore(' ')
                    val contentLen = Regex("(?im)^Content-Length:\\s*(\\d+)").find(headerText)?.groupValues?.get(1)?.toInt() ?: 0
                    val body = ByteArray(contentLen)
                    var read = 0
                    while (read < contentLen) {
                        val n = inp.read(body, read, contentLen - read)
                        if (n < 0) break
                        read += n
                    }

                    val out = sock.getOutputStream()
                    when (method) {
                        "PUT" -> {
                            store[path] = body
                            out.write("HTTP/1.1 201 Created\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        }
                        "DELETE" -> {
                            store.remove(path)
                            out.write("HTTP/1.1 204 No Content\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        }
                        "PROPFIND" -> {
                            val xml = """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:"><d:response><d:href>/dav/zmail_backup_20261219.zmailbak</d:href></d:response><d:response><d:href>/dav/zmail_backup_20261218.zmailbak</d:href></d:response></d:multistatus>"""
                            val xb = xml.toByteArray()
                            out.write("HTTP/1.1 207 Multi-Status\r\nContent-Type: application/xml\r\nContent-Length: ${xb.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            out.write(xb)
                        }
                        "GET" -> {
                            val bytes = store[path] ?: ByteArray(0)
                            out.write("HTTP/1.1 200 OK\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            out.write(bytes)
                        }
                        else -> out.write("HTTP/1.1 405 Method Not Allowed\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    }
                    out.flush()
                }
            }
        }

        val client = WebDavClient()
        val base = "http://127.0.0.1:${server.localPort}/dav"
        val probe = client.testWritable(base, "u", "p", ProxyConfig.DIRECT) // PUT + DELETE (2 reqs)
        assertTrue(probe.success)

        client.upload(base, "zmail_backup_20261219.zmailbak", "hello-bak".toByteArray(), "u", "p", ProxyConfig.DIRECT) // 3rd
        val list = client.listBackupFiles(base, "u", "p", ProxyConfig.DIRECT) // 4th
        assertEquals(listOf("zmail_backup_20261219.zmailbak", "zmail_backup_20261218.zmailbak"), list)

        val downloaded = client.download(base, list.first(), "u", "p", ProxyConfig.DIRECT) // 5th
        assertEquals("hello-bak", String(downloaded))

        t.join(2000)
        server.close()
    }

    @Test
    fun `webdav rejects invalid url gracefully and parses href with xml attributes`() = runTest {
        val client = WebDavClient()
        val bad = client.testWritable("invalid-url", "", "", ProxyConfig.DIRECT)
        assertTrue(!bad.success)

        val server = ServerSocket(0)
        val t = thread {
            server.accept().use { sock ->
                val inp = BufferedInputStream(sock.getInputStream())
                val headerBytes = ByteArrayOutputStream()
                var match = 0
                while (true) {
                    val b = inp.read()
                    if (b < 0) break
                    headerBytes.write(b)
                    if (b == '\r'.code && (match == 0 || match == 2)) match++
                    else if (b == '\n'.code && (match == 1 || match == 3)) match++
                    else match = 0
                    if (match == 4) break
                }
                val xml = """<?xml version="1.0"?><D:multistatus xmlns:D="DAV:"><D:response><D:href xmlns:D="DAV:">/dav/zmail_backup_20261219_100000.zmailbak</D:href></D:response></D:multistatus>"""
                val xb = xml.toByteArray()
                val out = sock.getOutputStream()
                out.write("HTTP/1.1 207 Multi-Status\r\nContent-Type: application/xml\r\nContent-Length: ${xb.size}\r\nConnection: close\r\n\r\n".toByteArray())
                out.write(xb)
                out.flush()
            }
        }
        val list = client.listBackupFiles("http://127.0.0.1:${server.localPort}/dav", "u", "p", ProxyConfig.DIRECT)
        t.join(2000)
        server.close()
        assertEquals(listOf("zmail_backup_20261219_100000.zmailbak"), list)
    }

    @Test
    fun `v2 payload preserves rules trusted senders and text-only drafts and reads legacy v1 header`() {
        val payload = ZmailBackupPayload(
            groups = listOf(BackupGroup(1L, name = "默认分组")),
            trustedImageSenders = listOf(BackupTrustedSender("example.invalid", "DOMAIN")),
            mailRules = listOf(
                BackupMailRule(
                    name = "OTP Alert",
                    accountEmail = "a@example.invalid",
                    requireOtpOnly = true,
                    actionType = "WEBHOOK",
                    target = "https://hook.example.invalid/otp",
                    secret = "demo-secret"
                )
            ),
            drafts = listOf(
                BackupDraft(
                    accountEmail = "a@example.invalid",
                    toJson = "b@example.invalid",
                    subject = "Draft Subject",
                    bodyText = "Draft body only"
                )
            )
        )
        val encryptedV2 = BackupCrypto.encrypt(payload, "strongPassphrase!", iterations = 2000)
        assertEquals(0x02.toByte(), encryptedV2[4])

        val decodedV2 = BackupCrypto.decrypt(encryptedV2, "strongPassphrase!")
        assertEquals(1, decodedV2.trustedImageSenders.size)
        assertEquals("demo-secret", decodedV2.mailRules.single().secret)
        assertEquals("Draft Subject", decodedV2.drafts.single().subject)

        // Manually construct a legacy ZMBK v1 envelope with minimal v1 JSON fields.
        val legacyJson = """{"version":1,"groups":[{"oldId":1,"name":"Legacy"}],"tags":[],"accounts":[]}"""
        val bos = ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(bos).use { it.write(legacyJson.toByteArray()) }
        val salt = ByteArray(16) { 3 }
        val iv = ByteArray(12) { 7 }
        val header = java.nio.ByteBuffer.allocate(37)
            .put("ZMBK".toByteArray(Charsets.US_ASCII))
            .put(0x01.toByte())
            .putInt(2000)
            .put(salt)
            .put(iv)
            .array()
        val chars = "legacyPassphrase".toCharArray()
        val derived = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(javax.crypto.spec.PBEKeySpec(chars, salt, 2000, 256)).encoded
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(
                javax.crypto.Cipher.ENCRYPT_MODE,
                javax.crypto.spec.SecretKeySpec(derived, "AES"),
                javax.crypto.spec.GCMParameterSpec(128, iv)
            )
            updateAAD(header)
        }
        val legacyBytes = header + cipher.doFinal(bos.toByteArray())
        val decodedV1 = BackupCrypto.decrypt(legacyBytes, "legacyPassphrase")
        assertEquals("Legacy", decodedV1.groups.single().name)
        assertTrue(decodedV1.mailRules.isEmpty())
        assertTrue(decodedV1.drafts.isEmpty())
        assertTrue(decodedV1.trustedImageSenders.isEmpty())
    }
}
