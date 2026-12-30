package com.zmail.feature.reader

/** All heights are measured inside the reader after its toolbar and reply bar. */
internal class ReaderLayout(
    height: Int,
    scale: Float,
    hasThread: Boolean,
    hasTools: Boolean,
    hasAttachments: Boolean,
    val toolbarSummary: Boolean = false
) {
    val spacing = 6
    private val extra = ((scale - 1f).coerceIn(0f, 1f) * 80).toInt()
    private val threadHeight = if (hasThread) 36 + extra / 3 else 0
    private val toolsHeight = if (hasTools) 42 else 0
    private val attachmentHeight = if (hasAttachments) 52 + extra / 4 + spacing else 0
    private val senderHeight = 64 + extra / 2
    // Budget from the measured pane. Keep the sender and retry action visible first,
    // then the privacy/OTP controls, then the conversation strip. Overflow goes to details.
    private val bodyMinimum = (height * 2 / 5).coerceAtMost(260)
    private val budget = height - bodyMinimum - spacing
    val attachmentsInDetails = toolbarSummary || budget < senderHeight + attachmentHeight
    val headerLimit = if (toolbarSummary) 0 else
        (budget - if (attachmentsInDetails) 0 else attachmentHeight).coerceAtLeast(1)
    val summaryOnly = headerLimit < senderHeight
    val toolsInDetails = headerLimit < senderHeight + toolsHeight
    val threadInDetails = headerLimit < senderHeight + toolsHeight + threadHeight
    val compact = headerLimit < 150 + extra + threadHeight + toolsHeight
}

/** Fit a complete number of conversation chips in the measured space beside the count. */
internal class ThreadStripLayout(width: Int, scale: Float, count: Int) {
    val gap = 6
    val numbersOnly = width < 200 * scale
    private val minimumWidth = if (numbersOnly) 24 + 7 * (1 + count.toString().length) * scale else 101 * scale
    val slots = ((width + gap) / (minimumWidth + gap)).toInt().coerceIn(1, count.coerceAtLeast(1))
    val chipWidth = ((width - (slots - 1) * gap) / slots).coerceAtLeast(1)
}

internal fun readerTitle(width: Int, scale: Float, split: Boolean, secondRow: Boolean): String {
    val actionsWidth = if (secondRow) 0 else (160 + 30 * scale).toInt()
    val available = width - 82 - actionsWidth - if (split) 44 else 0
    return if (available < 86 * scale) "阅读" else "邮件详情"
}

internal fun addressLabel(name: String, email: String): String {
    val label = name.trim()
    val address = email.trim()
    return when {
        address.isEmpty() -> label
        label.isEmpty() || label.equals(address, ignoreCase = true) -> address
        else -> "$label <$address>"
    }
}
