package com.zmail.core.otp

/**
 * Deterministic, zero-AI, local multilingual verification code extractor and scorer.
 *
 * Covers 32 distinct languages (Simplified and Traditional Chinese count as one).
 * Handles leading zeros, 4-8 digits, grouped/spaced/hyphenated digits, single-digit
 * HTML boxes, alphanumeric mixed codes, strict pure-uppercase alphabetic codes,
 * prefixed codes (e.g. Google `G-`), zero-width characters, fullwidth & Unicode
 * decimal digits, quoted/forwarded/expired de-prioritization, and long-email tails.
 *
 * All regexes avoid unescaped literal braces and variable-length lookbehinds for
 * Android 14 ICU compatibility and bounded linear-time execution.
 */
object OtpExtractor {
    /** Increment whenever extraction/scoring logic changes so local backfill re-evaluates caches. */
    const val ALGORITHM_VERSION = 2

    val SUPPORTED_LANGUAGE_COUNT: Int get() = OtpLanguages.SUPPORTED_LANGUAGE_COUNT

    data class OtpMatch(
        val code: String,
        val score: Int,
        val source: Source,
        val reason: String
    ) {
        enum class Source { SUBJECT, BODY }
    }

    private const val MIN_ACCEPT_SCORE = 28
    private const val SUBJECT_BONUS = 18
    private const val MAX_FALLBACK_DISTANCE = 220

    // Masking regexes: replace noise spans with spaces of equal length so indices stay intact.
    private val URL_MASK_REGEX = Regex("(?i)(?:https?://[^\\s<>\"'()\\[\\]]+|\\bwww\\.[a-z0-9-]+(?:\\.[a-z0-9-]+)+(?:/[^\\s<>\"'()\\[\\]]*)?)")
    private val EMAIL_MASK_REGEX = Regex("[A-Za-z0-9._%+\\-]{1,64}@[A-Za-z0-9.\\-]{1,253}\\.[A-Za-z]{2,24}")
    private val UUID_MASK_REGEX = Regex("\\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\b")
    private val ISO_DATE_MASK_REGEX = Regex("(?<![A-Za-z0-9])\\d{4}[-/.](?:0?[1-9]|1[0-2])[-/.](?:0?[1-9]|[12]\\d|3[01])(?![A-Za-z0-9])")
    private val DMY_DATE_MASK_REGEX = Regex("(?<![A-Za-z0-9])(?:0?[1-9]|[12]\\d|3[01])[-/.](?:0?[1-9]|1[0-2])[-/.]\\d{4}(?![A-Za-z0-9])")
    private val TIME_MASK_REGEX = Regex("(?<![A-Za-z0-9])(?:[01]?\\d|2[0-3]):[0-5]\\d(?::[0-5]\\d)?(?![A-Za-z0-9])")
    private val PHONE_MASK_REGEX = Regex("(?<![A-Za-z0-9])(?:\\+\\d{1,3}[\\s.-]?)?(?:\\(\\d{2,4}\\)[\\s.-]?|\\d{2,4}[\\s.-])\\d{3,4}[\\s.-]\\d{3,4}(?![A-Za-z0-9])")
    private val INTL_PHONE_MASK_REGEX = Regex("(?<![A-Za-z0-9])\\+\\d{1,3}[\\s.-]?\\d{2,4}[\\s.-]?\\d{3,4}[\\s.-]?\\d{3,4}(?![A-Za-z0-9])")
    private val CURRENCY_MASK_REGEX = Regex("(?i)(?:[$€£¥￥₹₩]|\\b(?:usd|eur|gbp|rmb|cny|jpy|krw|hkd|twd|inr|try|rub|pln|sek|czk)\\b)\\s*\\d{1,3}(?:[,\\s]\\d{3})*(?:\\.\\d{1,2})?(?!\\d)|(?<![A-Za-z0-9])\\d{1,3}(?:[,\\s]\\d{3})*(?:\\.\\d{1,2})?\\s*(?:元|円|원|¥|￥|\\$|€|£|₹|₩|\\b(?:usd|eur|gbp|rmb|cny|jpy|krw|hkd|twd|inr)\\b)")
    private val PERCENT_MASK_REGEX = Regex("(?<![A-Za-z0-9])\\d{1,3}(?:\\.\\d+)?\\s*%")
    private val LONG_NUMBER_MASK_REGEX = Regex("(?<![A-Za-z0-9])\\d{9,}(?![A-Za-z0-9])")

    // Candidate token patterns run on already-masked normalized segments.
    // Prefixed OTP like G-083719 (single uppercase letter + hyphen + 4..8 digits).
    private val PREFIXED_CODE_REGEX = Regex("(?<![A-Za-z0-9.#/$-])([A-Za-z]-\\d{4,8})(?![A-Za-z0-9%])")
    // Grouped digits: 083 719, 083-719, 0837-1920, 08 37 19, 123 4567, 1234 567, or 4-8 single digits: 0 8 3 7 1 9.
    private val GROUPED_DIGIT_REGEX = Regex("(?<![A-Za-z0-9.#/$-])(?:(\\d{3,4}[ -]\\d{3,4})|(\\d{2}[ -]\\d{2}[ -]\\d{2})|(\\d(?:[ -]\\d){3,7}))(?![A-Za-z0-9%-]|\\.\\d)")
    // Plain 4..8 digits.
    private val PLAIN_DIGIT_REGEX = Regex("(?<![A-Za-z0-9.#/$-])(\\d{4,8})(?![A-Za-z0-9%-]|\\.\\d)")
    // Alphanumeric mixed 5..8 ASCII chars containing at least one digit and one letter.
    private val ALPHANUM_CODE_REGEX = Regex("(?<![A-Za-z0-9.#/$-])([A-Za-z0-9]{5,8})(?![A-Za-z0-9%-])")
    // Pure uppercase ASCII letters 5..8 chars (strictly gated by direct strong label + copula/colon + stopword filter).
    private val PURE_LETTER_REGEX = Regex("(?<![A-Za-z0-9.#/$-])([A-Z]{5,8})(?![A-Za-z0-9%-])")

