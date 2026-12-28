package com.zmail.core.security

/**
 * Protects sensitive literals (URLs, email addresses, OTP/verification codes, order/tracking IDs, UUIDs)
 * with unmistakable placeholders before sending text to an external AI translation endpoint,
 * then strictly restores and verifies them upon return.
 */
object SensitiveTokenProtector {
    data class ProtectedText(
        val text: String,
        val tokenPrefix: String,
        val tokens: Map<String, String>
    ) {
        val hasTokens: Boolean get() = tokens.isNotEmpty()
    }

    data class RestoreOutcome(
        val text: String,
        val ok: Boolean,
        val missingTokens: List<String> = emptyList(),
        val duplicatedTokens: List<String> = emptyList(),
        val unexpectedTokens: List<String> = emptyList()
    )

    private val URL_REGEX = Regex("(?i)(?:https?://[^\\s<>\"'()\\[\\]]+|\\bwww\\.[a-z0-9-]+(?:\\.[a-z0-9-]+)+(?:/[^\\s<>\"'()\\[\\]]*)?)")
    private val EMAIL_REGEX = Regex("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}")
    private val UUID_REGEX = Regex("\\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\b")
    private val LABELED_ID_REGEX = Regex("\\b(?:ORD|INV|TRK|REF|TXN|PO|SO)-[A-Z0-9][A-Z0-9-]{3,24}\\b", RegexOption.IGNORE_CASE)
    private val HASH_ORDER_REGEX = Regex("#[A-Z0-9][A-Z0-9-]{4,20}\\b")
    private val CONTEXT_OTP_REGEX = Regex(
        "(?i)((?:verification\\s+code|security\\s+code|one[-\\s]?time\\s+password|otp|pin|passcode|code|验证码|校验码|动态码|確認コード|認証コード|인증번호)\\s*(?:is|为|是|:|：)?\\s*)([A-Z0-9]{4,8})(?!\\w)"
    )
    private val CONTEXT_ORDER_REGEX = Regex(
        "(?i)((?:order(?:\\s+(?:no|number|id))?|tracking(?:\\s+(?:no|number|id))?|invoice(?:\\s+(?:no|number|id))?|reference(?:\\s+(?:no|number|id))?|ticket(?:\\s+(?:no|number|id))?|订单(?:号|编号)?|运单(?:号|编号)?|单号|编号)\\s*(?:is|为|是|:|：|#)?\\s*)([A-Z0-9][A-Z0-9-]{5,24})(?!\\w)"
    )
    private val TRAILING_URL_PUNCT = setOf('.', ',', ';', ':', '!', '?', ')', ']', '}', '>', '\'', '"', '。', '，', '；')

    fun protect(input: String, explicitOtp: String? = null): ProtectedText {
        if (input.isEmpty()) return ProtectedText(input, "ZM", emptyMap())
        val prefix = pickPrefix(input)
        val tokens = linkedMapOf<String, String>()
        val reverse = mutableMapOf<String, String>()

        fun allocate(value: String): String {
            reverse[value]?.let { return it }
            val key = "[[${prefix}_${tokens.size}]]"
            tokens[key] = value
            reverse[value] = key
            return key
        }

        // Prevent already-inserted placeholders from matching later regexes.
        val placeholderGuard = Regex("\\[\\[${Regex.escape(prefix)}_\\d+]]")
        fun replaceOutsidePlaceholders(source: String, regex: Regex, transform: (MatchResult) -> String): String {
            val sb = StringBuilder(source.length)
            var cursor = 0
            for (guard in placeholderGuard.findAll(source)) {
                if (guard.range.first > cursor) {
                    sb.append(regex.replace(source.substring(cursor, guard.range.first), transform))
                }
                sb.append(guard.value)
                cursor = guard.range.last + 1
            }
            if (cursor < source.length) {
                sb.append(regex.replace(source.substring(cursor), transform))
            }
            return sb.toString()
        }

        var working = input

        // 1. Explicit extracted OTP (highest priority, exact match with word/digit boundary)
        val cleanOtp = explicitOtp?.trim()?.takeIf { it.length in 4..10 }
        if (cleanOtp != null) {
            val otpRegex = Regex("(?<![A-Za-z0-9])${Regex.escape(cleanOtp)}(?![A-Za-z0-9])")
            working = replaceOutsidePlaceholders(working, otpRegex) { allocate(it.value) }
        }

        // 2. URLs (strip trailing sentence punctuation)
        working = replaceOutsidePlaceholders(working, URL_REGEX) { match ->
            var url = match.value
            var suffix = ""
            while (url.isNotEmpty() && url.last() in TRAILING_URL_PUNCT) {
                suffix = url.last() + suffix
                url = url.dropLast(1)
            }
            if (url.length >= 6) allocate(url) + suffix else match.value
        }

        // 3. Email addresses
        working = replaceOutsidePlaceholders(working, EMAIL_REGEX) { allocate(it.value) }

        // 4. UUIDs
        working = replaceOutsidePlaceholders(working, UUID_REGEX) { allocate(it.value) }

        // 5. Prefixed order/invoice/tracking codes and #123456 tokens
        working = replaceOutsidePlaceholders(working, LABELED_ID_REGEX) { allocate(it.value) }
        working = replaceOutsidePlaceholders(working, HASH_ORDER_REGEX) { match ->
            if (match.value.any { it.isDigit() }) allocate(match.value) else match.value
        }

        // 6. Contextual OTP / verification codes
        working = replaceOutsidePlaceholders(working, CONTEXT_OTP_REGEX) { match ->
            val label = match.groupValues[1]
            val code = match.groupValues[2]
            if (code.any { it.isDigit() }) label + allocate(code) else match.value
        }

        // 7. Contextual order / tracking numbers
        working = replaceOutsidePlaceholders(working, CONTEXT_ORDER_REGEX) { match ->
            val label = match.groupValues[1]
            val code = match.groupValues[2]
            if (code.any { it.isDigit() }) label + allocate(code) else match.value
        }

        return ProtectedText(working, prefix, tokens)
    }

