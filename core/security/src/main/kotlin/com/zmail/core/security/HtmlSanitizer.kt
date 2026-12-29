package com.zmail.core.security

import com.zmail.core.model.MAIL_BODY_FONT_SIZE
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.safety.Safelist

data class SanitizedEmailHtml(
    val html: String,
    val plainText: String,
    val allowedLinks: List<String>,
    val remoteImageUrls: List<String>,
    val hasBlockedRemoteImages: Boolean
)

/**
 * Strict HTML sanitizer, resource rewriter, and no-JS trailing quote folder for untrusted email HTML.
 * - Strips scripts, iframes, objects, embeds, forms, event handlers, javascript:/vbscript: URLs.
 * - Rewrites outbound `<a href>` links to controlled `/link/<token>/<idx>` routes for secondary validation.
 * - Rewrites `cid:` inline images to `/cid/<token>/<cid>`.
 * - Blocks remote `http(s)` images unless explicitly allowed.
 * - Wraps trailing reply quotes in native `<details><summary>` (zero JavaScript).
 */
object HtmlSanitizer {
    const val BODY_ORIGIN = "https://zmail-body.internal"

    private val SAFE_LIST: Safelist = Safelist.relaxed()
        .addTags("details", "summary", "font", "center", "hr", "span", "div", "section", "header", "footer", "article", "style")
        .addAttributes(":all", "class", "style", "align", "valign", "dir", "lang", "title", "id")
        .addAttributes("img", "src", "alt", "width", "height", "border", "data-zmail-remote-src")
        .addAttributes("table", "width", "height", "border", "cellpadding", "cellspacing", "bgcolor")
        .addAttributes("td", "width", "height", "colspan", "rowspan", "bgcolor", "nowrap")
        .addAttributes("th", "width", "height", "colspan", "rowspan", "bgcolor", "nowrap")
        .addAttributes("font", "color", "face", "size")
        .addAttributes("a", "href", "target", "rel")
        .addProtocols("a", "href", "http", "https", "mailto")
        .addProtocols("img", "src", "http", "https", "cid", "data")
        .removeTags("script", "iframe", "frame", "frameset", "object", "embed", "applet", "form", "input", "button", "select", "textarea", "meta", "link", "base", "svg", "math")

    private val FORWARDED_SUBJECT_PREFIX = Regex("(?i)^\\s*(?:fwd?|转发)\\s*[:：]")
    private val FORWARDED_MARKER = Regex("(?i)(?:Forwarded message|转发邮件信息|Begin forwarded message)")
    private val QUOTE_HEADER_LINE = Regex("(?i)(?:^On\\s+.{4,120}\\s+wrote:\\s*$|^.{1,80}\\s*(?:写道|说)\\s*[:：]?\\s*$|^-{3,}\\s*(?:Original Message|原始邮件)\\s*-{3,}$)")
    private val DANGEROUS_STYLE_REGEX = Regex("(?i)(?:expression|url)\\s*\\(|javascript:|vbscript:|@import|\\\\[0-9a-f]{1,6}")