    private val YEAR_REGEX = Regex("^(?:19\\d{2}|20\\d{2})$")
    private val FORWARD_HEADER_REGEX = Regex("(?i)(?:^-{3,}\\s*(?:original message|forwarded message|原始邮件|转发邮件)|^begin forwarded message|^from:\\s+.+sent:\\s+|^发件人\\s*[:：]|^on\\s+.{3,100}\\s+wrote\\s*:|^.{1,80}\\s*(?:写道|说)\\s*[:：]?\\s*$|^_{4,}$)")
    private val FORWARD_SUBJECT_REGEX = Regex("(?i)^\\s*(?:fwd?|转发|転送|전달|wg|tr|rv)\\s*[:：]")
    private val DIRECT_ACTION_EN_REGEX = Regex("(?i)\\b(?:use|enter|input|type)\\s+([A-Za-z]-\\d{4,8}|\\d{4,8}|\\d{3,4}[ -]\\d{3,4})\\s+(?:to|as\\s+your|for)\\s+(?:log\\s*-?\\s*in|sign\\s*-?\\s*in|verify|confirm|authenticate|access)")

    // Linear-time connector matching (zero nested quantifiers).
    private val CONNECTOR_WORDS = setOf(
        "is", "was", "are", "est", "es", "é", "e", "è", "lautet", "ist", "to", "jest", "är", "ar",
        "je", "er", "on", "este", "az", "a", "adalah", "ialah", "ay", "là", "la",
        "هو", "الخاص", "بك", "شما", "شماست", "است", "הוא", "שלך", "है", "आपका", "คือ", "ของคุณ",
        "は", "です", "の", "为", "是", "如下", "는", "은", "이", "입니다", "예요", "이에요",
        "ваш", "це", "это", "your", "the", "de", "du", "d", "di", "von", "van", "of", "for",
        "el", "tu", "seu", "votre", "ihr", "il", "tuo", "twój", "uw", "din", "váš",
        "είναι", "ειναι", "হল", "হলো", "s", "를", "을", "로", "으로", "의"
    )
    private val CONNECTOR_SEP_REGEX = Regex("[\\s:：=\\-—·•,'’]+")

    // Immediate non-OTP label right before a candidate (hard reject).
    private val DIRECT_NEGATIVE_BEFORE_REGEX = Regex(
        "(?i)(?:" +
            "order(?:\\s+(?:no|number|id|#))?" +
            "|invoice(?:\\s+(?:no|number|id|#))?" +
            "|ticket(?:\\s+(?:no|number|id|#))?" +
            "|case(?:\\s+(?:no|number|id|#))?" +
            "|tracking(?:\\s+(?:no|number|id|#))?" +
            "|phone(?:\\s+(?:no|number))?|tel|telephone|fax|call|mobile" +
            "|zip(?:\\s+code)?|postal(?:\\s+code)?|postcode|port|ext" +
            "|price|amount|total|subtotal|fee|balance" +
            "|account\\s+ending\\s+in|card\\s+ending\\s+in|ending\\s+in|last\\s+(?:4|four)(?:\\s+digits)?" +
            "|pedido|factura|envío|teléfono|telefono|commande|facture|téléphone|bestellung|rechnung|telefon|ordine|fattura" +
            "|заказ|счёт|счет|замовлення|zamówienie|bestelling|sipariş|طلب|سفارش|הזמנה|ऑर्डर|คำสั่งซื้อ|đơn\\s+hàng|pesanan|beställning|objednávka" +
            "|订单号|订单编号|订单|单号|运单号|快递单号|物流单号|金额|总价|实付|电话|手机|邮编|端口|工单号|工单|发票号|发票|尾号|卡号" +
            "|주문\\s*번호|송장\\s*번호|전화\\s*번호|우편\\s*번호|결제\\s*금액|금액|끝자리" +
            "|注文番号|追跡番号|電話番号|郵便番号|金額|末尾" +
            "|[￥$€£₹₩#]" +
            "|\\b(?:usd|eur|gbp|rmb|cny|jpy|krw|hkd|twd|inr)\\b" +
            "|\\b(?:id|ref|sku|po|so|txn|inv|trk)\\s*[=:#-]" +
            ")\\s*[:：#=-]?\\s*$"
    )

