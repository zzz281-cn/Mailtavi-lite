package com.zmail.core.security

import com.zmail.core.model.TranslationSourceText
import org.jsoup.Jsoup
import org.jsoup.nodes.Comment
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.security.MessageDigest

/**
 * Extracts ONLY visible text paragraphs from email HTML or plain text.
 * Never returns raw HTML, scripts, styles, hidden elements, comments, headers, or attachments.
 */
object TranslationTextExtractor {
    const val MAX_PARAGRAPHS = 120
    const val MAX_TOTAL_CHARS = 32_000

    private val NON_VISIBLE_TAGS = setOf(
        "script", "style", "head", "noscript", "template", "iframe", "frame", "frameset",
        "svg", "math", "object", "embed", "applet", "form", "input", "button", "select",
        "textarea", "meta", "link", "base", "title", "audio", "video", "canvas"
    )

    private val BLOCK_TAGS = setOf(
        "p", "div", "section", "article", "header", "footer", "main", "aside", "nav",
        "h1", "h2", "h3", "h4", "h5", "h6", "li", "tr", "blockquote", "pre", "dd", "dt",
        "figcaption", "address", "hr", "table", "ul", "ol"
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
    private val HIDDEN_CLASS_NAMES = setOf(
        "preheader", "preview-text", "previewtext", "sr-only", "visually-hidden",
        "screen-reader-text", "screenreader-only", "hidden", "d-none"
    )
    private val CSS_RULE_REGEX = Regex("([^{}@]+)\\{([^{}]*)\\}")
    private val CSS_AT_MEDIA_BLOCK_REGEX = Regex("(?is)@media[^{]*\\{(?:[^{}]*\\{[^{}]*\\})*\\s*\\}")
    private val CSS_COMMENT_REGEX = Regex("(?s)/\\*.*?\\*/")
    private val SIMPLE_SELECTOR_REGEX = Regex("^(?:[a-zA-Z][a-zA-Z0-9_-]*)?(?:[.#][a-zA-Z_-][a-zA-Z0-9_-]*)+$")

    private val MULTI_SPACE = Regex("[ \\t\\u00A0\\u200B\\uFEFF]+")
    private val ZERO_WIDTH = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\uFEFF]")

    fun extractFromHtml(
        rawHtml: String,
        subject: String,
        isPartialSource: Boolean = false
    ): TranslationSourceText {
        val cleanSubject = cleanLine(subject)
        val doc = Jsoup.parse(rawHtml)
        val hiddenSelectors = collectHiddenCssSelectors(doc)
        val body = doc.body()
        if (hiddenSelectors.isNotEmpty()) {
            for (sel in hiddenSelectors) {
                runCatching { body.select(sel).remove() }
            }
        }
        stripNonVisible(body)

        val rawParagraphs = mutableListOf<String>()
        val current = StringBuilder()

        fun flush() {
            val text = normalizeParagraph(current.toString())
            current.setLength(0)
            if (text.isNotEmpty()) rawParagraphs += text
        }

        fun walk(node: Node) {
            when (node) {
                is Comment -> return
                is TextNode -> {
                    val txt = node.text().replace(ZERO_WIDTH, "")
                    if (txt.isNotEmpty()) {
                        current.append(txt)
                    }
                }
                is Element -> {
                    val tag = node.normalName()
                    if (tag == "br") {
                        val trimmed = current.toString()
                        if (trimmed.endsWith("\n")) {
                            flush()
                        } else {
                            current.append('\n')
                        }
                        return
                    }
                    val isBlock = tag in BLOCK_TAGS
                    if (isBlock) flush()
                    for (child in node.childNodes()) {
                        walk(child)
                    }
                    if (isBlock) flush()
                }
            }
        }

        walk(body)
        flush()

        return buildSourceText(cleanSubject, rawParagraphs, isPartialSource)
    }

    fun extractFromPlainText(
        plainText: String,
        subject: String,
        isPartialSource: Boolean = false
    ): TranslationSourceText {
        val cleanSubject = cleanLine(subject)
        val normalized = plainText
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace(ZERO_WIDTH, "")
        // Prefer blank-line paragraph splitting; fall back to non-empty lines if single-line paragraphs dominate.
        val blocks = normalized.split(Regex("\\n\\s*\\n+"))
            .map { normalizeParagraph(it) }
            .filter { it.isNotEmpty() }
        return buildSourceText(cleanSubject, blocks, isPartialSource)
    }

