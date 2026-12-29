package com.zmail.core.otp

/**
 * Pure-Kotlin text normalization and HTML visible-text extraction for OTP recognition.
 * - Bounds input lengths (head + tail window for huge emails) so scanning is strictly bounded.
 * - Strips zero-width and bidi control characters so split codes like `083\u200B719` recover cleanly.
 * - Converts any Unicode decimal digit (fullwidth, Arabic-Indic, Persian, Devanagari, Bengali, Thai, etc.) to ASCII 0-9.
 * - Maps common Traditional Chinese OTP keywords to Simplified equivalents for matching.
 * - Drops HTML comments, scripts, styles, hidden CSS classes/rules/inline styles so hidden preheaders
 *   and CSS tricks cannot inject false-positive codes or concatenate unrelated numbers.
 *
 * All regexes avoid unescaped literal braces and variable-length lookbehinds for Android 14 ICU compatibility.
 */
internal object OtpNormalizer {
    data class HtmlExtraction(
        val visibleText: String,
        val strippedHiddenContent: Boolean
    )

    const val MAX_SUBJECT_CHARS = 512
    const val MAX_BODY_CHARS = 64_000
    private const val HEAD_CHARS = 32_000
    private const val TAIL_CHARS = 32_000
    const val MAX_HTML_CHARS = 256_000

    private val TRAD_TO_SIMP_PAIRS = listOf(
        "驗證碼" to "验证码",
        "校驗碼" to "校验码",
        "動態碼" to "动态码",
        "確認碼" to "确认码",
        "登入碼" to "登录码",
        "登錄碼" to "登录码",
        "一次性密碼" to "一次性密码",
        "臨時密碼" to "临时密码",
        "啟用碼" to "激活码",
        "簡訊" to "短信",
        "驗證號碼" to "验证号码",
        "驗證" to "验证",
        "號碼" to "号码",
        "認證碼" to "认证码",
        "訂單號" to "订单号",
        "訂單" to "订单",
        "單號" to "单号",
        "運單" to "运单",
        "快遞" to "快递",
        "金額" to "金额",
        "價格" to "价格",
        "電話" to "电话",
        "手機" to "手机",
        "郵編" to "邮编",
        "尾號" to "尾号",
        "發送失敗" to "发送失败",
        "無法發送" to "无法发送",
        "優惠碼" to "优惠码",
        "折扣碼" to "折扣码",
        "兌換碼" to "兑换码",
        "邀請碼" to "邀请码",
        "為" to "为",
        "請" to "请",
        "輸入" to "输入",
        "登入" to "登录"
    )

    private val NON_VISIBLE_TAGS = setOf(
        "script", "style", "head", "noscript", "template", "iframe", "frame", "frameset",
        "svg", "math", "object", "embed", "applet", "form", "input", "button", "select",
        "textarea", "meta", "link", "base", "title", "audio", "video", "canvas"
    )

    private val VOID_TAGS = setOf(
        "area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr"
    )

    private val BLOCK_TAGS = setOf(
        "p", "div", "section", "article", "header", "footer", "main", "aside", "nav",
        "h1", "h2", "h3", "h4", "h5", "h6", "li", "tr", "td", "th", "blockquote", "pre",
        "dd", "dt", "figcaption", "address", "hr", "table", "thead", "tbody", "tfoot",
        "ul", "ol", "br", "center"
    )

    private val HIDDEN_CLASS_NAMES = setOf(
        "preheader", "preview-text", "previewtext", "sr-only", "visually-hidden",
        "screen-reader-text", "screenreader-only", "hidden", "d-none", "visuallyhidden", "invisible"
    )