    fun sanitize(
        rawHtml: String,
        token: String,
        allowRemoteImages: Boolean = false,
        subject: String? = null
    ): SanitizedEmailHtml {
        val cleanedBody = Jsoup.clean(rawHtml, "", SAFE_LIST, Document.OutputSettings().prettyPrint(false))
        val doc = Jsoup.parseBodyFragment(cleanedBody)

        // Strip any dangerous CSS expressions / url(javascript:...)
        doc.select("[style]").forEach { el ->
            val sanitizedStyle = sanitizeInlineStyle(el.attr("style"))
            if (sanitizedStyle.isEmpty()) el.removeAttr("style") else el.attr("style", sanitizedStyle)
        }
        doc.select("style").forEach { styleEl ->
            val safeCss = sanitizeStyleSheet(styleEl.data())
            if (safeCss.isBlank()) styleEl.remove() else styleEl.html(safeCss.replace(Regex("(?i)</style"), ""))
        }

        // Remove any lingering on* attributes defensively
        doc.allElements.forEach { el ->
            val dangerousAttrs = el.attributes().map { it.key }.filter { it.startsWith("on", ignoreCase = true) }
            dangerousAttrs.forEach { el.removeAttr(it) }
        }

        val allowedLinks = mutableListOf<String>()
        doc.select("a[href]").forEach { a ->
            val href = a.attr("href").trim()
            if (isAllowedLink(href)) {
                val idx = allowedLinks.size
                allowedLinks += href
                a.attr("href", "$BODY_ORIGIN/link/$token/$idx")
                a.removeAttr("target")
                a.attr("rel", "noreferrer noopener")
            } else {
                a.removeAttr("href")
            }
        }

        val remoteImageUrls = mutableListOf<String>()
        var hasBlockedRemote = false
        doc.select("img").forEach { img ->
            val src = img.attr("src").trim()
            when {
                src.startsWith("cid:", ignoreCase = true) -> {
                    val cid = src.substring(4).trim().trim('<', '>')
                    img.attr("src", "$BODY_ORIGIN/cid/$token/$cid")
                }
                src.startsWith("data:image/", ignoreCase = true) -> {
                    // Reject SVG data URLs to prevent vector/script tricks
                    if (src.startsWith("data:image/svg", ignoreCase = true)) {
                        img.removeAttr("src")
                    }
                }
                src.startsWith("http://", ignoreCase = true) || src.startsWith("https://", ignoreCase = true) -> {
                    val idx = remoteImageUrls.size
                    remoteImageUrls += src
                    if (allowRemoteImages) {
                        img.attr("src", "$BODY_ORIGIN/remote/$token/$idx")
                    } else {
                        hasBlockedRemote = true
                        img.attr("data-zmail-remote-src", src)
                        img.removeAttr("src")
                        if (img.attr("alt").isBlank()) img.attr("alt", "[已阻止外部图片]")
                    }
                }
                else -> img.removeAttr("src")
            }
        }

        val plainText = TranslationTextExtractor.extractFromHtml(rawHtml, "")
            .paragraphs
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .trim()

        // Fold trailing quote block if safe
        val isForwarded = (subject != null && FORWARDED_SUBJECT_PREFIX.containsMatchIn(subject)) ||
            FORWARDED_MARKER.containsMatchIn(plainText.take(400))
        if (!isForwarded && rawHtml.length <= 2_000_000) {
            foldTrailingQuote(doc.body())
        }

        val fullHtml = wrapDocument(doc.body().html())
        return SanitizedEmailHtml(
            html = fullHtml,
            plainText = plainText,
            allowedLinks = allowedLinks,
            remoteImageUrls = remoteImageUrls,
            hasBlockedRemoteImages = hasBlockedRemote
        )
    }

    fun renderPlainTextToHtml(plainText: String, token: String): SanitizedEmailHtml {
        val escaped = org.jsoup.nodes.Entities.escape(plainText)
            .replace("\r\n", "\n")
            .replace("\r", "\n")
        val linkified = escaped.replace(Regex("https?://[^\\s<>&\"']+")) { m ->
            val url = m.value
            "<a href=\"$url\">$url</a>"
        }
        val html = "<pre style=\"white-space:pre-wrap;word-wrap:break-word;font-family:sans-serif;font-size:${MAIL_BODY_FONT_SIZE}px;line-height:1.55;\">$linkified</pre>"
        return sanitize(html, token, allowRemoteImages = false)
    }

    private fun foldTrailingQuote(body: Element) {
        val knownQuote = body.select("> .gmail_quote, > .gmail_extra, > .yahoo_quoted, > blockquote[type=cite], > #divRplyFwdMsg").lastOrNull()
        if (knownQuote != null && hasVisibleContentBefore(body, knownQuote) && !hasSignificantContentAfter(body, knownQuote)) {
            wrapInDetails(knownQuote)
            return
        }

        val children = body.children().toList()
        if (children.size < 2) return
        val lastEl = children.last()
        if (lastEl.tagName() == "blockquote") {
            val prev = children.getOrNull(children.size - 2)
            val prevText = prev?.text()?.trim().orEmpty()
            val isReplyHeader = QUOTE_HEADER_LINE.containsMatchIn(prevText)
            if (isReplyHeader && prev != null && hasVisibleContentBefore(body, prev)) {
                val details = Element("details").addClass("zmail-quote")
                details.appendElement("summary").text("显示引用内容")
                prev.before(details)
                details.appendChild(prev)
                details.appendChild(lastEl)
            }
        }
    }