    private fun collectHiddenCssSelectors(doc: org.jsoup.nodes.Document): Set<String> {
        val result = linkedSetOf<String>()
        val styles = doc.select("style")
        for (styleEl in styles) {
            // Ignore CSS comments and @media blocks (e.g., print/mobile/dark overrides) so visible text isn't dropped.
            val css = styleEl.data()
                .replace(CSS_COMMENT_REGEX, " ")
                .replace(CSS_AT_MEDIA_BLOCK_REGEX, " ")
            for (rule in CSS_RULE_REGEX.findAll(css)) {
                val selectorList = rule.groupValues[1]
                val decls = rule.groupValues[2].trim()
                val isHiddenRule = HIDDEN_STYLE_REGEX.containsMatchIn(decls) ||
                    (decls.contains("overflow", ignoreCase = true) &&
                        decls.contains("hidden", ignoreCase = true) &&
                        Regex("(?i)(?:^|;)\\s*(?:max-)?height\\s*:\\s*0+(?:\\.0+)?(?:px|pt|em|rem|%)?").containsMatchIn(decls))
                if (!isHiddenRule) continue
                for (rawSel in selectorList.split(',')) {
                    val sel = rawSel.trim()
                    if (sel.isNotEmpty() && SIMPLE_SELECTOR_REGEX.matches(sel)) {
                        result.add(sel)
                    }
                }
            }
        }
        return result
    }

    private fun stripNonVisible(root: Element) {
        val toRemove = mutableListOf<Node>()
        fun inspect(node: Node) {
            when (node) {
                is Comment -> toRemove.add(node)
                is Element -> {
                    val tag = node.normalName()
                    val classes = node.classNames()
                    val isHiddenClass = classes.any { it.lowercase() in HIDDEN_CLASS_NAMES }
                    val isHiddenAttr = node.hasAttr("hidden") ||
                        node.attr("aria-hidden").equals("true", ignoreCase = true) ||
                        isHiddenClass ||
                        (tag == "details" && !node.hasAttr("open"))
                    val isHiddenStyle = node.attr("style").let { style ->
                        style.isNotBlank() && (
                            HIDDEN_STYLE_REGEX.containsMatchIn(style) ||
                                (style.contains("overflow", ignoreCase = true) &&
                                    style.contains("hidden", ignoreCase = true) &&
                                    Regex("(?i)(?:^|;)\\s*(?:max-)?height\\s*:\\s*0+(?:\\.0+)?(?:px|pt|em|rem|%)?").containsMatchIn(style))
                            )
                    }
                    if (tag in NON_VISIBLE_TAGS || isHiddenAttr || isHiddenStyle) {
                        toRemove.add(node)
                        return
                    }
                    for (child in node.childNodes()) {
                        inspect(child)
                    }
                }
            }
        }
        inspect(root)
        toRemove.forEach { it.remove() }
    }

    private fun buildSourceText(
        subject: String,
        rawParagraphs: List<String>,
        isPartialSource: Boolean
    ): TranslationSourceText {
        var totalChars = subject.length
        var truncated = false
        val paragraphs = mutableListOf<String>()
        for (p in rawParagraphs) {
            if (paragraphs.size >= MAX_PARAGRAPHS) {
                truncated = true
                break
            }
            val remaining = MAX_TOTAL_CHARS - totalChars
            if (remaining <= 0) {
                truncated = true
                break
            }
            if (p.length <= remaining) {
                paragraphs += p
                totalChars += p.length
            } else {
                paragraphs += p.take(remaining).trimEnd()
                totalChars = MAX_TOTAL_CHARS
                truncated = true
                break
            }
        }
        val hash = computeHash(subject, paragraphs)
        return TranslationSourceText(
            subject = subject,
            paragraphs = paragraphs,
            contentHash = hash,
            isPartial = isPartialSource || truncated
        )
    }

    private fun cleanLine(raw: String): String =
        raw.replace(ZERO_WIDTH, "").replace(Regex("\\s+"), " ").trim()

    private fun normalizeParagraph(raw: String): String {
        val lines = raw.replace(ZERO_WIDTH, "")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .split('\n')
            .map { it.replace(MULTI_SPACE, " ").trim() }
            .filter { it.isNotEmpty() }
        return lines.joinToString("\n").trim()
    }

    fun computeHash(subject: String, paragraphs: List<String>): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(subject.toByteArray(Charsets.UTF_8))
        md.update(0.toByte())
        for (p in paragraphs) {
            md.update(p.toByteArray(Charsets.UTF_8))
            md.update(1.toByte())
        }
        return md.digest().joinToString("") { "%02x".format(it) }.take(24)
    }
}