    private val NEGATIVE_AFTER_REGEX = Regex(
        "(?i)^\\s*(?:" +
            "元|円|원|%|\\bpercent\\b|\\boff\\b" +
            "|\\b(?:usd|eur|gbp|rmb|cny|jpy|krw|hkd|twd|inr)\\b" +
            "|\\b(?:for|on)\\s+(?:the\\s+)?(?:your\\s+)?(?:order|summer\\s+sale|winter\\s+sale|flash\\s+sale|sale|purchase|discount|promo|offer|checkout)" +
            "|\\bto\\s+save\\b|\\bdiscount\\b|\\bsummer\\s+sale\\b|\\bflash\\s+sale\\b" +
            "|할인|프로모션|쿠폰|배송" +
            "|割引|クーポン|セール" +
            "|优惠|折扣|满减|立减" +
            ")"
    )

    private val DIRECT_PROMO_CONTEXT_REGEX = Regex(
        "(?i)(?:\\b(?:save|discount|coupon|voucher|promo(?:tion)?|summer\\s+sale|winter\\s+sale|flash\\s+sale|sale|offer|off|deal|product\\s+code|item\\s+code|referral|invite)\\b|상품\\s*코드|할인|쿠폰|프로모션|优惠|折扣|兑换|促销|クーポン|割引|descuento|cupón|cupon|desconto|cupom|réduction|rabatt|gutschein|sconto|скидка|промокод|знижка|rabat|korting|indirim|خصم|تخفیف|הנחה|छूट|ส่วนลด|giảm\\s+giá|diskon|diskaun|diskwento|sleva)"
    )

    private val STRONG_AUTH_LABEL_PATTERNS = OtpLanguages.STRONG_LABELS_SORTED.map { LabelToken(it, strong = true) }
    private val GENERIC_LABEL_PATTERNS = OtpLanguages.GENERIC_LABELS_SORTED.map { LabelToken(it, strong = false) }
    private val ACTION_PHRASE_PATTERNS = OtpLanguages.ACTION_PHRASES_SORTED

    private data class LabelToken(val text: String, val strong: Boolean)

    private data class LabelHit(
        val text: String,
        val start: Int,
        val end: Int,
        val strong: Boolean
    )

    private data class TextSegment(
        val text: String,
        val source: OtpMatch.Source,
        val isQuoted: Boolean,
        val isForwardedBody: Boolean,
        val baseIndex: Int
    )

    private data class Candidate(
        val code: String,
        val start: Int,
        val end: Int,
        val shape: Shape
    )

    private enum class Shape {
        PREFIXED,
        GROUPED_DIGITS,
        PLAIN_DIGITS,
        ALPHANUM_MIXED,
        PURE_LETTERS
    }

    /** Display-only helper for list/detail/notification/rule reads after storage & backfill. Zero parsing cost. */
    fun forDisplay(stored: String?): String? = stored?.trim()?.takeIf { it.isNotEmpty() }

    /** Legacy list helper preserved for compatibility: returns non-blank stored value, else extracts. */
    fun forList(stored: String?, subject: String?, preview: String?): String? =
        stored?.takeIf { it.isNotBlank() } ?: extract(subject, preview)

    /** Extract best verification code from subject and plain text body/preview. */
    fun extract(subject: String?, bodyText: String?): String? =
        extractDetailed(subject, bodyText, null)?.code

    /**
     * Extract best verification code preferring subject and visible HTML text
     * (hidden preheaders, display:none, opacity:0, script/style, etc. stripped).
     * When [rawHtml] stripped hidden content, [plainFallback] is NOT used so derived
     * plain-text/previews cannot re-introduce hidden decoys. Legitimate subject codes
     * and truly plain-text/multipart emails without hidden HTML are still extracted.
     */
    fun extractFromHtml(subject: String?, rawHtml: String?, plainFallback: String? = null): String? =
        extractDetailed(subject, plainFallback, rawHtml)?.code

