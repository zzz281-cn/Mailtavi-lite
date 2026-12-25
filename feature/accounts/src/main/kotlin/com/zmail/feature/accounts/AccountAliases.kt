package com.zmail.feature.accounts

internal object AccountAliases {
    private val address = Regex("""[^\s@,;，；<>]+@[^\s@,;，；<>]+""")

    fun invalidLine(raw: String): Int? {
        raw.lineSequence().forEachIndexed { index, line ->
            val value = line.trim()
            if (value.isNotEmpty() && (!address.matches(value) ||
                    value.startsWith('.') || value.endsWith('.') || ".." in value ||
                    ".@" in value || "@." in value)) return index + 1
        }
        return null
    }

    fun normalize(raw: String): List<String> {
        require(invalidLine(raw) == null)
        return raw.lineSequence().map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct().toList()
    }
}
