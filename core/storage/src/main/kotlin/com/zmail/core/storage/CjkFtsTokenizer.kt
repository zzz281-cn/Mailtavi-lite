package com.zmail.core.storage

/**
 * Mixed CJK/ASCII tokenizer for SQLite FTS4 (`unicode61`).
 * Generates overlapping CJK bigrams alongside normalized ASCII tokens so both
 * Chinese phrases (`验证码`) and English identifiers (`GitHub`) match in milliseconds.
 */
object CjkFtsTokenizer {
    fun tokenizeForIndex(vararg fields: String?): String = terms(fields).joinToString(" ")

    private fun terms(fields: Array<out String?>): Set<String> {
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
                        if (i - start == 1) tokens += text.substring(start, i)
                        else for (j in start until i - 1) tokens += text.substring(j, j + 2)
                    }
                    ch.isLetterOrDigit() -> {
                        val start = i
                        while (i < len && !isCjk(text[i]) && (text[i].isLetterOrDigit() || text[i] == '@' || text[i] == '.' || text[i] == '_' || text[i] == '-')) i++
                        val word = text.substring(start, i).trim('.', '-', '_')
                        if (word.isNotEmpty()) tokens += word
                    }
                    else -> i++
                }
            }
        }
        return tokens
    }

    internal data class SearchTerms(val match: String?, val singleCharacters: List<String>)

    /** The last character of an indexed bigram is not necessarily an FTS prefix. */
    internal fun searchTerms(query: String): SearchTerms {
        val (singles, words) = terms(arrayOf(query)).partition { it.length == 1 && isCjk(it[0]) }
        val match = words.takeIf { it.isNotEmpty() }?.joinToString(" ") { "\"$it*\"" }
        return SearchTerms(match, singles)
    }

    fun buildFtsQuery(query: String): String? =
        searchTerms(query).takeIf { it.singleCharacters.isEmpty() }?.match

    private fun isCjk(ch: Char): Boolean {
        val code = ch.code
        return code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF || code in 0x3040..0x30FF || code in 0xAC00..0xD7AF
    }
}
