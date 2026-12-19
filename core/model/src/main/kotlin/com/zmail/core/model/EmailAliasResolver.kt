package com.zmail.core.model

/**
 * Resolves email aliases, `+tag` sub-addresses, and Gmail/Googlemail suffix equivalence
 * matching the `outlookEmail` multi-alias retrieval rules.
 */
object EmailAliasResolver {
    fun normalizeBaseAddress(email: String): String {
        val trimmed = email.trim().lowercase()
        val atIdx = trimmed.indexOf('@')
        if (atIdx <= 0 || atIdx == trimmed.lastIndex) return trimmed
        val local = trimmed.substring(0, atIdx).substringBefore('+')
        val rawDomain = trimmed.substring(atIdx + 1)
        val domain = if (rawDomain == "googlemail.com") "gmail.com" else rawDomain
        return "$local@$domain"
    }

    fun matchesAddress(
        queryEmail: String,
        primaryEmail: String,
        aliases: Collection<String> = emptyList()
    ): Boolean {
        val qExact = queryEmail.trim().lowercase()
        val qBase = normalizeBaseAddress(qExact)
        if (qExact.isEmpty()) return false

        val candidates = sequenceOf(primaryEmail) + aliases.asSequence()
        return candidates.any { candidate ->
            val cExact = candidate.trim().lowercase()
            cExact == qExact || normalizeBaseAddress(cExact) == qBase
        }
    }
}