    private val HIDDEN_STYLE_REGEX = Regex(
        "(?i)(?:^|;)\\s*(?:" +
            "display\\s*:\\s*none" +
            "|visibility\\s*:\\s*hidden" +
            "|mso-hide\\s*:\\s*all" +
            "|opacity\\s*:\\s*0+(?:\\.0+)?\\s*(?:!important)?\\s*(?:;|$)" +
            "|font-size\\s*:\\s*0+(?:\\.0+)?(?:px|pt|em|rem|%)?\\s*(?:!important)?\\s*(?:;|$)" +
            "|text-indent\\s*:\\s*-\\d{3,}px" +
            "|max-height\\s*:\\s*0+(?:\\.0+)?(?:px|pt|em|rem|%)?\\s*(?:!important)?\\s*(?:;|$)" +
            ")"
    )
    private val HEIGHT_ZERO_REGEX = Regex(
        "(?i)(?:^|;)\\s*(?:max-)?height\\s*:\\s*0+(?:\\.0+)?(?:px|pt|em|rem|%)?\\s*(?:!important)?\\s*(?:;|$)"
    )
    private val CSS_COMMENT_REGEX = Regex("(?s)/\\*.*?\\*/")
    private val CSS_AT_MEDIA_REGEX = Regex("(?is)@media[^{]*\\{(?:[^{}]*\\{[^{}]*\\})*\\s*\\}")
    private val CSS_RULE_REGEX = Regex("([^{}@]+)\\{([^{}]*)\\}")
    private val SIMPLE_CLASS_ID_REGEX = Regex("^(?:[a-zA-Z][a-zA-Z0-9_-]*)?([.#])([a-zA-Z_-][a-zA-Z0-9_-]*)$")
    private val STYLE_TAG_REGEX = Regex("(?is)<style\\b[^>]*>(.*?)</style\\s*>")
    private val HTML_COMMENT_REGEX = Regex("(?s)<!--.*?-->")
    private val HTML_ENTITY_REGEX = Regex("&(?:#x([0-9a-fA-F]{1,6})|#(\\d{1,7})|([a-zA-Z][a-zA-Z0-9]{1,8}));")
    private val MULTI_SPACE_INLINE = Regex("[ \\t\\f\\u000B]+")

    fun boundText(raw: String?, maxChars: Int): String {
        if (raw.isNullOrEmpty()) return ""
        if (raw.length <= maxChars) return raw
        if (maxChars == MAX_BODY_CHARS) {
            return raw.substring(0, HEAD_CHARS) + "\n\n" + raw.substring(raw.length - TAIL_CHARS)
        }
        return raw.substring(0, maxChars)
    }

