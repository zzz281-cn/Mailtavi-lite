package com.zmail.core.imap

import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * RFC 3501 Modified UTF-7 encoder/decoder for international IMAP mailbox names (e.g. 中文文件夹).
 */
object ModifiedUtf7 {
    fun decode(input: String): String {
        val out = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch != '&') {
                out.append(ch)
                i++
                continue
            }
            val end = input.indexOf('-', i + 1)
            if (end < 0) {
                out.append(ch)
                i++
                continue
            }
            if (end == i + 1) {
                out.append('&')
            } else {
                val b64Modified = input.substring(i + 1, end).replace(',', '/')
                val paddedLen = (4 - (b64Modified.length % 4)) % 4
                val b64 = b64Modified + "=".repeat(paddedLen)
                val decoded = runCatching {
                    val bytes = Base64.getDecoder().decode(b64)
                    String(bytes, StandardCharsets.UTF_16BE)
                }.getOrElse { input.substring(i, end + 1) }
                out.append(decoded)
            }
            i = end + 1
        }
        return out.toString()
    }

    fun encode(input: String): String {
        val out = StringBuilder(input.length)
        val nonAscii = StringBuilder()

        fun flushNonAscii() {
            if (nonAscii.isEmpty()) return
            val bytes = nonAscii.toString().toByteArray(StandardCharsets.UTF_16BE)
            val b64 = Base64.getEncoder().encodeToString(bytes)
                .trimEnd('=')
                .replace('/', ',')
            out.append('&').append(b64).append('-')
            nonAscii.setLength(0)
        }

        for (ch in input) {
            if (ch in ' '..'~') {
                flushNonAscii()
                if (ch == '&') out.append("&-") else out.append(ch)
            } else {
                nonAscii.append(ch)
            }
        }
        flushNonAscii()
        return out.toString()
    }
}
