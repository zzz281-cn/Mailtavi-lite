package com.zmail.core.designsystem

import androidx.compose.runtime.staticCompositionLocalOf

/** All dimensions are dp in the current window, not the device's native display. */
data class MailLayout(val width: Int, val height: Int, val fontScale: Float = 1f) {
    // Reserve extra text space before adding another pane. Never scale down system fonts.
    private val extra = ((fontScale - 1.15f).coerceIn(0f, .85f) * 100).toInt()
    val compactRail = height < 510 + extra || fontScale >= 1.8f
    val rail = if (width >= 600) 80 else 0
    val content = (width - rail).coerceAtLeast(0)
    val split = content >= 720 + 2 * extra && height >= 480 + extra
    val folderWidth = (252 + extra * 2).coerceAtMost(360)
    val folders = if (split && content >= 828 + folderWidth + 2 * extra) folderWidth else 0
    val list = if (split) ((content - folders) * 42 / 100).coerceIn(332 + extra, 432) else content
    val dualEditor = width >= 960 && height >= 540
    val dualSettings = content >= 720 + 2 * extra
    val dualMaintenance = content >= 900 + 2 * extra
    fun accountColumns(count: Int) = (content / (384 + extra)).coerceIn(1, count.coerceIn(1, 3))
    val scrollAccountFilters = height < 550 + extra
    val compactFilters = split && list < 380
    val toolbarCompose = rail == 0 && (list < 360 || height < 680 || fontScale > 1.25f)
    val compactInboxBar = compactFilters || toolbarCompose
    val shortSearchTitle = list < (if (toolbarCompose) 220 else 175) + 144 * fontScale
}

val LocalMailLayout = staticCompositionLocalOf { MailLayout(0, 0) }
