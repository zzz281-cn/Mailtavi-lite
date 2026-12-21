package com.zmail.core.imap

import com.zmail.core.model.AttachmentPart
import com.zmail.core.model.FetchedMessageBody
import com.zmail.core.model.MailAddress
import com.zmail.core.model.MessageHeader
import org.apache.james.mime4j.codec.DecodeMonitor
import org.apache.james.mime4j.dom.BinaryBody
import org.apache.james.mime4j.dom.Entity
import org.apache.james.mime4j.dom.Message
import org.apache.james.mime4j.dom.Multipart
import org.apache.james.mime4j.dom.TextBody
import org.apache.james.mime4j.dom.address.AddressList
import org.apache.james.mime4j.dom.address.Group
import org.apache.james.mime4j.dom.address.Mailbox
import org.apache.james.mime4j.dom.address.MailboxList
import org.apache.james.mime4j.field.address.DefaultAddressParser
import org.apache.james.mime4j.message.DefaultMessageBuilder
import org.apache.james.mime4j.codec.DecoderUtil
import org.apache.james.mime4j.stream.MimeConfig
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/**
 * Apache James Mime4j wrapper supporting UTF-8, GBK, GB2312, GB18030, RFC 2047 headers,
 * multipart/alternative, multipart/related (`cid:` inline images), and attachments.
 */
object MimeParser {
    private val STRICT_CONFIG = MimeConfig.Builder()
        .setMaxLineLen(-1)
        .setMaxHeaderLen(-1)
        .setMaxHeaderCount(1000)
        .build()

    fun parseHeaderBlock(
        uid: Long,
        uidValidity: Long,
        headerBytes: ByteArray,
        sizeBytes: Long,
        flags: Set<String>,
        hasAttachmentsHint: Boolean
    ): MessageHeader {
        val builder = DefaultMessageBuilder().apply {
            setMimeEntityConfig(STRICT_CONFIG)
            setDecodeMonitor(DecodeMonitor.SILENT)
        }
        val msg = runCatching {
            builder.parseMessage(ByteArrayInputStream(headerBytes + "\r\n".toByteArray(StandardCharsets.ISO_8859_1)))
        }.getOrNull()

        val subject = decodeHeader(msg?.subject) ?: "(无主题)"
        val fromList = extractMailboxes(msg?.from)
        val primaryFrom = fromList.firstOrNull()
        val toList = extractAddresses(msg?.to)
        val ccList = extractAddresses(msg?.cc)
        val dateUtc = msg?.date?.time ?: System.currentTimeMillis()
        val messageId = msg?.messageId?.trim()?.trim('<', '>')
        val inReplyTo = msg?.header?.getField("In-Reply-To")?.body?.trim()
        val references = msg?.header?.getField("References")?.body?.trim()

        val contentType = msg?.header?.getField("Content-Type")?.body?.lowercase().orEmpty()
        val hasAttachments = hasAttachmentsHint || "multipart/mixed" in contentType

        return MessageHeader(
            uid = uid,
            uidValidity = uidValidity,
            messageId = messageId,
            inReplyTo = inReplyTo,
            references = references,
            fromAddr = primaryFrom?.address.orEmpty(),
            fromName = primaryFrom?.name.orEmpty(),
            to = toList,
            cc = ccList,
            subject = subject.ifBlank { "(无主题)" },
            dateUtc = dateUtc,
            sizeBytes = sizeBytes,
            hasAttachments = hasAttachments,
            isSeen = "\\seen" in flags,
            isStarred = "\\flagged" in flags
        )
    }

    fun parseFullBody(rawBytes: ByteArray) = parseBody(rawBytes, includeAttachments = true)

    private fun parseBody(rawBytes: ByteArray, includeAttachments: Boolean): FetchedMessageBody {
        val builder = DefaultMessageBuilder().apply {
            setMimeEntityConfig(STRICT_CONFIG)
            setDecodeMonitor(DecodeMonitor.SILENT)
        }
        val message: Message = builder.parseMessage(ByteArrayInputStream(rawBytes))

        val plainParts = mutableListOf<String>()
        val htmlParts = mutableListOf<String>()
        val attachments = mutableListOf<AttachmentPart>()

        collectParts(
            entity = message,
            partPath = "1",
            plainParts = plainParts,
            htmlParts = htmlParts,
            attachments = if (includeAttachments) attachments else null
        )

        val plain = plainParts.joinToString("\n\n").trim()
        val html = htmlParts.filter { it.isNotBlank() }.joinToString("\n").ifBlank { null }

        return FetchedMessageBody(
            plainText = plain,
            htmlBody = html,
            attachments = attachments
        )
    }

