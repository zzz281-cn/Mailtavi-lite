package com.zmail.core.security

/**
 * Splits a list of paragraphs into bounded chunks for translation calls without breaking
 * individual paragraphs unnecessarily. Very long paragraphs are split on sentence/whitespace boundaries.
 */
object TranslationChunker {
    const val DEFAULT_MAX_CHUNK_CHARS = 1_800

    data class IndexedUnit(
        val paragraphIndex: Int,
        val text: String
    )

    data class TranslationChunk(
        val units: List<IndexedUnit>
    )

    fun chunk(paragraphs: List<String>, maxChars: Int = DEFAULT_MAX_CHUNK_CHARS): List<TranslationChunk> {
        val limit = maxChars.coerceAtLeast(120)
        val units = mutableListOf<IndexedUnit>()
        paragraphs.forEachIndexed { idx, paragraph ->
            val trimmed = paragraph.trim()
            if (trimmed.isEmpty()) return@forEachIndexed
            if (trimmed.length <= limit) {
                units += IndexedUnit(idx, trimmed)
            } else {
                splitLongParagraph(trimmed, limit).forEach { part ->
                    units += IndexedUnit(idx, part)
                }
            }
        }

        val chunks = mutableListOf<TranslationChunk>()
        val current = mutableListOf<IndexedUnit>()
        var currentLen = 0
        for (unit in units) {
            val added = unit.text.length + (if (current.isEmpty()) 0 else 2)
            if (current.isNotEmpty() && currentLen + added > limit) {
                chunks += TranslationChunk(current.toList())
                current.clear()
                currentLen = 0
            }
            current += unit
            currentLen += unit.text.length + 2
        }
        if (current.isNotEmpty()) {
            chunks += TranslationChunk(current.toList())
        }
        return chunks
    }

    private fun splitLongParagraph(text: String, limit: Int): List<String> {
        val result = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            if (start + limit >= text.length) {
                result += text.substring(start).trim()
                break
            }
            val end = start + limit
            val slice = text.substring(start, end)
            val breakAt = listOf(
                slice.lastIndexOf('\n'),
                slice.lastIndexOf(". "),
                slice.lastIndexOf('。'),
                slice.lastIndexOf('！'),
                slice.lastIndexOf('？'),
                slice.lastIndexOf("! "),
                slice.lastIndexOf("? "),
                slice.lastIndexOf("; "),
                slice.lastIndexOf('；'),
                slice.lastIndexOf(' ')
            ).firstOrNull { it >= limit / 3 } ?: -1

            val cut = if (breakAt >= 0) {
                val extra = if (slice[breakAt] == '.' || slice[breakAt] == '!' || slice[breakAt] == '?' || slice[breakAt] == ';') 1 else 0
                start + breakAt + extra + if (extra == 0 && slice[breakAt] in listOf('。', '！', '？', '；')) 1 else 0
            } else {
                end
            }
            val part = text.substring(start, cut.coerceAtMost(text.length)).trim()
            if (part.isNotEmpty()) result += part
            start = cut.coerceAtLeast(start + 1)
            while (start < text.length && text[start].isWhitespace()) start++
        }
        return result.filter { it.isNotEmpty() }
    }
}