    /** Detailed extraction returning winning candidate, score, source, and reason. */
    fun extractDetailed(subject: String?, bodyText: String?, bodyHtml: String? = null): OtpMatch? {
        val rawBody = when {
            !bodyHtml.isNullOrBlank() -> {
                val extracted = OtpNormalizer.extractVisibleTextFromHtmlDetailed(bodyHtml)
                when {
                    extracted.visibleText.isNotBlank() -> extracted.visibleText
                    extracted.strippedHiddenContent -> ""
                    else -> bodyText.orEmpty()
                }
            }
            !bodyText.isNullOrBlank() && OtpNormalizer.looksLikeHtml(bodyText) -> {
                OtpNormalizer.extractVisibleTextFromHtmlDetailed(bodyText).visibleText
            }
            else -> bodyText.orEmpty()
        }
        val normSubject = OtpNormalizer.normalizeForMatch(OtpNormalizer.boundText(subject, OtpNormalizer.MAX_SUBJECT_CHARS))
        val normBody = OtpNormalizer.normalizeForMatch(OtpNormalizer.boundText(rawBody, OtpNormalizer.MAX_BODY_CHARS))
        if (normSubject.isBlank() && normBody.isBlank()) return null

        val subjectIsForwarded = FORWARD_SUBJECT_REGEX.containsMatchIn(normSubject)
        val segments = buildList {
            if (normSubject.isNotBlank()) {
                add(
                    TextSegment(
                        text = normSubject,
                        source = OtpMatch.Source.SUBJECT,
                        isQuoted = false,
                        isForwardedBody = subjectIsForwarded,
                        baseIndex = 0
                    )
                )
            }
            if (normBody.isNotBlank()) {
                addAll(segmentBody(normBody, subjectIsForwarded))
            }
        }

        // Cross-segment fallback support: if subject ends with a strong OTP label and body starts with code
        // (e.g. Audit.java "预览距离": Subject="Verification code", Body="x"*160 + " 083719").
        var best: OtpMatch? = null
        var bestPriority = Int.MIN_VALUE

        fun consider(match: OtpMatch, positionTie: Int) {
            val existing = best
            if (existing == null || match.score > existing.score ||
                (match.score == existing.score && match.source == OtpMatch.Source.SUBJECT && existing.source == OtpMatch.Source.BODY) ||
                (match.score == existing.score && match.source == existing.source && positionTie < bestPriority)
            ) {
                best = match
                bestPriority = positionTie
            }
        }

        for (seg in segments) {
            val matches = scoreSegment(seg)
            for ((pos, m) in matches) {
                consider(m, seg.baseIndex + pos)
            }
        }

        // Cross-boundary subject -> first non-quoted body segment fallback when subject has a strong label
        // and no subject-local match was found (e.g., subject="Verification code", body="..." + " 083719").
        if (normSubject.isNotBlank() && normBody.isNotBlank()) {
            val subjectLabels = findLabels(normSubject.lowercase())
            val hasStrongSubjectLabel = subjectLabels.any { it.strong } &&
                !isUnavailableContext(normSubject.lowercase())
            if (hasStrongSubjectLabel && (best == null || best!!.score < 42)) {
                val firstMainSeg = segments.firstOrNull { it.source == OtpMatch.Source.BODY && !it.isQuoted }
                if (firstMainSeg != null) {
                    val tailPrefix = if (firstMainSeg.text.length > MAX_FALLBACK_DISTANCE + 40) {
                        firstMainSeg.text.substring(0, MAX_FALLBACK_DISTANCE + 40)
                    } else firstMainSeg.text
                    val maskedPrefix = maskNoise(tailPrefix)
                    val lowerPrefix = tailPrefix.lowercase()
                    if (!isUnavailableContext(lowerPrefix.take(40))) {
                        for (cand in extractCandidates(tailPrefix, maskedPrefix, allowPureLetters = false)) {
                            val dist = cand.start
                            if (dist > MAX_FALLBACK_DISTANCE) continue
                            if (isHardRejected(tailPrefix, lowerPrefix, cand, allowPromoCheck = true)) continue
                            var score = 34 - minOf(12, dist / 20) + shapeBonus(cand.shape, cand.code)
                            if (cand.shape == Shape.PLAIN_DIGITS && YEAR_REGEX.matches(cand.code)) score -= 50
                            if (firstMainSeg.isForwardedBody) score -= 20
                            if (hasOldMarkerBefore(lowerPrefix, cand.start)) score -= 40
                            if (score >= MIN_ACCEPT_SCORE) {
                                consider(
                                    OtpMatch(cand.code, score, OtpMatch.Source.BODY, "subject_label_body_fallback"),
                                    firstMainSeg.baseIndex + cand.start
                                )
                            }
                        }
                    }
                }
            }
        }

        return best?.takeIf { it.score >= MIN_ACCEPT_SCORE }
    }

    private fun segmentBody(body: String, subjectIsForwarded: Boolean): List<TextSegment> {
        val out = mutableListOf<TextSegment>()
        val mainBuf = StringBuilder()
        val quotedBuf = StringBuilder()
        var inQuoteBlock = false
        var inForwardBlock = subjectIsForwarded
        var mainStart = 0
        var quoteStart = 0
        var offset = 0

        val lines = body.split('\n')
        for (rawLine in lines) {
            val trimmed = rawLine.trimStart()
            val startsWithQuote = trimmed.startsWith('>')
            val isForwardHeader = FORWARD_HEADER_REGEX.containsMatchIn(trimmed)
            if (isForwardHeader) {
                inQuoteBlock = true
                inForwardBlock = true
            }

            if (startsWithQuote || inQuoteBlock) {
                val cleanedLine = if (startsWithQuote) trimmed.trimStart('>').trimStart() else rawLine
                if (quotedBuf.isEmpty()) quoteStart = offset
                quotedBuf.append(cleanedLine).append('\n')
            } else {
                // Detect inline ` > ` quote marker inside a single line (e.g. `code 083719 > 上次验证码：712345`).
                val inlineQuoteIdx = findInlineQuoteIndex(rawLine)
                if (inlineQuoteIdx >= 0) {
                    if (mainBuf.isEmpty()) mainStart = offset
                    mainBuf.append(rawLine.substring(0, inlineQuoteIdx)).append('\n')
                    if (quotedBuf.isEmpty()) quoteStart = offset + inlineQuoteIdx + 3
                    quotedBuf.append(rawLine.substring(inlineQuoteIdx + 3).trimStart()).append('\n')
                } else {
                    if (mainBuf.isEmpty()) mainStart = offset
                    mainBuf.append(rawLine).append('\n')
                }
            }
            offset += rawLine.length + 1
        }

        val mainText = mainBuf.toString().trim()
        if (mainText.isNotEmpty()) {
            out.add(TextSegment(mainText, OtpMatch.Source.BODY, isQuoted = false, isForwardedBody = subjectIsForwarded, baseIndex = mainStart))
        }
        val quotedText = quotedBuf.toString().trim()
        if (quotedText.isNotEmpty()) {
            out.add(TextSegment(quotedText, OtpMatch.Source.BODY, isQuoted = true, isForwardedBody = inForwardBlock, baseIndex = quoteStart))
        }
        return out
    }