    /** The bounded BODY[] prefix includes MIME headers. Never display undecoded wire data. */
    fun extractPreview(prefix: ByteArray, maxChars: Int = 180): String {
        // The prefix can end inside a long header block or a MIME part.
        val wire = prefix.toString(StandardCharsets.ISO_8859_1)
        if ("\r\n\r\n" !in wire && "\n\n" !in wire) return ""
        val body = try {
            parseBody(prefix, includeAttachments = false)
        } catch (_: Exception) {
            return ""
        }
        val text = body.plainText.ifBlank {
            body.htmlBody.orEmpty()
                .replace(Regex("(?is)<(style|script)\\b[^>]*>.*?</\\1>"), " ")
                .replace(Regex("<[^>]+>"), " ")
                .replace("&nbsp;", " ", ignoreCase = true)
                .replace("&amp;", "&", ignoreCase = true)
        }
        val cleaned = text.replace(Regex("\\s+"), " ").trim()
        return if (cleaned.length > maxChars) cleaned.take(maxChars) + "…" else cleaned
    }

    private fun collectParts(
        entity: Entity,
        partPath: String,
        plainParts: MutableList<String>,
        htmlParts: MutableList<String>,
        attachments: MutableList<AttachmentPart>?
    ) {
        if (attachments == null && (entity.dispositionType.equals("attachment", ignoreCase = true) ||
                !entity.filename.isNullOrBlank())) return
        val body = entity.body
        if (body is Multipart) {
            body.bodyParts.forEachIndexed { index, part ->
                collectParts(part, "$partPath.${index + 1}", plainParts, htmlParts, attachments)
            }
            return
        }

        val mimeType = entity.mimeType?.lowercase() ?: "application/octet-stream"
        val disposition = entity.dispositionType?.lowercase()
        val rawFilename = entity.filename
        val filename = decodeHeader(rawFilename)?.takeIf { it.isNotBlank() }
        val cid = entity.header?.getField("Content-ID")?.body?.trim()?.trim('<', '>')

        val isAttachment = disposition == "attachment" ||
            (filename != null && mimeType != "text/plain" && mimeType != "text/html")
        val isInlineImage = disposition != "attachment" && (disposition == "inline" || cid != null) && mimeType.startsWith("image/")

        if (isAttachment || isInlineImage) {
            if (attachments == null) return
            val bytes = readEntityBytes(body)
            attachments += AttachmentPart(
                partId = partPath,
                filename = filename ?: cid ?: "attachment_$partPath",
                mimeType = mimeType,
                sizeBytes = bytes.size.toLong(),
                contentId = cid,
                isInline = isInlineImage,
                bytes = bytes
            )
            return
        }

        if (body is TextBody) {
            val text = readTextBody(body)
            when (mimeType) {
                "text/html" -> htmlParts += text
                "text/plain" -> plainParts += text
            }
        }
    }

    private fun readTextBody(body: TextBody): String {
        val charsetName = body.mimeCharset ?: "UTF-8"
        val charset = resolveCharset(charsetName)
        return body.inputStream.use { input ->
            input.readBytes().toString(charset)
        }
    }

    private fun readEntityBytes(body: org.apache.james.mime4j.dom.Body?): ByteArray {
        val out = ByteArrayOutputStream()
        when (body) {
            is BinaryBody -> body.writeTo(out)
            is TextBody -> body.writeTo(out)
        }
        return out.toByteArray()
    }

    private fun resolveCharset(name: String): Charset {
        val normalized = name.trim().uppercase()
        val mapped = when (normalized) {
            "GB2312", "GB_2312", "GBK", "CP936", "MS936" -> "GB18030"
            "UTF8" -> "UTF-8"
            else -> name
        }
        return runCatching { Charset.forName(mapped) }.getOrDefault(StandardCharsets.UTF_8)
    }

    private fun decodeHeader(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return runCatching { DecoderUtil.decodeEncodedWords(raw, DecodeMonitor.SILENT) }
            .getOrDefault(raw)
            .trim()
    }

    private fun extractMailboxes(list: MailboxList?): List<MailAddress> {
        if (list == null) return emptyList()
        return list.map { mb ->
            MailAddress(name = decodeHeader(mb.name).orEmpty(), address = mb.address.orEmpty())
        }
    }

    private fun extractAddresses(list: AddressList?): List<MailAddress> {
        if (list == null) return emptyList()
        val result = mutableListOf<MailAddress>()
        for (addr in list) {
            when (addr) {
                is Mailbox -> {
                    val decodedName = decodeHeader(addr.name).orEmpty()
                    result += MailAddress(name = decodedName, address = addr.address.orEmpty())
                }
                is Group -> {
                    addr.mailboxes?.forEach { mb ->
                        val decodedName = decodeHeader(mb.name).orEmpty()
                        result += MailAddress(name = decodedName, address = mb.address.orEmpty())
                    }
                }
            }
        }
        return result
    }

    @Suppress("unused")
    private fun parseFallbackAddress(raw: String): MailAddress? {
        return runCatching {
            val mb = DefaultAddressParser.DEFAULT.parseMailbox(raw)
            MailAddress(decodeHeader(mb.name).orEmpty(), mb.address.orEmpty())
        }.getOrNull()
    }
}
