package com.zmail.core.model

import java.io.Reader

/** Baseline in CSS pixels for message HTML and scaled pixels for the native preview. */
const val MAIL_BODY_FONT_SIZE = 15

/** Only read enough input to render the preview, including for long locally cached bodies. */
fun mailPreview(text: String, maxChars: Int = 160, ellipsis: Boolean = false): String =
    mailPreview(text.reader(), maxChars, ellipsis)

fun mailPreview(input: Reader, maxChars: Int = 160, ellipsis: Boolean = false): String {
    require(maxChars >= 0)
    val result = StringBuilder(minOf(maxChars, 256))
    var space = false
    while (ellipsis || result.length < maxChars) {
        val next = input.read()
        if (next < 0) break
        val char = next.toChar()
        if (char.isWhitespace()) {
            space = result.isNotEmpty()
            continue
        }
        // Leave room for both UTF-16 halves of an emoji before adding the space.
        val width = if (char.isHighSurrogate()) 2 else 1
        if (result.length + width + (if (space) 1 else 0) > maxChars) {
            if (ellipsis) result.append('…')
            break
        }
        if (space) result.append(' ')
        space = false
        result.append(char)
    }
    return result.toString()
}

/** Read a bounded, unformatted quote even from a reader that supplies short chunks. */
fun Reader.readTextPrefix(maxChars: Int): String {
    require(maxChars >= 0)
    val buffer = CharArray(maxChars)
    var count = 0
    while (count < maxChars) {
        val read = read(buffer, count, maxChars - count)
        if (read <= 0) break
        count += read
    }
    if (count > 0 && buffer[count - 1].isHighSurrogate()) count--
    return String(buffer, 0, count)
}