    private fun findInlineQuoteIndex(line: String): Int {
        var idx = line.indexOf(" > ")
        while (idx >= 0) {
            val after = line.substring(idx + 3).lowercase()
            // Only treat as inline quote when the trailing part actually looks like a quoted message / label / old marker.
            if (after.contains(':') || after.contains("验证码") || after.contains("code") ||
                OtpLanguages.OLD_CODE_MARKERS.any { it in after }
            ) {
                return idx
            }
            idx = line.indexOf(" > ", idx + 3)
        }
        return -1
    }

    private fun scoreSegment(seg: TextSegment): List<Pair<Int, OtpMatch>> {
        val text = seg.text
        val lower = text.lowercase()
        val masked = maskNoise(text)
        val candidates = extractCandidates(text, masked, allowPureLetters = true)
        if (candidates.isEmpty()) return emptyList()
        val labels = findLabels(lower)

        val results = mutableListOf<Pair<Int, OtpMatch>>()
        val segPenalty = (if (seg.source == OtpMatch.Source.SUBJECT) SUBJECT_BONUS else 0) +
            (if (seg.isQuoted) -45 else 0) +
            (if (seg.isForwardedBody && !seg.isQuoted) -20 else 0)

        // Check direct English instruction form: "Use 083719 to log in"
        for (m in DIRECT_ACTION_EN_REGEX.findAll(masked)) {
            val rawCode = m.groupValues[1]
            val start = m.groups[1]?.range?.first ?: continue
            val normalized = rawCode.replace(" ", "").replace("-", "")
            val code = if (rawCode.length >= 2 && rawCode[1] == '-' && rawCode[0].isLetter()) rawCode.uppercase() else normalized
            val end = m.groups[1]?.range?.last?.plus(1) ?: continue
            val cand = Candidate(code, start, end, if (code.contains('-')) Shape.PREFIXED else Shape.PLAIN_DIGITS)
            if (!isHardRejected(text, lower, cand, allowPromoCheck = true)) {
                val score = 58 + segPenalty + shapeBonus(cand.shape, cand.code) +
                    (if (hasOldMarkerBefore(lower, start)) -40 else 0)
                if (score >= MIN_ACCEPT_SCORE) {
                    results.add(start to OtpMatch(code, score, seg.source, "direct_action_en"))
                }
            }
        }

        if (labels.isEmpty()) return results

        for (cand in candidates) {
            if (isHardRejected(text, lower, cand, allowPromoCheck = false)) continue

            var bestCandScore = Int.MIN_VALUE
            var bestReason = ""

            for (label in labels) {
                val distanceBefore = cand.start - label.end
                val distanceAfter = label.start - cand.end

                // Case A: Label directly before candidate (e.g. "Verification code is 083719", "인증 코드는 083719입니다", "OTP: 083-719").
                if (distanceBefore in 0..40) {
                    val between = text.substring(label.end, cand.start)
                    if (isDirectConnector(between)) {
                        val isPromo = isPromoContextNear(lower, label.start, cand.end)
                        if (!label.strong && isPromo) continue
                        if (cand.shape == Shape.PURE_LETTERS && !isPureLetterAllowed(label, between, cand.code)) continue
                        if (cand.shape == Shape.ALPHANUM_MIXED && !label.strong) continue

                        val base = if (label.strong) 60 else 42
                        val oldPenalty = if (hasOldMarkerBefore(lower, label.start) || hasOldMarkerBefore(lower, cand.start)) -40 else 0
                        val yearPenalty = if (cand.shape == Shape.PLAIN_DIGITS && YEAR_REGEX.matches(cand.code)) {
                            if (label.strong) -10 else -50
                        } else 0
                        val promoPenalty = if (isPromo) -35 else 0
                        val unavailPenalty = if (isUnavailableBetweenOrBefore(lower, label.start, cand.start)) -50 else 0
                        val prefixBonus = if (cand.shape == Shape.PREFIXED && cand.code.startsWith("G-")) 10 else 0
                        val actionBonus = if (hasActionPhraseNear(lower, label.start, cand.end)) 8 else 0

                        val score = base + segPenalty + shapeBonus(cand.shape, cand.code) +
                            prefixBonus + actionBonus + oldPenalty + yearPenalty + promoPenalty + unavailPenalty
                        if (score > bestCandScore) {
                            bestCandScore = score
                            bestReason = if (label.strong) "direct_strong_before" else "direct_generic_before"
                        }
                        continue
                    }
                }

                // Case B: Label directly after candidate (e.g. "083719 is your sign-in code", "083719 코드를 사용하여 로그인하세요", "083719 — ваш код для входа").
                if (distanceAfter in 0..40 && cand.shape != Shape.PURE_LETTERS) {
                    val between = text.substring(cand.end, label.start)
                    if (isDirectConnector(between)) {
                        val isPromo = isPromoContextNear(lower, cand.start, label.end)
                        if (!label.strong && isPromo) continue
                        if (cand.shape == Shape.ALPHANUM_MIXED && !label.strong) continue

                        val base = if (label.strong) 58 else 40
                        val oldPenalty = if (hasOldMarkerBefore(lower, cand.start)) -40 else 0
                        val yearPenalty = if (cand.shape == Shape.PLAIN_DIGITS && YEAR_REGEX.matches(cand.code)) {
                            if (label.strong) -10 else -50
                        } else 0
                        val promoPenalty = if (isPromo) -35 else 0
                        val prefixBonus = if (cand.shape == Shape.PREFIXED && cand.code.startsWith("G-")) 10 else 0
                        val actionBonus = if (hasActionPhraseNear(lower, cand.start, label.end)) 8 else 0

                        val score = base + segPenalty + shapeBonus(cand.shape, cand.code) +
                            prefixBonus + actionBonus + oldPenalty + yearPenalty + promoPenalty
                        if (score > bestCandScore) {
                            bestCandScore = score
                            bestReason = if (label.strong) "direct_strong_after" else "direct_generic_after"
                        }
                        continue
                    }
                }

                // Case C: Fallback proximity window (strong labels only, numeric/prefixed only, up to MAX_FALLBACK_DISTANCE chars).
                if (label.strong && cand.shape != Shape.PURE_LETTERS && cand.shape != Shape.ALPHANUM_MIXED) {
                    val dist = when {
                        distanceBefore in 1..MAX_FALLBACK_DISTANCE -> distanceBefore
                        distanceAfter in 1..48 -> distanceAfter
                        else -> continue
                    }
                    // Reject if an unavailable/failed marker immediately follows the label.
                    val betweenLow = if (distanceBefore > 0) {
                        lower.substring(label.end, minOf(lower.length, label.end + 40))
                    } else ""
                    if (isUnavailableContext(betweenLow)) continue
                    if (isPromoContextNear(lower, minOf(label.start, cand.start), maxOf(label.end, cand.end))) continue
                    val oldPenalty = if (hasOldMarkerBefore(lower, cand.start) || hasOldMarkerBefore(lower, label.start)) -40 else 0
                    val yearPenalty = if (cand.shape == Shape.PLAIN_DIGITS && YEAR_REGEX.matches(cand.code)) -50 else 0
                    val score = 34 - minOf(12, dist / 20) + segPenalty + shapeBonus(cand.shape, cand.code) + oldPenalty + yearPenalty
                    if (score > bestCandScore) {
                        bestCandScore = score
                        bestReason = "proximity_fallback"
                    }
                }
            }

            if (bestCandScore >= MIN_ACCEPT_SCORE) {
                results.add(cand.start to OtpMatch(cand.code, bestCandScore, seg.source, bestReason))
            }
        }

        return results
    }

