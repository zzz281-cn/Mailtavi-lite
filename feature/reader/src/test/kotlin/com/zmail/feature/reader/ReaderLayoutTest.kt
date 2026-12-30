package com.zmail.feature.reader

import org.junit.Assert.*
import org.junit.Test

class ReaderLayoutTest {
    @Test fun leavesReadingRoomForLongMessagesEvenAtLargeTextSizes() {
        for (size in listOf(1f, 1.3f, 1.5f, 2f)) {
            for (h in 120..1000 step 5) {
                for (flags in 0..7) {
                    val attachments = flags and 4 != 0
                    val layout = ReaderLayout(h, size, flags and 1 != 0, flags and 2 != 0, attachments)
                    val footer = if (!layout.attachmentsInDetails && attachments) 52 + layout.spacing else 0
                    val body = h - layout.headerLimit - layout.spacing - footer
                    assertTrue(body >= (h * 2 / 5).coerceAtMost(260))
                    assertTrue(layout.headerLimit >= 48)
                }
            }
        }
    }

    @Test fun portraitKeepsTheThreadAndLandscapeShowsTheSummary() {
        assertFalse(ReaderLayout(635, 1f, true, true, true).compact)
        assertFalse(ReaderLayout(498, 1.3f, true, false, true).summaryOnly)
        val smallPhone = ReaderLayout(494, 1.3f, true, true, true)
        assertTrue(smallPhone.compact)
        assertFalse(smallPhone.threadInDetails || smallPhone.toolsInDetails || smallPhone.attachmentsInDetails)
        val shortWindow = ReaderLayout(210, 1f, true, true, true, toolbarSummary = true)
        assertTrue(shortWindow.summaryOnly && shortWindow.attachmentsInDetails)
        assertEquals(0, shortWindow.headerLimit)
        assertEquals("阅读", readerTitle(320, 1.3f, false, false))
        assertEquals("邮件详情", readerTitle(390, 1f, false, false))
        assertEquals("邮件详情", readerTitle(350, 1.6f, false, true))
    }

    @Test fun threadStripAlwaysFitsWholeChips() {
        for (width in 140..600) for (scale in listOf(1f, 1.3f, 1.7f, 2f)) {
            val layout = ThreadStripLayout(width, scale, 10)
            val occupied = layout.slots * layout.chipWidth + (layout.slots - 1) * layout.gap
            assertTrue(occupied <= width && width - occupied < layout.slots)
            assertTrue(layout.slots in 1..10)
        }
        assertTrue(ThreadStripLayout(188, 1.3f, 10).numbersOnly)
        assertFalse(ThreadStripLayout(276, 1f, 10).numbersOnly)
    }

    @Test fun displayNamesNeverHideTheRecipientAddress() {
        assertEquals("测试组 <group@example.invalid>", addressLabel(" 测试组 ", "group@example.invalid"))
        assertEquals("user@example.invalid", addressLabel("", "user@example.invalid"))
        assertEquals("user@example.invalid", addressLabel("User@example.invalid", "user@example.invalid"))
        assertEquals("测试组", addressLabel("测试组", ""))
    }

    @Test fun compactPortraitBudgetKeepsSenderAndQuickToolsOutOfDetails() {
        val phone = ReaderLayout(height = 660, scale = 1f, hasThread = false, hasTools = true, hasAttachments = false)
        assertFalse(phone.summaryOnly)
        assertFalse(phone.toolsInDetails)
        assertEquals(6, phone.spacing)
    }

    @Test fun statusNoticeAndOverlayFollowPhaseSafely() {
        val idle = ReaderTranslationUiState(phase = ReaderTranslationPhase.Idle)
        assertFalse(idle.needsStatusNotice())
        assertNull(readerTranslatingOverlay(showTranslation = true, phase = ReaderTranslationPhase.Idle))
        assertNotNull(readerTranslatingOverlay(showTranslation = true, phase = ReaderTranslationPhase.Translating("t", 1, 2)))
        assertNull(readerTranslatingOverlay(showTranslation = false, phase = ReaderTranslationPhase.Translating("t", 1, 2)))
        val failed = ReaderTranslationUiState(
            phase = ReaderTranslationPhase.Failed(
                com.zmail.core.model.TranslationFailure.MissingModelPack(listOf("en"))
            )
        )
        assertTrue(failed.needsStatusNotice())
        val downloading = ReaderTranslationUiState(phase = ReaderTranslationPhase.DownloadingPack(listOf("en")))
        assertTrue(downloading.needsStatusNotice())
    }

    @Test fun translationPanelVisibilityAndDetailsSlotStayConsistentInLandscapeAndShortWindows() {
        assertFalse(readerTranslationPanelVisible(showTranslation = true, translationSettingsExpanded = false))
        assertTrue(readerTranslationPanelVisible(showTranslation = true, translationSettingsExpanded = true))
        assertFalse(readerTranslationPanelVisible(showTranslation = false, translationSettingsExpanded = true))

        val landscape = ReaderLayout(height = 220, scale = 1f, hasThread = false, hasTools = true, hasAttachments = false, toolbarSummary = true)
        assertTrue(toolsInDetailsSlot(toolbarSummary = true, layout = landscape))

        val shortWindow = ReaderLayout(height = 160, scale = 1f, hasThread = false, hasTools = true, hasAttachments = false, toolbarSummary = false)
        assertTrue(shortWindow.toolsInDetails)
        assertTrue(toolsInDetailsSlot(toolbarSummary = false, layout = shortWindow))

        val normalPhone = ReaderLayout(height = 660, scale = 1f, hasThread = false, hasTools = true, hasAttachments = false, toolbarSummary = false)
        assertFalse(normalPhone.toolsInDetails)
        assertFalse(toolsInDetailsSlot(toolbarSummary = false, layout = normalPhone))
    }
}