    /**
     * Normalizes a single text string for OTP matching:
     * - strips zero-width / soft-hyphen / bidi invisible chars
     * - converts Unicode decimal digits & fullwidth ASCII letters/colon/hyphen
     * - converts non-breaking/thin spaces to ASCII space
     * - keeps line breaks intact so quote segmentation still works
     */
    fun normalizeForMatch(raw: String): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            when {
                isZeroWidthOrInvisible(ch) -> {
                    // Drop invisibles so `083\u200B719` joins into `083719`.
                }
                ch == '\r' -> {
                    if (i + 1 < raw.length && raw[i + 1] == '\n') i++
                    sb.append('\n')
                }
                ch == '\u00A0' || ch == '\u2007' || ch == '\u2009' || ch == '\u202F' ||
                    ch == '\u1680' || ch == '\u205F' || ch == '\u3000' -> sb.append(' ')
                ch == '\uFF1A' -> sb.append(':')
                ch == '\uFF0D' || ch == '\u2010' || ch == '\u2011' || ch == '\u2012' || ch == '\u2013' -> sb.append('-')
                ch == '\uFF03' -> sb.append('#')
                ch == '\uFF05' -> sb.append('%')
                ch == '\uFF04' -> sb.append('$')
                ch == '\uFF0F' -> sb.append('/')
                ch == '\uFF1D' -> sb.append('=')
                ch in '\uFF21'..'\uFF3A' -> sb.append((ch.code - 0xFF21 + 'A'.code).toChar())
                ch in '\uFF41'..'\uFF5A' -> sb.append((ch.code - 0xFF41 + 'a'.code).toChar())
                ch == '\u2019' || ch == '\u2018' -> sb.append('\'')
                Character.getType(ch) == Character.DECIMAL_DIGIT_NUMBER.toInt() -> {
                    val d = Character.digit(ch, 10)
                    if (d in 0..9) sb.append(('0'.code + d).toChar()) else sb.append(ch)
                }
                else -> sb.append(ch)
            }
            i++
        }
        var out = sb.toString()
        if (containsTraditionalHint(out)) {
            for ((trad, simp) in TRAD_TO_SIMP_PAIRS) {
                if (trad in out) out = out.replace(trad, simp)
            }
        }
        return out
    }

    private fun isZeroWidthOrInvisible(ch: Char): Boolean {
        val code = ch.code
        return code == 0x00AD || // soft hyphen
            code in 0x200B..0x200F || // ZWSP, ZWNJ, ZWJ, LRM, RLM
            code in 0x202A..0x202E || // bidi embedding/override
            code in 0x2060..0x2064 || // word joiner & invisible operators
            code in 0x2066..0x2069 || // bidi isolates
            code == 0xFEFF // BOM / ZWNBSP
    }

    private fun containsTraditionalHint(s: String): Boolean {
        for (ch in s) {
            if (ch == '碼' || ch == '號' || ch == '驗' || ch == '證' || ch == '為' || ch == '單' || ch == '額' || ch == '電' || ch == '請' || ch == '輸' || ch == '登') {
                return true
            }
        }
        return false
    }

    private val HTML_TAG_HINT_REGEX = Regex(
        "(?i)</?(?:html|head|body|div|span|p|table|thead|tbody|tr|td|th|section|article|header|footer|main|aside|nav|h[1-6]|ul|ol|li|br|hr|script|style|noscript|template|iframe|blockquote|pre|font|center|a|details|summary|img|svg|math|object|embed|meta|link|form|input|button)\\b[^>]*>|<!--"
    )

    /** Returns true when input appears to contain HTML markup (without flagging plain `<addr@host>`). */
    fun looksLikeHtml(raw: String): Boolean {
        if ('<' !in raw) return false
        return HTML_TAG_HINT_REGEX.containsMatchIn(raw)
    }

    /**
     * Extracts visible text from email HTML using a bounded pure-Kotlin scanner.
     * - Strips HTML comments, scripts, styles, hidden elements (`display:none`, `visibility:hidden`,
     *   `opacity:0`, `font-size:0`, `max-height:0;overflow:hidden`, `text-indent:-999px`,
     *   `mso-hide:all`, `hidden`, `aria-hidden="true"`, hidden classes, and simple CSS hidden selectors).
     * - Separates tags with spaces/newlines so adjacent numbers never accidentally concatenate.
     * - Preserves single-character digit cells/spans separated by a single space so split-digit OTP
     *   boxes can still be recognized under strong authentication context.
     */
    fun extractVisibleTextFromHtml(rawHtml: String): String =
        extractVisibleTextFromHtmlDetailed(rawHtml).visibleText

    fun extractVisibleTextFromHtmlDetailed(rawHtml: String): HtmlExtraction {
        if (rawHtml.isEmpty()) return HtmlExtraction("", strippedHiddenContent = false)
        val bounded = if (rawHtml.length <= MAX_HTML_CHARS) {
            rawHtml
        } else {
            rawHtml.substring(0, MAX_HTML_CHARS / 2) + "\n" + rawHtml.substring(rawHtml.length - MAX_HTML_CHARS / 2)
        }
        val (hiddenClasses, hiddenIds) = collectHiddenCssSelectors(bounded)
        var strippedHidden = false
        val noComments = HTML_COMMENT_REGEX.replace(bounded) { m ->
            if (m.value.length > 7 && m.value.substring(4, m.value.length - 3).isNotBlank()) {
                strippedHidden = true
            }
            " "
        }

        val out = StringBuilder(minOf(noComments.length / 2, MAX_BODY_CHARS))
        val skipStack = ArrayDeque<String>()
        var i = 0
        val len = noComments.length
        while (i < len && out.length < MAX_BODY_CHARS + 4096) {
            val lt = noComments.indexOf('<', i)
            if (lt < 0) {
                if (skipStack.isEmpty()) {
                    appendDecodedText(out, noComments.substring(i))
                }
                break
            }
            if (lt > i && skipStack.isEmpty()) {
                appendDecodedText(out, noComments.substring(i, lt))
            }
            val gt = findTagEnd(noComments, lt + 1)
            if (gt < 0) {
                if (skipStack.isEmpty()) {
                    appendDecodedText(out, noComments.substring(lt))
                }
                break
            }
            val rawTag = noComments.substring(lt + 1, gt).trim()
            i = gt + 1
            if (rawTag.isEmpty() || rawTag[0] == '!' || rawTag[0] == '?') continue

            val isClosing = rawTag[0] == '/'
            val tagBody = if (isClosing) rawTag.substring(1).trim() else rawTag
            val isSelfClosing = !isClosing && tagBody.endsWith('/')
            val nameEnd = tagBody.indexOfFirst { it.isWhitespace() || it == '/' }.let { if (it < 0) tagBody.length else it }
            val tagName = tagBody.substring(0, nameEnd).lowercase()
            if (tagName.isEmpty()) continue

            if (isClosing) {
                if (skipStack.isNotEmpty() && skipStack.last() == tagName) {
                    skipStack.removeLast()
                } else if (skipStack.isNotEmpty() && tagName in skipStack) {
                    while (skipStack.isNotEmpty()) {
                        val popped = skipStack.removeLast()
                        if (popped == tagName) break
                    }
                } else if (skipStack.isEmpty()) {
                    if (tagName in BLOCK_TAGS) appendBreak(out, tagName)
                    else appendSeparatorSpace(out)
                }
                continue
            }

            if (skipStack.isNotEmpty()) {
                if (!isSelfClosing && tagName !in VOID_TAGS && tagName == skipStack.last()) {
                    skipStack.addLast(tagName)
                }
                continue
            }

            val attrs = if (nameEnd < tagBody.length) tagBody.substring(nameEnd) else ""
            val hiddenAttrOrStyle = isHiddenElement(tagName, attrs, hiddenClasses, hiddenIds)
            val nonVisible = tagName in NON_VISIBLE_TAGS || hiddenAttrOrStyle
            if (nonVisible) {
                if (hiddenAttrOrStyle || tagName in ACTIVE_HIDDEN_TAGS) {
                    strippedHidden = true
                }
                if (!isSelfClosing && tagName !in VOID_TAGS) {
                    skipStack.addLast(tagName)
                }
                continue
            }

            if (tagName == "br" || tagName == "hr") {
                out.append('\n')
            } else if (tagName in BLOCK_TAGS) {
                appendBreak(out, tagName)
            } else {
                // Separate inline elements so `<span>12</span><span>34</span>` becomes `12 34`
                // rather than fusing into `1234`.
                appendSeparatorSpace(out)
            }
        }
        val visible = out.toString()
            .split('\n')
            .map { MULTI_SPACE_INLINE.replace(it, " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        return HtmlExtraction(visibleText = visible, strippedHiddenContent = strippedHidden)
    }

    private val ACTIVE_HIDDEN_TAGS = setOf("script", "noscript", "template", "iframe", "object", "embed")

    private fun appendBreak(out: StringBuilder, tagName: String) {
        if (out.isEmpty()) return
        val last = out[out.length - 1]
        if (tagName == "td" || tagName == "th") {
            if (last != ' ' && last != '\n') out.append(' ')
        } else {
            if (last != '\n') out.append('\n')
        }
    }

    private fun appendSeparatorSpace(out: StringBuilder) {
        if (out.isEmpty()) return
        val last = out[out.length - 1]
        if (last != ' ' && last != '\n') out.append(' ')
    }

    private fun appendDecodedText(out: StringBuilder, raw: String) {
        if (raw.isEmpty()) return
        if ('&' !in raw) {
            out.append(raw)
            return
        }
        val decoded = HTML_ENTITY_REGEX.replace(raw) { m ->
            val hex = m.groupValues[1]
            val dec = m.groupValues[2]
            val named = m.groupValues[3].lowercase()
            when {
                hex.isNotEmpty() -> {
                    val cp = hex.toIntOrNull(16)
                    if (cp != null && cp in 1..0x10FFFF) String(Character.toChars(cp)) else " "
                }
                dec.isNotEmpty() -> {
                    val cp = dec.toIntOrNull(10)
                    if (cp != null && cp in 1..0x10FFFF) String(Character.toChars(cp)) else " "
                }
                named == "nbsp" -> " "
                named == "amp" -> "&"
                named == "lt" -> "<"
                named == "gt" -> ">"
                named == "quot" -> "\""
                named == "apos" -> "'"
                named == "ndash" -> "-"
                named == "mdash" -> "—"
                named == "zwj" || named == "zwnj" || named == "shy" || named == "lrm" || named == "rlm" -> ""
                else -> m.value
            }
        }
        out.append(decoded)
    }

    private fun findTagEnd(s: String, start: Int): Int {
        var i = start
        var quote: Char = 0.toChar()
        val limit = minOf(s.length, start + 4096)
        while (i < limit) {
            val ch = s[i]
            if (quote != 0.toChar()) {
                if (ch == quote) quote = 0.toChar()
            } else {
                if (ch == '"' || ch == '\'') quote = ch
                else if (ch == '>') return i
            }
            i++
        }
        return -1
    }

    private fun collectHiddenCssSelectors(html: String): Pair<Set<String>, Set<String>> {
        val classes = mutableSetOf<String>()
        val ids = mutableSetOf<String>()
        for (match in STYLE_TAG_REGEX.findAll(html)) {
            val css = match.groupValues[1]
                .replace(CSS_COMMENT_REGEX, " ")
                .replace(CSS_AT_MEDIA_REGEX, " ")
            for (rule in CSS_RULE_REGEX.findAll(css)) {
                val selectors = rule.groupValues[1]
                val decls = rule.groupValues[2].trim()
                if (!isHiddenStyleDeclaration(decls)) continue
                for (rawSel in selectors.split(',')) {
                    val m = SIMPLE_CLASS_ID_REGEX.matchEntire(rawSel.trim()) ?: continue
                    val sigil = m.groupValues[1]
                    val name = m.groupValues[2].lowercase()
                    if (sigil == ".") classes.add(name) else ids.add(name)
                }
            }
        }
        return classes to ids
    }

    private fun isHiddenElement(
        tagName: String,
        attrs: String,
        hiddenClasses: Set<String>,
        hiddenIds: Set<String>
    ): Boolean {
        if (tagName == "details" && !HAS_OPEN_ATTR.containsMatchIn(attrs.lowercase())) return true
        if (attrs.isBlank()) return false
        val lowerAttrs = attrs.lowercase()
        // Standalone boolean `hidden` attribute (not data-hidden or aria-hidden handled separately)
        if (HAS_HIDDEN_ATTR.containsMatchIn(lowerAttrs)) return true
        val ariaHidden = extractAttrValue(attrs, "aria-hidden")
        if (ariaHidden != null && ariaHidden.equals("true", ignoreCase = true)) return true
        val style = extractAttrValue(attrs, "style")
        if (style != null && isHiddenStyleDeclaration(style)) return true
        val classAttr = extractAttrValue(attrs, "class")
        if (classAttr != null) {
            for (cls in classAttr.split(WHITESPACE_SPLIT)) {
                val low = cls.lowercase()
                if (low in HIDDEN_CLASS_NAMES || low in hiddenClasses) return true
            }
        }
        val idAttr = extractAttrValue(attrs, "id")
        if (idAttr != null && idAttr.trim().lowercase() in hiddenIds) return true
        if (tagName == "details" && !HAS_OPEN_ATTR.containsMatchIn(lowerAttrs)) return true
        return false
    }

    private fun isHiddenStyleDeclaration(style: String): Boolean {
        if (style.isBlank()) return false
        if (HIDDEN_STYLE_REGEX.containsMatchIn(style)) return true
        if (style.contains("overflow", ignoreCase = true) &&
            style.contains("hidden", ignoreCase = true) &&
            HEIGHT_ZERO_REGEX.containsMatchIn(style)
        ) {
            return true
        }
        return false
    }

    private fun extractAttrValue(attrs: String, name: String): String? {
        val pattern = when (name) {
            "style" -> ATTR_STYLE
            "class" -> ATTR_CLASS
            "id" -> ATTR_ID
            "aria-hidden" -> ATTR_ARIA_HIDDEN
            else -> return null
        }
        val m = pattern.find(attrs) ?: return null
        return m.groupValues[1].ifEmpty { m.groupValues[2].ifEmpty { m.groupValues[3] } }.trim()
    }

    private val HAS_HIDDEN_ATTR = Regex("(?:^|\\s)hidden(?:\\s|=|$)")
    private val HAS_OPEN_ATTR = Regex("(?:^|\\s)open(?:\\s|=|$)")
    private val WHITESPACE_SPLIT = Regex("\\s+")
    private val ATTR_STYLE = Regex("(?is)(?:^|\\s)style\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'=<>`]+))")
    private val ATTR_CLASS = Regex("(?is)(?:^|\\s)class\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'=<>`]+))")
    private val ATTR_ID = Regex("(?is)(?:^|\\s)id\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'=<>`]+))")
    private val ATTR_ARIA_HIDDEN = Regex("(?is)(?:^|\\s)aria-hidden\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'=<>`]+))")
}
