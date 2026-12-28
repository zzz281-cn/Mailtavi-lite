package com.zmail.core.imap

import com.zmail.core.model.AccountCredentials
import com.zmail.core.model.ProviderPreset
import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.RemoteFolderInfo
import com.zmail.core.network.RoutedSocketFactory
import com.zmail.core.network.RoutedStream
import java.io.Closeable
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

class ImapAuthException(message: String) : IOException(message)

class UidValidityMismatchException(message: String) : IOException(message)

/**
 * Pure-Kotlin IMAP4rev1 client routed strictly through RoutedSocketFactory (fail-closed proxy).
 * Implements hard receive budgets (100 MiB body / 1 MiB preview), NetEase IMAP ID, iCloud empty SEARCH,
 * and QQ partial range tolerance.
 */
class ImapClient(
    private val socketFactory: RoutedSocketFactory = RoutedSocketFactory()
) : Closeable {
    private var stream: RoutedStream? = null
    private val tagSeq = AtomicInteger(0)
    private var capabilities: Set<String> = emptySet()

    fun connect(
        host: String,
        port: Int,
        useImplicitTls: Boolean,
        proxy: ProxyConfig,
        pinnedSha256: String? = null
    ) {
        val opened = socketFactory.openTcp(
            targetHost = host,
            targetPort = port,
            proxy = proxy,
            useImplicitTls = useImplicitTls,
            pinnedSha256 = pinnedSha256
        )
        stream = opened
        // Read server greeting
        val counter = longArrayOf(0L)
        ImapResponseParser.readLineWithLiterals(opened.source, DEFAULT_BUDGET_BYTES, counter)

        if (!useImplicitTls) {
            val capResp = sendCommand("CAPABILITY", DEFAULT_BUDGET_BYTES)
            parseCapabilities(capResp)
            if ("STARTTLS" in capabilities) {
                val tlsResp = sendCommand("STARTTLS", DEFAULT_BUDGET_BYTES)
                if (!tlsResp.isOk) {
                    throw IOException("STARTTLS 被拒绝，已中止连接以防明文泄密: ${tlsResp.text}")
                }
                stream = opened.upgradeToTls(host, port, pinnedSha256)
                // RFC 3501 invalidates the capabilities advertised before STARTTLS.
                capabilities = emptySet()
            } else if (!opened.isDirectLoopback(host, proxy)) {
                throw IOException("服务器不支持 STARTTLS，已拒绝明文认证")
            }
        }
        val capResp = sendCommand("CAPABILITY", DEFAULT_BUDGET_BYTES)
        parseCapabilities(capResp)
    }

    fun login(credentials: AccountCredentials, preset: ProviderPreset) {
        val result = if (!credentials.accessToken.isNullOrBlank()) {
            if ("AUTH=XOAUTH2" !in capabilities) throw ImapAuthException("IMAP 服务器不支持 OAuth 登录")
            val sasl = "user=${credentials.email}\u0001auth=Bearer ${credentials.accessToken}\u0001\u0001"
            val encoded = Base64.getEncoder().encodeToString(sasl.toByteArray(StandardCharsets.UTF_8))
            if ("SASL-IR" in capabilities) {
                sendCommand("AUTHENTICATE XOAUTH2 $encoded", DEFAULT_BUDGET_BYTES)
            } else {
                sendCommandWithContinuation("AUTHENTICATE XOAUTH2", encoded, DEFAULT_BUDGET_BYTES)
            }
        } else {
            val pass = credentials.password ?: throw ImapAuthException("缺少登录密码/授权码或 OAuth 令牌")
            if ("LOGINDISABLED" in capabilities && "AUTH=PLAIN" in capabilities) {
                authenticatePlain(credentials.email, pass)
            } else {
                val loginResp = sendCommand(
                    "LOGIN ${ImapResponseParser.quoteImapString(credentials.email)} ${ImapResponseParser.quoteImapString(pass)}",
                    DEFAULT_BUDGET_BYTES
                )
                if (!loginResp.isOk && "AUTH=PLAIN" in capabilities) {
                    authenticatePlain(credentials.email, pass)
                } else {
                    loginResp
                }
            }
        }

        if (!result.isOk) {
            throw ImapAuthException("IMAP 登录失败: ${result.text}")
        }

        // Refresh post-auth capabilities (many servers hide MOVE / UIDPLUS / ID before LOGIN)
        parseCapabilityResponseCode(result.text)
        runCatching {
            parseCapabilities(sendCommand("CAPABILITY", DEFAULT_BUDGET_BYTES))
        }

        // NetEase 163/126/yeah.net require IMAP ID immediately after login
        if (preset.requiresImapId || "ID" in capabilities) {
            runCatching {
                sendCommand("ID (\"name\" \"zmail\" \"version\" \"1.0\" \"vendor\" \"zmail\")", DEFAULT_BUDGET_BYTES)
            }
        }
    }

    fun listFolders(): List<RemoteFolderInfo> {
        val resp = sendCommand("LIST \"\" \"*\"", DEFAULT_BUDGET_BYTES)
        if (!resp.isOk) {
            throw IOException("LIST 失败: ${resp.text}")
        }
        return resp.untagged.mapNotNull { ImapResponseParser.parseListLine(it) }
    }

    fun status(folderRemoteName: String): ImapStatusInfo? {
        // Folder names with spaces or non-ASCII characters may echo unquoted in some servers -> skip fast path
        if (folderRemoteName.any { it == ' ' || it.code > 127 }) return null
        val quoted = ImapResponseParser.quoteImapString(folderRemoteName)
        val resp = sendCommand("STATUS $quoted (MESSAGES UNSEEN UIDVALIDITY UIDNEXT)", DEFAULT_BUDGET_BYTES)
        if (!resp.isOk) return null
        return ImapResponseParser.parseStatus(resp.untagged)
    }

    fun examine(folderRemoteName: String): Triple<Int, Long, Long> {
        val quoted = ImapResponseParser.quoteImapString(folderRemoteName)
        val resp = sendCommand("EXAMINE $quoted", DEFAULT_BUDGET_BYTES)
        if (!resp.isOk) {
            throw IOException("EXAMINE 失败 ($folderRemoteName): ${resp.text}")
        }
        return ImapResponseParser.parseExamine(resp.untagged)
    }

    fun select(folderRemoteName: String): Triple<Int, Long, Long> {
        val quoted = ImapResponseParser.quoteImapString(folderRemoteName)
        val resp = sendCommand("SELECT $quoted", DEFAULT_BUDGET_BYTES)
        if (!resp.isOk) {
            throw IOException("SELECT 失败 ($folderRemoteName): ${resp.text}")
        }
        return ImapResponseParser.parseExamine(resp.untagged)
    }

    fun uidStoreFlags(
        uid: Long,
        addFlags: Set<String> = emptySet(),
        removeFlags: Set<String> = emptySet()
    ) {
        if (addFlags.isNotEmpty()) {
            val flagList = addFlags.joinToString(" ")
            val resp = sendCommand("UID STORE $uid +FLAGS.SILENT ($flagList)", DEFAULT_BUDGET_BYTES)
            if (!resp.isOk) {
                throw IOException("UID STORE +FLAGS 失败 (uid=$uid): ${resp.text}")
            }
        }
        if (removeFlags.isNotEmpty()) {
            val flagList = removeFlags.joinToString(" ")
            val resp = sendCommand("UID STORE $uid -FLAGS.SILENT ($flagList)", DEFAULT_BUDGET_BYTES)
            if (!resp.isOk) {
                throw IOException("UID STORE -FLAGS 失败 (uid=$uid): ${resp.text}")
            }
        }
    }

    /**
     * Moves a message to `targetFolderRemoteName`, or permanently deletes it when null.
     * NEVER sends bare `EXPUNGE`: prefers `UID MOVE`, otherwise `UID COPY` + `\Deleted` + `UID EXPUNGE`.
     */
    fun uidMoveOrDelete(uid: Long, targetFolderRemoteName: String?) {
        if (targetFolderRemoteName != null) {
            val quotedTarget = ImapResponseParser.quoteImapString(targetFolderRemoteName)
            if ("MOVE" in capabilities) {
                val moveResp = sendCommand("UID MOVE $uid $quotedTarget", DEFAULT_BUDGET_BYTES)
                if (!moveResp.isOk) {
                    throw IOException("UID MOVE 失败 (uid=$uid): ${moveResp.text}")
                }
                return
            }
            val copyResp = sendCommand("UID COPY $uid $quotedTarget", DEFAULT_BUDGET_BYTES)
            if (!copyResp.isOk) {
                throw IOException("UID COPY 失败 (uid=$uid): ${copyResp.text}")
            }
        }

        uidStoreFlags(uid = uid, addFlags = setOf("\\Deleted"))
        if ("UIDPLUS" in capabilities) {
            val expungeResp = sendCommand("UID EXPUNGE $uid", DEFAULT_BUDGET_BYTES)
            if (!expungeResp.isOk) {
                throw IOException("UID EXPUNGE 失败 (uid=$uid): ${expungeResp.text}")
            }
        }
    }

    fun uidSearchAll(): List<Long> {
        val resp = sendCommand("UID SEARCH ALL", SEARCH_BUDGET_BYTES)
        if (!resp.isOk) {
            throw IOException("UID SEARCH ALL 失败: ${resp.text}")
        }
        // Treat missing untagged `* SEARCH` on tagged OK as empty (iCloud compatibility)
        return ImapResponseParser.parseSearchUids(resp.untagged)
    }

    fun uidSearchFrom(minUid: Long): List<Long> {
        val start = minUid.coerceAtLeast(1L)
        val resp = sendCommand("UID SEARCH UID $start:*", SEARCH_BUDGET_BYTES)
        if (!resp.isOk) {
            throw IOException("UID SEARCH 增量查询失败: ${resp.text}")
        }
        return ImapResponseParser.parseSearchUids(resp.untagged).filter { it >= start }
    }

    fun uidSearchUnseenCount(): Int {
        val resp = sendCommand("UID SEARCH UNSEEN", SEARCH_BUDGET_BYTES)
        if (!resp.isOk) return 0
        return ImapResponseParser.parseSearchUids(resp.untagged).size
    }

    fun fetchHeaders(uids: List<Long>, budgetBytes: Long = HEADER_BUDGET_BYTES): List<ImapFetchItem> {
        if (uids.isEmpty()) return emptyList()
        val set = uids.joinToString(",")
        val cmd = "UID FETCH $set (UID FLAGS RFC822.SIZE BODY.PEEK[HEADER.FIELDS (DATE SUBJECT FROM TO CC REPLY-TO MESSAGE-ID IN-REPLY-TO REFERENCES CONTENT-TYPE)])"
        val resp = sendCommand(cmd, budgetBytes)
        if (!resp.isOk) {
            throw IOException("UID FETCH 邮件头失败: ${resp.text}")
        }
        return resp.untagged.mapNotNull { ImapResponseParser.parseFetchItem(it) }
    }

    /** One bounded FETCH per preview page. Responses may arrive in any order. */
    fun fetchMessagePrefixes(uids: List<Long>): Map<Long, ByteArray> {
        if (uids.isEmpty()) return emptyMap()
        val wanted = uids.toSet()
        require(wanted.size <= 20 && wanted.all { it > 0L })
        val cmd = "UID FETCH ${wanted.joinToString(",")} (UID BODY.PEEK[]<0.16384>)"
        val resp = sendCommand(cmd, PREVIEW_FALLBACK_BUDGET_BYTES)
        if (!resp.isOk) {
            // Some servers reject partial reads for a UID set but accept a single UID.
            if (wanted.size == 1) return emptyMap()
            val fallback = mutableMapOf<Long, ByteArray>()
            for (uid in wanted) fallback.putAll(fetchMessagePrefixes(listOf(uid)))
            return fallback
        }
        return buildMap {
            for (line in resp.untagged) {
                val item = ImapResponseParser.parseFetchItem(line) ?: continue
                val bytes = item.bodyBytes ?: continue
                if (item.uid in wanted) put(item.uid, if (bytes.size > 16384) bytes.copyOf(16384) else bytes)
            }
        }
    }

    fun fetchFullMessage(uid: Long): ByteArray {
        val cmd = "UID FETCH $uid (UID BODY.PEEK[])"
        val resp = sendCommand(cmd, MAX_BODY_BUDGET_BYTES)
        if (!resp.isOk) {
            throw IOException("UID FETCH 正文失败 (uid=$uid): ${resp.text}")
        }
        return resp.untagged
            .mapNotNull { ImapResponseParser.parseFetchItem(it)?.takeIf { row -> row.uid == uid }?.bodyBytes }
            .firstOrNull()
            ?: throw IOException("服务器未返回邮件正文 (uid=$uid)")
    }

    fun logoutQuietly() {
        runCatching { sendCommand("LOGOUT", DEFAULT_BUDGET_BYTES) }
        close()
    }

    override fun close() {
        stream?.closeQuietly()
        stream = null
    }

    private fun parseCapabilityResponseCode(text: String) {
        val match = Regex("\\[CAPABILITY\\s+([^\\]]+)\\]", RegexOption.IGNORE_CASE).find(text) ?: return
        val tokens = match.groupValues[1].split(Regex("\\s+")).filter { it.isNotBlank() }.map { it.uppercase() }
        if (tokens.isNotEmpty()) {
            capabilities = capabilities + tokens
        }
    }

    private fun parseCapabilities(resp: ImapTaggedResult) {
        val tokens = mutableSetOf<String>()
        for (line in resp.untagged) {
            if (line.text.startsWith("* CAPABILITY ", ignoreCase = true)) {
                line.text.removePrefix("* CAPABILITY ").split(Regex("\\s+")).forEach {
                    if (it.isNotBlank()) tokens += it.uppercase()
                }
            }
        }
        if (tokens.isNotEmpty()) {
            capabilities = capabilities + tokens
        }
    }

    private fun authenticatePlain(email: String, password: String): ImapTaggedResult {
        val sasl = "\u0000$email\u0000$password"
        val encoded = Base64.getEncoder().encodeToString(sasl.toByteArray(StandardCharsets.UTF_8))
        return if ("SASL-IR" in capabilities) {
            sendCommand("AUTHENTICATE PLAIN $encoded", DEFAULT_BUDGET_BYTES)
        } else {
            sendCommandWithContinuation("AUTHENTICATE PLAIN", encoded, DEFAULT_BUDGET_BYTES)
        }
    }

    private fun sendCommandWithContinuation(
        command: String,
        continuationPayload: String,
        maxBudgetBytes: Long
    ): ImapTaggedResult {
        val s = stream ?: throw IOException("IMAP 连接已关闭")
        val tag = "A${tagSeq.incrementAndGet()}"
        s.sink.writeUtf8("$tag $command\r\n")
        s.sink.flush()

        val untagged = mutableListOf<ImapLine>()
        val counter = longArrayOf(0L)
        var payloadSent = false
        while (true) {
            val line = ImapResponseParser.readLineWithLiterals(s.source, maxBudgetBytes, counter)
            if (line.text.startsWith("$tag ")) {
                val rest = line.text.removePrefix("$tag ").trim()
                val status = rest.substringBefore(' ')
                val msg = rest.substringAfter(' ', "")
                return ImapTaggedResult(tag = tag, status = status, text = msg, untagged = untagged)
            }
            if (line.text.startsWith("* ")) {
                untagged += line
            } else if (line.text.startsWith("+")) {
                if (!payloadSent) {
                    payloadSent = true
                    s.sink.writeUtf8("$continuationPayload\r\n")
                } else {
                    s.sink.writeUtf8("\r\n")
                }
                s.sink.flush()
            }
        }
    }

    private fun sendCommand(command: String, maxBudgetBytes: Long): ImapTaggedResult {
        val s = stream ?: throw IOException("IMAP 连接已关闭")
        val tag = "A${tagSeq.incrementAndGet()}"
        s.sink.writeUtf8("$tag $command\r\n")
        s.sink.flush()

        val untagged = mutableListOf<ImapLine>()
        val counter = longArrayOf(0L)
        while (true) {
            val line = ImapResponseParser.readLineWithLiterals(s.source, maxBudgetBytes, counter)
            if (line.text.startsWith("$tag ")) {
                val rest = line.text.removePrefix("$tag ").trim()
                val status = rest.substringBefore(' ')
                val msg = rest.substringAfter(' ', "")
                return ImapTaggedResult(tag = tag, status = status, text = msg, untagged = untagged)
            }
            if (line.text.startsWith("* ")) {
                untagged += line
            } else if (line.text.startsWith("+")) {
                // Acknowledge XOAUTH2/SASL error challenge continuation with blank line so server returns tagged NO/BAD instead of hanging
                s.sink.writeUtf8("\r\n")
                s.sink.flush()
            }
        }
    }

    companion object {
        const val DEFAULT_BUDGET_BYTES = 2L * 1024 * 1024
        const val SEARCH_BUDGET_BYTES = 8L * 1024 * 1024
        const val HEADER_BUDGET_BYTES = 16L * 1024 * 1024
        const val PREVIEW_FALLBACK_BUDGET_BYTES = 1L * 1024 * 1024
        const val MAX_BODY_BUDGET_BYTES = 100L * 1024 * 1024
    }
}