    fun restore(translated: String, protected: ProtectedText): RestoreOutcome {
        if (!protected.hasTokens) {
            val stray = findPlaceholders(translated, protected.tokenPrefix)
            return RestoreOutcome(
                text = translated,
                ok = stray.isEmpty(),
                unexpectedTokens = stray
            )
        }
        val missing = mutableListOf<String>()
        val duplicated = mutableListOf<String>()
        var output = translated

        for ((placeholder, original) in protected.tokens) {
            val count = countOccurrences(output, placeholder)
            when {
                count == 0 -> missing += placeholder
                count > 1 -> duplicated += placeholder
                else -> output = output.replace(placeholder, original)
            }
        }

        // Check for any remaining or mutated placeholder tokens using the same prefix.
        val leftover = findPlaceholders(output, protected.tokenPrefix)
        val ok = missing.isEmpty() && duplicated.isEmpty() && leftover.isEmpty()
        return RestoreOutcome(
            text = output,
            ok = ok,
            missingTokens = missing,
            duplicatedTokens = duplicated,
            unexpectedTokens = leftover
        )
    }

    data class TextSegment(
        val text: String,
        val isProtected: Boolean
    )

    /**
     * Splits text into ordered segments where URLs, emails, OTPs, order/tracking numbers, and UUIDs
     * are marked `isProtected = true` so offline engines (like ML Kit) NEVER see or rewrite them
     * (preventing mutations such as `https://` -> `https：//`).
     */
    fun splitPreservingTokens(input: String, explicitOtp: String? = null): List<TextSegment> {
        if (input.isEmpty()) return emptyList()
        val protected = protect(input, explicitOtp)
        if (!protected.hasTokens) return listOf(TextSegment(input, isProtected = false))

        val placeholderRegex = Regex("\\[\\[${Regex.escape(protected.tokenPrefix)}_\\d+]]")
        val segments = mutableListOf<TextSegment>()
        var cursor = 0
        for (match in placeholderRegex.findAll(protected.text)) {
            if (match.range.first > cursor) {
                segments += TextSegment(protected.text.substring(cursor, match.range.first), isProtected = false)
            }
            val original = protected.tokens[match.value]
            if (original != null) {
                segments += TextSegment(original, isProtected = true)
            } else {
                segments += TextSegment(match.value, isProtected = false)
            }
            cursor = match.range.last + 1
        }
        if (cursor < protected.text.length) {
            segments += TextSegment(protected.text.substring(cursor), isProtected = false)
        }
        return segments
    }

    private fun pickPrefix(input: String): String {
        var candidate = "ZM"
        var n = 1
        while (input.contains("[[${candidate}_")) {
            candidate = "ZM$n"
            n++
        }
        return candidate
    }

    private fun countOccurrences(haystack: String, needle: String): Int {
        if (needle.isEmpty()) return 0
        var count = 0
        var idx = 0
        while (true) {
            val found = haystack.indexOf(needle, idx)
            if (found < 0) break
            count++
            idx = found + needle.length
        }
        return count
    }

    private fun findPlaceholders(text: String, prefix: String): List<String> =
        Regex("\\[\\[${Regex.escape(prefix)}_[^\\]]*]]").findAll(text).map { it.value }.toList()
}
