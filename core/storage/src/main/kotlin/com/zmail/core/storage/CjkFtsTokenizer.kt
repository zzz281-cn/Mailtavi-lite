package com.zmail.core.storage

/**
 * Mixed CJK/ASCII tokenizer for SQLite FTS5 (`unicode61`).
 * Generates overlapping CJK bigrams alongside normalized ASCII tokens so both
 * Chinese phrases (`验证码`) and English identifiers (`GitHub`) match in milliseconds.
 */
object CjkFtsTokenizer {
    fun tokenizeForIndex(vararg fields: String?): String {
        val tokens = LinkedHashSet<String>()
        for (raw in fields) {
            if (raw.isNullOrBlank()) continue
            val text = raw.lowercase()
            var i = 0
            val len = text.length
            while (i < len) {
                val ch = text[i]
                when {
                    isCjk(ch) -> {
                        val start = i
                        while (i < len && isCjk(text[i])) i++
                        val run = text.substring(start, i)
                        if (run.length == 1) {
                            tokens += run
                        } else {
                            for (j in 0 until run.length - 1) {
                                tokens += run.substring(j, j + 2)
                            }
                        }
                    }
                    ch.isLetterOrDigit() -> {
                        val start = i
                        while (i < len && (text[i].isLetterOrDigit() || text[i] == '@' || text[i] == '.' || text[i] == '_' || text[i] == '-')) i++
                        val word = text.substring(start, i).trim('.', '-', '_')
                        if (word.isNotEmpty()) tokens += word
                    }
                    else -> i++
                }
            }
        }
        return tokens.joinToString(" ")
    }

    /**
     * Converts a user search string into an FTS5 MATCH expression, or returns null
     * when the query contains a lone CJK character or punctuation where LIKE fallback is safer.
     */
    fun buildFtsQuery(query: String): String? {
        val trimmed = query.trim().lowercase()
        if (trimmed.isEmpty()) return null
        val terms = tokenizeForIndex(trimmed).split(' ').filter { it.isNotBlank() }
        if (terms.isEmpty()) return null
        if (terms.any { it.length == 1 && isCjk(it[0]) }) return null
        return terms.joinToString(" AND ") { "\"${it.replace("\"", "")}\"*" }
    }

    private fun isCjk(ch: Char): Boolean {
        val code = ch.code
        return code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF || code in 0x3040..0x30FF || code in 0xAC00..0xD7AF
    }
}
