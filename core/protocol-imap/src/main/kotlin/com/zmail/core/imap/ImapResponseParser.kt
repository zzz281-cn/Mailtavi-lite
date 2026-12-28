package com.zmail.core.imap

import com.zmail.core.model.FolderRole
import com.zmail.core.model.RemoteFolderInfo
import okio.BufferedSource
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.StringTokenizer

data class ImapLine(
    val text: String,
    val literals: List<ByteArray> = emptyList()
)

data class ImapTaggedResult(
    val tag: String,
    val status: String,
    val text: String,
    val untagged: List<ImapLine>
) {
    val isOk: Boolean get() = status.equals("OK", ignoreCase = true)
}

data class ImapStatusInfo(
    val messages: Int = 0,
    val unseen: Int = 0,
    val uidValidity: Long = 0L,
    val uidNext: Long = 0L
)

data class ImapFetchItem(
    val sequence: Int,
    val uid: Long,
    val flags: Set<String>,
    val sizeBytes: Long,
    val hasAttachments: Boolean,
    val headerBytes: ByteArray?,
    val bodyBytes: ByteArray?,
    val textPreviewBytes: ByteArray?
)

/**
 * Parses IMAP lines (including `{size}\r\n` literals up to a hard byte budget)
 * and extracts LIST / STATUS / SEARCH / FETCH data cleanly.
 */