    private fun isDirectConnector(between: String): Boolean {
        if (between.isEmpty()) return true
        if (between.length > 40) return false
        val tokens = between.lowercase().split(CONNECTOR_SEP_REGEX).filter { it.isNotEmpty() }
        if (tokens.size > 5) return false
        return tokens.all { it in CONNECTOR_WORDS }
    }

    private fun isPureLetterAllowed(label: LabelHit, between: String, code: String): Boolean {
        if (!label.strong) return false
        if (code.length !in 5..8) return false
        if (code in OtpLanguages.PURE_LETTER_STOPWORDS) return false
        val trimmedBetween = between.trim()
        // Require an explicit separator/copula (`:`, `=`, `is`, `为`, `是`, etc.), never plain whitespace alone.
        return trimmedBetween.isNotEmpty()
    }

    private fun shapeBonus(shape: Shape, code: String): Int = when (shape) {
        Shape.PREFIXED -> 8
        Shape.GROUPED_DIGITS -> when (code.length) {
            6 -> 7
            7, 8 -> 5
            else -> 3
        }
        Shape.PLAIN_DIGITS -> when (code.length) {
            6 -> 6
            5, 7, 8 -> 4
            else -> 2
        }
        Shape.ALPHANUM_MIXED -> 5
        Shape.PURE_LETTERS -> 2
    }

    private fun isHardRejected(text: String, lower: String, cand: Candidate, allowPromoCheck: Boolean): Boolean {
        val beforeStart = (cand.start - 40).coerceAtLeast(0)
        val before = lower.substring(beforeStart, cand.start)
        if (DIRECT_NEGATIVE_BEFORE_REGEX.containsMatchIn(before)) return true

        val afterEnd = (cand.end + 36).coerceAtMost(lower.length)
        val after = lower.substring(cand.end, afterEnd)
        if (NEGATIVE_AFTER_REGEX.containsMatchIn(after)) return true

        // Reject alphanumeric tokens that look like sizes, times, versions, or currencies.
        if (cand.shape == Shape.ALPHANUM_MIXED) {
            if (isNoiseAlphanum(cand.code)) return true
            if (DIRECT_PROMO_CONTEXT_REGEX.containsMatchIn(before) || DIRECT_PROMO_CONTEXT_REGEX.containsMatchIn(after)) return true
        }

        if (allowPromoCheck && (DIRECT_PROMO_CONTEXT_REGEX.containsMatchIn(before) || DIRECT_PROMO_CONTEXT_REGEX.containsMatchIn(after))) {
            return true
        }

        // Guard against URL query params even if URL scheme was omitted (e.g. `?id=834562`, `&code=123456`).
        if (cand.start > 0 && text[cand.start - 1] == '=') {
            val eqBefore = lower.substring((cand.start - 16).coerceAtLeast(0), cand.start - 1)
            if (eqBefore.endsWith("?id") || eqBefore.endsWith("&id") || eqBefore.endsWith("?code") || eqBefore.endsWith("&code") ||
                eqBefore.endsWith("?token") || eqBefore.endsWith("&token") || eqBefore.endsWith("?ref") || eqBefore.endsWith("&ref")
            ) {
                return true
            }
        }
        return false
    }

