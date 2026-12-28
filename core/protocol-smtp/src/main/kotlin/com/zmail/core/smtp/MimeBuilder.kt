package com.zmail.core.smtp

import com.zmail.core.model.MailAddress
import com.zmail.core.model.OutgoingMessage
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Pure-Kotlin RFC 5322 + MIME message builder.
 * Supports UTF-8 RFC 2047 headers, plain text, multipart/alternative (plain+HTML),
 * multipart/mixed attachments (capped at 20 MiB total), In-Reply-To, and References.
 */
object MimeBuilder {
    const val MAX_TOTAL_ATTACHMENTS_BYTES = 20L * 1024 * 1024

    fun build(message: OutgoingMessage): ByteArray = ByteArrayOutputStream().also {
        writeTo(message, it)
    }.toByteArray()

    /** Encode directly into the queue file. The caller owns [output]. */
    fun writeTo(message: OutgoingMessage, output: OutputStream) {
        val totalAttachmentBytes = message.attachments.sumOf { it.bytes.size.toLong() }
        require(totalAttachmentBytes <= MAX_TOTAL_ATTACHMENTS_BYTES) {
            "附件总大小超过上限 (20 MB)"
        }
        require(message.to.isNotEmpty() || message.cc.isNotEmpty()) {
            "至少需要一个收件人"
        }

        val domain = stripCrlf(message.from.address).substringAfter('@', "zmail.local").trim().ifBlank { "zmail.local" }
        val messageId = "<${UUID.randomUUID()}@$domain>"
        val dateStr = formatRfc2822Date(Date())

        val sb = MimeWriter(output)
        sb.append("From: ").append(formatAddress(message.from)).append("\r\n")
        if (message.to.isNotEmpty()) {
            sb.append("To: ").append(message.to.joinToString(", ") { formatAddress(it) }).append("\r\n")
        }
        if (message.cc.isNotEmpty()) {
            sb.append("Cc: ").append(message.cc.joinToString(", ") { formatAddress(it) }).append("\r\n")
        }
        sb.append("Subject: ").append(encodeHeaderValue(message.subject)).append("\r\n")
        sb.append("Date: ").append(dateStr).append("\r\n")
        sb.append("Message-ID: ").append(messageId).append("\r\n")
        if (!message.inReplyTo.isNullOrBlank()) {
            val cleanReply = stripCrlf(message.inReplyTo!!.trim())
            val normalized = if (cleanReply.startsWith("<")) cleanReply else "<$cleanReply>"
            sb.append("In-Reply-To: ").append(normalized).append("\r\n")
        }
        if (!message.references.isNullOrBlank()) {
            sb.append("References: ").append(stripCrlf(message.references!!.trim())).append("\r\n")
        }
        sb.append("MIME-Version: 1.0\r\n")

        val hasHtml = !message.htmlBody.isNullOrBlank()
        val hasAttachments = message.attachments.isNotEmpty()

        when {
            !hasHtml && !hasAttachments -> {
                sb.append("Content-Type: text/plain; charset=UTF-8\r\n")
                sb.append("Content-Transfer-Encoding: base64\r\n\r\n")
                sb.base64(message.plainBody.toByteArray(StandardCharsets.UTF_8))
            }

            hasHtml && !hasAttachments -> {
                val altBoundary = "=_zmail_alt_${UUID.randomUUID().toString().replace("-", "")}"
                sb.append("Content-Type: multipart/alternative; boundary=\"").append(altBoundary).append("\"\r\n\r\n")
                appendTextPart(sb, altBoundary, "text/plain", message.plainBody)
                appendTextPart(sb, altBoundary, "text/html", message.htmlBody!!)
                sb.append("--").append(altBoundary).append("--\r\n")
            }

            else -> {
                val mixedBoundary = "=_zmail_mix_${UUID.randomUUID().toString().replace("-", "")}"
                sb.append("Content-Type: multipart/mixed; boundary=\"").append(mixedBoundary).append("\"\r\n\r\n")

                if (hasHtml) {
                    val altBoundary = "=_zmail_alt_${UUID.randomUUID().toString().replace("-", "")}"
                    sb.append("--").append(mixedBoundary).append("\r\n")
                    sb.append("Content-Type: multipart/alternative; boundary=\"").append(altBoundary).append("\"\r\n\r\n")
                    appendTextPart(sb, altBoundary, "text/plain", message.plainBody)
                    appendTextPart(sb, altBoundary, "text/html", message.htmlBody!!)
                    sb.append("--").append(altBoundary).append("--\r\n")
                } else {
                    appendTextPart(sb, mixedBoundary, "text/plain", message.plainBody)
                }

                for (att in message.attachments) {
                    val safeMime = stripCrlf(att.mimeType.ifBlank { "application/octet-stream" })
                    val encodedFilename = encodeParamValue(att.filename)
                    sb.append("--").append(mixedBoundary).append("\r\n")
                    sb.append("Content-Type: ").append(safeMime).append("; name=\"").append(encodedFilename).append("\"\r\n")
                    sb.append("Content-Disposition: attachment; filename=\"").append(encodedFilename).append("\"\r\n")
                    sb.append("Content-Transfer-Encoding: base64\r\n\r\n")
                    sb.base64(att.bytes)
                }
                sb.append("--").append(mixedBoundary).append("--\r\n")
            }
        }

        sb.flush()
    }

    private fun appendTextPart(sb: MimeWriter, boundary: String, mimeType: String, content: String) {
        sb.append("--").append(boundary).append("\r\n")
        sb.append("Content-Type: ").append(mimeType).append("; charset=UTF-8\r\n")
        sb.append("Content-Transfer-Encoding: base64\r\n\r\n")
        sb.base64(content.toByteArray(StandardCharsets.UTF_8))
    }

    private fun formatAddress(addr: MailAddress): String {
        val cleanAddr = stripCrlf(addr.address.trim())
        return if (addr.name.isBlank()) {
            cleanAddr
        } else {
            "${encodeHeaderValue(addr.name)} <$cleanAddr>"
        }
    }

    private fun stripCrlf(value: String): String = value.replace("\r", "").replace("\n", "")

    private fun encodeParamValue(raw: String): String =
        encodeHeaderValue(stripCrlf(raw)).replace("\\", "\\\\").replace("\"", "\\\"")

    internal fun encodeHeaderValue(raw: String): String {
        val clean = stripCrlf(raw)
        if (clean.all { it.code in 32..126 }) {
            return clean
        }
        val b64 = Base64.getEncoder().encodeToString(clean.toByteArray(StandardCharsets.UTF_8))
        return "=?UTF-8?B?$b64?="
    }

    private class MimeWriter(private val output: OutputStream) {
        private val text = output.bufferedWriter(StandardCharsets.UTF_8)
        private val partSink = object : OutputStream() {
            override fun write(b: Int) = output.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = output.write(b, off, len)
            // Closing the Base64 encoder must not close the surrounding multipart stream.
        }

        fun append(value: String): MimeWriter = apply { text.write(value) }
        fun flush() = text.flush()

        fun base64(bytes: ByteArray) {
            flush()
            Base64.getMimeEncoder().wrap(partSink).use { encoder ->
                var offset = 0
                while (offset < bytes.size) {
                    val count = minOf(8192, bytes.size - offset)
                    encoder.write(bytes, offset, count)
                    offset += count
                }
            }
            append("\r\n")
        }
    }

    private fun formatRfc2822Date(date: Date): String {
        val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(date)
    }
}
