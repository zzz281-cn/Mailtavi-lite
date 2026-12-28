package com.zmail.core.otp

/**
 * Deterministic, zero-AI verification code extractor for Chinese and English emails.
 */
object OtpExtractor {
    private val CN_KEYWORDS = listOf(
        "验证码", "校验码", "动态码", "安全码", "登录码", "确认码", "一次性密码", "临时密码", "激活码"
    )
    private val TRADITIONAL = listOf(
        "驗證碼", "校驗碼", "動態碼", "安全碼", "登入碼", "確認碼", "一次性密碼", "臨時密碼", "啟用碼"
    )
    private val EN_KEYWORDS = listOf(
        "verification code", "security code", "passcode", "one-time password",
        "one time password", "confirm code", "confirmation code", "login code",
        "auth code", "otp", "2fa code", "pin code"
    )

    private val DIRECT_PATTERNS = listOf(
        // Chinese: 验证码：123456 / 您的验证码为 482910 / 动态码: G-123456
        Regex("(?:验证码|校验码|动态码|安全码|登录码|确认码|一次性密码|激活码)\\s*(?:为|是|:|：|\\s)\\s*([A-Za-z]-?\\d{4,8}|\\d{4,8}|[A-Za-z0-9]{6,8})(?=[^A-Za-z0-9]|$)"),
        // Chinese reverse: 123456 为您的验证码
        Regex("(?:^|[^A-Za-z0-9])(\\d{4,8})(?:\\s*(?:为|是)?\\s*(?:您的|本次)?(?:验证码|校验码|动态码|安全码))"),
        // English: verification code: 123456 / OTP is 849201 / your code is 818283 / code is G-123456
        Regex("(?i)(?:verification\\s+code|security\\s+code|sign[- ]?in\\s+code|one[- ]time\\s+(?:password|passcode|code)|passcode|confirm(?:ation)?\\s+code|login\\s+code|auth\\s+code|2fa\\s+code|your\\s+code|use\\s+code|\\botp\\b)\\s*(?:is|:|=|\\s)\\s*([A-Za-z]-?\\d{4,8}|\\d{4,8})(?=[^A-Za-z0-9]|$)")
    )

    private val FALLBACK_CODE_TOKEN = Regex("(?<![A-Za-z0-9.#/$-])([A-Z]-?\\d{4,8}|\\d{4,8})(?![A-Za-z0-9%])")
    private val YEAR_REGEX = Regex("^(19\\d{2}|20\\d{2})$")
    private val NEGATIVE_CONTEXT_BEFORE = Regex("(?i)(?:order|invoice|ticket|phone|tel|fax|zip|postal|port|price|amount|usd|rmb|cny|订单|单号|金额|电话|手机|邮编|端口|￥|\\$)\\s*[:：#]?\\s*$")

    fun forList(stored: String?, subject: String?, preview: String?): String? =
        stored?.takeIf { it.isNotBlank() } ?: extract(subject, preview)

    fun extract(subject: String?, bodyText: String?): String? {
        var combined = buildString {
            if (!subject.isNullOrBlank()) append(subject).append('\n')
            if (!bodyText.isNullOrBlank()) append(bodyText.take(6000))
        }.trim()
        if (combined.isEmpty()) return null
        if ('碼' in combined) {
            TRADITIONAL.forEachIndexed { index, keyword ->
                combined = combined.replace(keyword, CN_KEYWORDS[index])
            }
            combined = combined.replace("登錄碼", "登录码").replace("為", "为")
        }

        for (pattern in DIRECT_PATTERNS) {
            val match = pattern.find(combined) ?: continue
            val candidate = match.groupValues[1].trim()
            if (isPlausibleOtp(candidate, combined, match.range.first)) {
                return candidate
            }
        }

        val lower = combined.lowercase()
        val hasKeyword = CN_KEYWORDS.any { it in combined } || EN_KEYWORDS.any { it in lower }
        if (!hasKeyword) return null

        // Look for standalone 4-8 digit codes within 120 chars after any keyword
        val keywordIndices = buildList {
            for (kw in CN_KEYWORDS) {
                var idx = combined.indexOf(kw)
                while (idx >= 0) {
                    add(idx)
                    idx = combined.indexOf(kw, idx + kw.length)
                }
            }
            for (kw in EN_KEYWORDS) {
                var idx = lower.indexOf(kw)
                while (idx >= 0) {
                    add(idx)
                    idx = lower.indexOf(kw, idx + kw.length)
                }
            }
        }

        for (kwIdx in keywordIndices) {
            val windowEnd = (kwIdx + 120).coerceAtMost(combined.length)
            val windowStart = (kwIdx - 24).coerceAtLeast(0)
            val snippet = combined.substring(windowStart, windowEnd)
            for (m in FALLBACK_CODE_TOKEN.findAll(snippet)) {
                val candidate = m.groupValues[1]
                val absStart = windowStart + m.range.first
                if (isPlausibleOtp(candidate, combined, absStart)) {
                    return candidate
                }
            }
        }

        return null
    }

    private fun isPlausibleOtp(candidate: String, fullText: String, startIndex: Int): Boolean {
        if (YEAR_REGEX.matches(candidate)) return false
        if (candidate.all { it.isLetter() }) return false
        if (candidate.length == 4 && candidate.startsWith("20") && candidate.toIntOrNull() in 2020..2035) {
            return false
        }
        val prefixStart = (startIndex - 24).coerceAtLeast(0)
        val before = fullText.substring(prefixStart, startIndex)
        if (NEGATIVE_CONTEXT_BEFORE.containsMatchIn(before)) return false
        return true
    }
}