    private fun wrapInDetails(quoteEl: Element) {
        val details = Element("details").addClass("zmail-quote")
        details.appendElement("summary").text("显示引用内容")
        quoteEl.before(details)
        details.appendChild(quoteEl)
    }

    private fun hasVisibleContentBefore(parent: Element, target: Element): Boolean {
        val nodes = parent.childNodes()
        for (node in nodes) {
            if (node === target) break
            if (node is Element && (node.text().isNotBlank() || node.selectFirst("img") != null)) return true
            if (node is org.jsoup.nodes.TextNode && node.text().isNotBlank()) return true
        }
        return false
    }

    private fun hasSignificantContentAfter(parent: Element, target: Element): Boolean {
        var passed = false
        for (node in parent.childNodes()) {
            if (!passed) {
                if (node === target) passed = true
                continue
            }
            if (node is Element && (node.text().isNotBlank() || node.selectFirst("img") != null)) return true
            if (node is org.jsoup.nodes.TextNode && node.text().isNotBlank()) return true
        }
        return false
    }

    private fun isAllowedLink(href: String): Boolean {
        val lower = href.lowercase()
        return lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("mailto:")
    }

    private fun sanitizeInlineStyle(style: String): String {
        if (DANGEROUS_STYLE_REGEX.containsMatchIn(style)) {
            return ""
        }
        return style
    }

    private fun sanitizeStyleSheet(css: String): String {
        var safe = css
        safe = safe.replace(Regex("(?i)@import[^;]*;?"), "")
        safe = safe.replace(Regex("(?i)expression\\s*\\([^)]*\\)"), "")
        safe = safe.replace(Regex("(?i)url\\s*\\([^)]*\\)"), "none")
        return safe
    }

    private fun wrapDocument(bodyContent: String): String = """
        <!DOCTYPE html>
        <html>
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=3.0" />
          <style>
            :root { color-scheme: light dark; }
            html, body {
              margin: 0;
              padding: 0;
              font-family: -apple-system, Roboto, "Noto Sans SC", sans-serif;
              font-size: ${MAIL_BODY_FONT_SIZE}px;
              line-height: 1.65;
              color: #0F172A;
              word-break: break-word;
              overflow-wrap: anywhere;
              background: transparent;
            }
            body { padding: 16px 18px 28px; }
            a { color: #2563EB; text-decoration: none; font-weight: 500; }
            a:hover { text-decoration: underline; }
            p { margin: 0 0 12px 0; }
            img { max-width: 100%; height: auto; border-radius: 8px; }
            img[data-zmail-remote-src] {
              display: inline-block;
              padding: 7px 12px;
              margin: 4px 0;
              border: 1px dashed #CBD5E1;
              background: #F8FAFC;
              border-radius: 10px;
              font-size: 12px;
              line-height: 1.4;
              color: #64748B;
            }
            table { max-width: 100%; }
            pre { white-space: pre-wrap; margin: 0 0 12px; font-size: inherit; }
            blockquote {
              margin: 10px 0;
              padding: 2px 0 2px 12px;
              border-left: 3px solid #CBD5E1;
              color: #64748B;
            }
            details.zmail-quote {
              margin-top: 18px;
              padding-top: 10px;
              border-top: 1px solid #E2E8F0;
            }
            details.zmail-quote summary {
              display: inline-block;
              list-style: none;
              cursor: pointer;
              font-size: 12px;
              font-weight: 500;
              color: #475569;
              background: #EEF2F7;
              padding: 5px 12px;
              border-radius: 999px;
              user-select: none;
            }
            details.zmail-quote[open] summary { margin-bottom: 10px; }
            @media (prefers-color-scheme: dark) {
              html, body { color: #E2E8F0; }
              a { color: #60A5FA; }
              img[data-zmail-remote-src] {
                border-color: #334155;
                background: #1E293B;
                color: #94A3B8;
              }
              blockquote { border-left-color: #334155; color: #94A3B8; }
              details.zmail-quote { border-top-color: #1F2937; }
              details.zmail-quote summary { color: #94A3B8; background: #1B2433; }
            }
          </style>
        </head>
        <body>$bodyContent</body>
        </html>
    """.trimIndent()
}
