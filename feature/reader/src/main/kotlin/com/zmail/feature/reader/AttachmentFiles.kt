package com.zmail.feature.reader

internal fun attachmentName(filename: String, id: Long): String {
    val cleaned = filename.replace(Regex("""[/\\:*?"<>|\p{Cc}]"""), "_")
        .trim().trimStart('.').trim().ifBlank { "attachment_$id" }
    if (cleaned.toByteArray().size <= 240) return cleaned
    val suffix = cleaned.substringAfterLast('.', "").takeIf { it.length in 1..12 }
        ?.let { ".$it" }.orEmpty()
    val prefix = cleaned.take(64).dropLastWhile { it.isHighSurrogate() }
    return prefix + suffix
}