    private fun isNoiseAlphanum(code: String): Boolean {
        val upper = code.uppercase()
        if (upper.matches(Regex("^(?:V\\d+|IOS\\d+|WIN\\d+|API\\d+|UTF\\d+|HTTP\\d*|SHA\\d+|MD5|BASE\\d+)$"))) return true
        if (upper.matches(Regex("^\\d+(?:AM|PM|MB|GB|KB|TB|ML|KG|MG|CM|MM|PX|PT|EM|MS|SEC|MIN|HR|HRS|DAYS?)$"))) return true
        if (upper.matches(Regex("^(?:USD|EUR|GBP|RMB|CNY|JPY|KRW|HKD|TWD|INR)\\d+$"))) return true
        if (upper.matches(Regex("^\\d{1,2}(?:JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC)\\d{0,4}$"))) return true
        if (upper.startsWith("ORD") || upper.startsWith("INV") || upper.startsWith("TRK") || upper.startsWith("TXN")) return true
        return false
    }

    private fun isPromoContextNear(lower: String, spanStart: Int, spanEnd: Int): Boolean {
        val s = (spanStart - 32).coerceAtLeast(0)
        val e = (spanEnd + 48).coerceAtMost(lower.length)
        return DIRECT_PROMO_CONTEXT_REGEX.containsMatchIn(lower.substring(s, e))
    }

    private fun hasOldMarkerBefore(lower: String, idx: Int): Boolean {
        var s = (idx - 32).coerceAtLeast(0)
        // Stop at the nearest preceding sentence/line boundary so an earlier
        // "Previous expired code: 111222." sentence doesn't penalize a fresh code.
        for (i in idx - 1 downTo s) {
            val ch = lower[i]
            if (ch == '\n' || ch == '.' || ch == '!' || ch == '?' || ch == ';' || ch == '。' || ch == '！' || ch == '？' || ch == '；') {
                s = i + 1
                break
            }
        }
        if (s >= idx) return false
        val window = lower.substring(s, idx)
        return OtpLanguages.OLD_CODE_MARKERS.any { containsPhraseWithBoundary(window, it) }
    }

    private fun hasActionPhraseNear(lower: String, spanStart: Int, spanEnd: Int): Boolean {
        val s = (spanStart - 24).coerceAtLeast(0)
        val e = (spanEnd + 36).coerceAtMost(lower.length)
        val window = lower.substring(s, e)
        return ACTION_PHRASE_PATTERNS.any { containsPhraseWithBoundary(window, it) }
    }

    private fun isUnavailableContext(lower: String): Boolean =
        OtpLanguages.UNAVAILABLE_MARKERS.any { containsPhraseWithBoundary(lower, it) }

    private fun isUnavailableBetweenOrBefore(lower: String, labelStart: Int, candStart: Int): Boolean {
        val s = (labelStart - 24).coerceAtLeast(0)
        val window = lower.substring(s, candStart)
        return OtpLanguages.UNAVAILABLE_MARKERS.any { containsPhraseWithBoundary(window, it) }
    }

    private fun containsPhraseWithBoundary(haystack: String, phrase: String): Boolean {
        var idx = haystack.indexOf(phrase)
        while (idx >= 0) {
            val end = idx + phrase.length
            if (hasLabelBoundary(haystack, idx, end, phrase)) return true
            idx = haystack.indexOf(phrase, idx + 1)
        }
        return false
    }

    /**
     * Replaces URLs, emails, UUIDs, dates, times, phone numbers, currency amounts, percentages,
     * and 9+ digit runs with spaces of the exact same length so character indices remain valid.
     */
    private fun maskNoise(text: String): String {
        val hasAt = '@' in text
        val hasUrl = "://" in text || text.contains("www.", ignoreCase = true)
        var hasDigit = false
        for (ch in text) {
            if (ch in '0'..'9') {
                hasDigit = true
                break
            }
        }
        if (!hasAt && !hasUrl && !hasDigit) return text

        val chars = text.toCharArray()
        fun blank(regex: Regex) {
            for (m in regex.findAll(text)) {
                for (i in m.range.first..m.range.last) {
                    if (chars[i] != '\n') chars[i] = ' '
                }
            }
        }
        if (hasUrl) blank(URL_MASK_REGEX)
        if (hasAt) blank(EMAIL_MASK_REGEX)
        if (hasDigit) {
            if ('-' in text) blank(UUID_MASK_REGEX)
            blank(ISO_DATE_MASK_REGEX)
            blank(DMY_DATE_MASK_REGEX)
            if (':' in text) blank(TIME_MASK_REGEX)
            if ('+' in text) blank(INTL_PHONE_MASK_REGEX)
            blank(PHONE_MASK_REGEX)
            blank(CURRENCY_MASK_REGEX)
            if ('%' in text) blank(PERCENT_MASK_REGEX)
            blank(LONG_NUMBER_MASK_REGEX)
        }
        return String(chars)
    }

