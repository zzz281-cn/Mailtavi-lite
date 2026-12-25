package com.zmail.feature.composer

object RecipientSuggestionHelper {
    private val delimiters = charArrayOf(',', ';', '，', '；', '\n')

    fun filterSuggestions(
        recentRecipients: List<String>,
        currentInput: String,
        limit: Int = 6
    ): List<String> {
        if (recentRecipients.isEmpty() || limit <= 0) return emptyList()
        val lastSep = currentInput.lastIndexOfAny(delimiters)
        val prefixPart = if (lastSep >= 0) currentInput.substring(0, lastSep) else ""
        val activeToken = (if (lastSep >= 0) currentInput.substring(lastSep + 1) else currentInput)
            .trim()
            .lowercase()

        val existing = prefixPart
            .split(*delimiters)
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .toSet()

        return recentRecipients
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .filter { candidate ->
                val lower = candidate.lowercase()
                lower != activeToken && lower !in existing &&
                    (activeToken.isEmpty() || lower.contains(activeToken))
            }
            .take(limit)
            .toList()
    }

    fun applySuggestion(currentInput: String, suggestion: String): String {
        val lastSep = currentInput.lastIndexOfAny(delimiters)
        val prefix = if (lastSep >= 0) {
            currentInput.substring(0, lastSep + 1).trimEnd()
        } else {
            ""
        }
        return if (prefix.isEmpty()) {
            "$suggestion, "
        } else {
            "$prefix $suggestion, "
        }
    }
}