object ImapResponseParser {
    private val LITERAL_REGEX = Regex("\\{(\\d+)\\+?\\}$")
    private val LIST_REGEX = Regex("^\\*\\s+LIST\\s+\\(([^)]*)\\)\\s+(?:\"(?:\\\\.|[^\"])*\"|NIL|\\S+)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val STATUS_NUM_REGEX = Regex("\\b(MESSAGES|UNSEEN|UIDVALIDITY|UIDNEXT)\\s+(\\d+)", RegexOption.IGNORE_CASE)
    private val UID_REGEX = Regex("\\bUID\\s+(\\d+)", RegexOption.IGNORE_CASE)
    private val SIZE_REGEX = Regex("\\bRFC822\\.SIZE\\s+(\\d+)", RegexOption.IGNORE_CASE)
    private val FLAGS_REGEX = Regex("\\bFLAGS\\s+\\(([^)]*)\\)", RegexOption.IGNORE_CASE)
    private val SEARCH_REGEX = Regex("^\\*\\s+SEARCH\\b(.*)$", RegexOption.IGNORE_CASE)
    private val EXISTS_REGEX = Regex("^\\*\\s+(\\d+)\\s+EXISTS\\b", RegexOption.IGNORE_CASE)
    private val UIDVALIDITY_CODE_REGEX = Regex("\\[UIDVALIDITY\\s+(\\d+)\\]", RegexOption.IGNORE_CASE)
    private val UIDNEXT_CODE_REGEX = Regex("\\[UIDNEXT\\s+(\\d+)\\]", RegexOption.IGNORE_CASE)

    fun readLineWithLiterals(
        source: BufferedSource,
        maxTotalBytes: Long,
        readCounter: LongArray
    ): ImapLine {
        val sb = StringBuilder()
        val literals = mutableListOf<ByteArray>()

        while (true) {
            val line = source.readUtf8LineStrict(maxTotalBytes.coerceAtLeast(1024))
            readCounter[0] += line.length + 2L
            if (readCounter[0] > maxTotalBytes) {
                throw IOException("IMAP 响应超过大小预算 (${maxTotalBytes / 1024} KiB)")
            }
            sb.append(line)

            val litMatch = LITERAL_REGEX.find(line) ?: break
            val litSize = litMatch.groupValues[1].toLongOrNull() ?: throw IOException("IMAP Literal 长度无效")
            if (litSize < 0 || litSize > maxTotalBytes - readCounter[0]) {
                throw IOException("IMAP Literal 超过大小预算 (${litSize} bytes)")
            }
            val bytes = source.readByteArray(litSize)
            readCounter[0] += litSize
            literals += bytes
            sb.append(" ")
        }
        return ImapLine(sb.toString(), literals)
    }

    fun parseListLine(line: String): RemoteFolderInfo? = parseListLine(ImapLine(line))

    fun parseListLine(line: ImapLine): RemoteFolderInfo? {
        val m = LIST_REGEX.find(line.text) ?: return null
        val flagsStr = m.groupValues[1].lowercase()
        val selectable = "\\noselect" !in flagsStr && "\\nonexistent" !in flagsStr
        val rawTarget = m.groupValues[2].trim()
        val rawName = if (LITERAL_REGEX.matches(rawTarget) && line.literals.isNotEmpty()) {
            String(line.literals.last(), StandardCharsets.UTF_8)
        } else {
            unquoteImapString(rawTarget)
        }
        val displayName = ModifiedUtf7.decode(rawName)
        val role = detectFolderRole(rawName, displayName, flagsStr)
        return RemoteFolderInfo(
            remoteName = rawName,
            displayName = if (role == FolderRole.INBOX) "收件箱" else displayName,
            role = role,
            selectable = selectable
        )
    }

    fun parseStatus(untagged: List<ImapLine>): ImapStatusInfo? {
        val statusLine = untagged.firstOrNull { it.text.startsWith("* STATUS ", ignoreCase = true) }?.text
            ?: return null
        var messages = -1
        var unseen = -1
        var uidValidity = 0L
        var uidNext = 0L
        STATUS_NUM_REGEX.findAll(statusLine).forEach { m ->
            when (m.groupValues[1].uppercase()) {
                "MESSAGES" -> messages = m.groupValues[2].toIntOrNull() ?: -1
                "UNSEEN" -> unseen = m.groupValues[2].toIntOrNull() ?: -1
                "UIDVALIDITY" -> uidValidity = m.groupValues[2].toLongOrNull() ?: 0L
                "UIDNEXT" -> uidNext = m.groupValues[2].toLongOrNull() ?: 0L
            }
        }
        // Missing fields cannot be treated as zero: STATUS is only an optional fast path.
        if (messages < 0 || unseen !in 0..messages || uidValidity <= 0L || uidNext <= 0L) return null
        return ImapStatusInfo(messages, unseen, uidValidity, uidNext)
    }

    fun parseExamine(untagged: List<ImapLine>): Triple<Int, Long, Long> {
        var exists = -1
        var uidValidity = 0L
        var uidNext = 0L
        for (item in untagged) {
            EXISTS_REGEX.find(item.text)?.let {
                exists = it.groupValues[1].toIntOrNull() ?: exists
            }
            UIDVALIDITY_CODE_REGEX.find(item.text)?.let {
                uidValidity = it.groupValues[1].toLongOrNull() ?: uidValidity
            }
            UIDNEXT_CODE_REGEX.find(item.text)?.let {
                uidNext = it.groupValues[1].toLongOrNull() ?: uidNext
            }
        }
        if (exists < 0 || uidValidity <= 0L) throw IOException("IMAP 文件夹状态不完整，请重新同步")
        return Triple(exists, uidValidity, uidNext)
    }

    fun parseSearchUids(untagged: List<ImapLine>): List<Long> {
        val result = mutableListOf<Long>()
        for (item in untagged) {
            val m = SEARCH_REGEX.find(item.text) ?: continue
            // Large folders can have hundreds of thousands of UIDs. Avoid holding
            // a second list of strings alongside the parsed IDs.
            val tokens = StringTokenizer(m.groupValues[1])
            while (tokens.hasMoreTokens()) tokens.nextToken().toLongOrNull()?.let { result += it }
        }
        return result
    }

    fun parseFetchItem(line: ImapLine): ImapFetchItem? {
        val text = line.text
        if (!text.startsWith("* ") || !text.contains(" FETCH ", ignoreCase = true)) return null
        val seq = text.removePrefix("* ").substringBefore(' ').toIntOrNull() ?: return null
        val uid = UID_REGEX.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        val size = SIZE_REGEX.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val flags = FLAGS_REGEX.find(text)?.groupValues?.get(1)
            ?.trim()
            ?.split(Regex("\\s+"))
            ?.filter { it.isNotBlank() }
            ?.map { it.lowercase() }
            ?.toSet()
            ?: emptySet()

        val upper = text.uppercase()
        val hasAttachments = "\"ATTACHMENT\"" in upper || "ATTACHMENT " in upper
        val literal = line.literals.firstOrNull()

        var headerBytes: ByteArray? = null
        var bodyBytes: ByteArray? = null
        var textPreviewBytes: ByteArray? = null

        when {
            "HEADER.FIELDS" in upper -> headerBytes = literal
            "BODY[TEXT]" in upper -> textPreviewBytes = literal
            "BODY[]" in upper -> bodyBytes = literal
        }

        return ImapFetchItem(
            sequence = seq,
            uid = uid,
            flags = flags,
            sizeBytes = size,
            hasAttachments = hasAttachments,
            headerBytes = headerBytes,
            bodyBytes = bodyBytes,
            textPreviewBytes = textPreviewBytes
        )
    }

    fun quoteImapString(value: String): String {
        require(value.none { it == '\r' || it == '\n' || it == '\u0000' }) { "IMAP 参数包含无效字符" }
        val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
        return "\"$escaped\""
    }

    fun unquoteImapString(value: String): String {
        val v = value.trim()
        if (v.length >= 2 && v.startsWith('"') && v.endsWith('"')) {
            return v.substring(1, v.length - 1)
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
        }
        return v
    }

    fun bytesToAscii(bytes: ByteArray): String = String(bytes, StandardCharsets.ISO_8859_1)

    private fun detectFolderRole(rawName: String, displayName: String, flagsLower: String): FolderRole {
        val lower = rawName.lowercase()
        val dispLower = displayName.lowercase()
        return when {
            lower == "inbox" -> FolderRole.INBOX
            "\\sent" in flagsLower -> FolderRole.SENT
            "\\drafts" in flagsLower -> FolderRole.DRAFTS
            "\\junk" in flagsLower -> FolderRole.JUNK
            "\\trash" in flagsLower -> FolderRole.TRASH
            "\\archive" in flagsLower -> FolderRole.ARCHIVE
            lower in setOf("sent", "sent messages", "sent items") || dispLower == "已发送" -> FolderRole.SENT
            lower in setOf("drafts", "draft") || dispLower in setOf("草稿", "草稿箱") -> FolderRole.DRAFTS
            dispLower in setOf("junk", "spam", "junk e-mail", "junk email", "junkemail", "[gmail]/spam", "垃圾邮件", "垃圾郵件", "垃圾信件") -> FolderRole.JUNK
            lower in setOf("trash", "deleted messages", "deleted items") || dispLower in setOf("已删除", "废纸篓") -> FolderRole.TRASH
            lower == "archive" || dispLower in setOf("归档", "已归档") -> FolderRole.ARCHIVE
            else -> FolderRole.CUSTOM
        }
    }
}