    private fun extractCandidates(original: String, masked: String, allowPureLetters: Boolean): List<Candidate> {
        val out = mutableListOf<Candidate>()
        val covered = BooleanArray(masked.length)

        fun claim(start: Int, end: Int): Boolean {
            for (i in start until end) if (covered[i]) return false
            for (i in start until end) covered[i] = true
            return true
        }

        // 1. Prefixed codes (e.g. G-083719)
        for (m in PREFIXED_CODE_REGEX.findAll(masked)) {
            val g = m.groups[1] ?: continue
            val raw = g.value
            val start = g.range.first
            val end = g.range.last + 1
            // Exclude common non-OTP single-letter prefixes adjacent to word/order chars (handled by lookbehind)
            if (claim(start, end)) {
                out.add(Candidate(raw.uppercase(), start, end, Shape.PREFIXED))
            }
        }

        // 2. Grouped digits (e.g. 083 719, 083-719, 0837-1920, 0 8 3 7 1 9)
        for (m in GROUPED_DIGIT_REGEX.findAll(masked)) {
            val g = m.groups[1] ?: m.groups[2] ?: m.groups[3] ?: continue
            val start = g.range.first
            val end = g.range.last + 1
            val digits = g.value.filter { it in '0'..'9' }
            if (digits.length !in 4..8) continue
            if (claim(start, end)) {
                out.add(Candidate(digits, start, end, Shape.GROUPED_DIGITS))
            }
        }

        // 3. Plain 4-8 digits
        for (m in PLAIN_DIGIT_REGEX.findAll(masked)) {
            val g = m.groups[1] ?: continue
            val start = g.range.first
            val end = g.range.last + 1
            if (claim(start, end)) {
                out.add(Candidate(g.value, start, end, Shape.PLAIN_DIGITS))
            }
        }

        // 4. Alphanumeric mixed (must have >=1 ASCII letter and >=1 ASCII digit)
        for (m in ALPHANUM_CODE_REGEX.findAll(masked)) {
            val g = m.groups[1] ?: continue
            val start = g.range.first
            val end = g.range.last + 1
            val token = g.value
            var hasDigit = false
            var hasLetter = false
            for (ch in token) {
                if (ch in '0'..'9') hasDigit = true
                else if ((ch in 'A'..'Z') || (ch in 'a'..'z')) hasLetter = true
            }
            if (!hasDigit || !hasLetter) continue
            // Require the candidate to contain no lowercase noise unless original matches
            val origToken = original.substring(start, end)
            if (claim(start, end)) {
                out.add(Candidate(origToken, start, end, Shape.ALPHANUM_MIXED))
            }
        }

        // 5. Pure uppercase letters (5..8 chars)
        if (allowPureLetters) {
            for (m in PURE_LETTER_REGEX.findAll(masked)) {
                val g = m.groups[1] ?: continue
                val start = g.range.first
                val end = g.range.last + 1
                val origToken = original.substring(start, end)
                if (origToken.any { it !in 'A'..'Z' }) continue
                if (origToken in OtpLanguages.PURE_LETTER_STOPWORDS) continue
                if (claim(start, end)) {
                    out.add(Candidate(origToken, start, end, Shape.PURE_LETTERS))
                }
            }
        }

        return out
    }

    /**
     * Finds all strong and generic OTP labels with strict word-boundary checks for Latin/Cyrillic/Greek
     * words so substrings like `otp` in `Hotpot` or `code` in `barcode` are NEVER matched.
     */
    private fun findLabels(lower: String): List<LabelHit> {
        val hits = mutableListOf<LabelHit>()
        val used = BooleanArray(lower.length)

        fun scanList(list: List<LabelToken>) {
            for (token in list) {
                val phrase = token.text
                var idx = lower.indexOf(phrase)
                while (idx >= 0) {
                    val end = idx + phrase.length
                    if (hasLabelBoundary(lower, idx, end, phrase)) {
                        var overlaps = false
                        for (i in idx until end) {
                            if (used[i]) {
                                overlaps = true
                                break
                            }
                        }
                        if (!overlaps) {
                            for (i in idx until end) used[i] = true
                            hits.add(LabelHit(phrase, idx, end, token.strong))
                        }
                    }
                    idx = lower.indexOf(phrase, idx + 1)
                }
            }
        }

        scanList(STRONG_AUTH_LABEL_PATTERNS)
        scanList(GENERIC_LABEL_PATTERNS)
        hits.sortBy { it.start }
        return hits
    }

    private fun hasLabelBoundary(lower: String, start: Int, end: Int, phrase: String): Boolean {
        val first = phrase[0]
        val last = phrase[phrase.length - 1]
        if (isWordBoundaryChar(first) && start > 0 && isWordBoundaryChar(lower[start - 1])) {
            return false
        }
        if (isWordBoundaryChar(last) && end < lower.length && isWordBoundaryChar(lower[end])) {
            return false
        }
        return true
    }

    /**
     * Returns true for scripts where word boundaries are required (Latin, Cyrillic, Greek, Arabic, Hebrew).
     * CJK, Hangul, Thai, and Devanagari may attach particles/punctuation directly to labels.
     */
    private fun isWordBoundaryChar(ch: Char): Boolean =
        (ch in 'a'..'z') || (ch in 'A'..'Z') || (ch in '0'..'9') ||
            (ch in '\u00C0'..'\u024F') || // Latin Extended
            (ch in '\u0370'..'\u03FF') || // Greek
            (ch in '\u0400'..'\u04FF') // Cyrillic
}
