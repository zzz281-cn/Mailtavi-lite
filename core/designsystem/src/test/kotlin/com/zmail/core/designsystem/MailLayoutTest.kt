package com.zmail.core.designsystem

import org.junit.Assert.*
import org.junit.Test

class MailLayoutTest {
    @Test fun phoneKeepsBottomNavigationAndSinglePane() {
        val phone = MailLayout(411, 890)
        assertEquals(0, phone.rail)
        assertFalse(phone.split)
        assertFalse(phone.dualSettings)
        assertFalse(phone.dualEditor)
        assertEquals(1, phone.accountColumns(30))
    }

    @Test fun narrowMultiWindowCollapsesTheReaderBeforeItGetsCramped() {
        assertEquals(80, MailLayout(600, 900).rail)
        assertFalse(MailLayout(799, 900).split)
        assertFalse(MailLayout(1024, 460).split)
        assertFalse(MailLayout(1024, 460).dualEditor)
    }

    @Test fun composeDoesNotOverlayTheListOnSmallPhonesOrDuplicateTheRail() {
        val phone = MailLayout(390, 866)
        assertFalse(phone.toolbarCompose || phone.compactInboxBar)
        assertTrue(MailLayout(320, 720, 1.3f).toolbarCompose)
        assertTrue(MailLayout(340, 710, 1.7f).shortSearchTitle)
        assertTrue(MailLayout(390, 866, 1.5f).toolbarCompose)
        assertTrue(MailLayout(520, 330).toolbarCompose)
        assertFalse(MailLayout(800, 410, 1.7f).toolbarCompose)
    }

    @Test fun portraitTabletUsesListDetailAndModalFolders() {
        val window = MailLayout(800, 1280)
        assertTrue(window.split && window.dualSettings && window.compactFilters)
        assertEquals(0, window.folders)
        assertFalse(window.dualEditor)
    }

    @Test fun desktopTabletKeepsFoldersAndBalancesColumns() {
        val window = MailLayout(1280, 800)
        assertTrue(window.folders > 0 && window.dualMaintenance && window.dualEditor)
        assertEquals(2, window.accountColumns(2))
        assertEquals(3, window.accountColumns(25))
    }

    @Test fun largeTextDefersExtraPanesUntilTheyFit() {
        val portrait = MailLayout(800, 1280, 1.5f)
        assertFalse(portrait.split)
        assertFalse(portrait.dualSettings)
        val medium = MailLayout(1160, 660, 1.5f)
        assertTrue(medium.split)
        assertEquals(0, medium.folders)
        val wide = MailLayout(1440, 900, 1.5f)
        assertTrue(wide.folders >= 310)
        assertEquals(2, MailLayout(1280, 800, 2f).accountColumns(9))
    }

    @Test fun shortWindowsAndExtraLargeTextUseCompactRail() {
        assertTrue(MailLayout(800, 400).compactRail)
        assertTrue(MailLayout(960, 540, 1.5f).compactRail)
        assertTrue(MailLayout(1280, 800, 2f).compactRail)
        assertFalse(MailLayout(1280, 800, 1.5f).compactRail)
    }

    @Test fun accountFiltersScrollWithResultsWhenHeightIsLimited() {
        assertTrue(MailLayout(840, 380, 2f).scrollAccountFilters)
        assertTrue(MailLayout(960, 600, 2f).scrollAccountFilters)
        assertFalse(MailLayout(960, 600).scrollAccountFilters)
        assertFalse(MailLayout(800, 1280, 2f).scrollAccountFilters)
    }

    @Test fun scaledPanesReserveReadingSpaceAtEveryBreakpoint() {
        for (scale in listOf(1.15f, 1.3f, 1.5f, 1.8f, 2f)) {
            for (width in 800..1800) {
                val layout = MailLayout(width, 800, scale)
                if (layout.split) {
                    assertTrue(layout.content - layout.folders - layout.list - 2 >= 380)
                    assertTrue(layout.list in 332..432)
                }
            }
        }
    }

    @Test fun splitNeverCrowdsOutTheReader() {
        for (width in 800..2000) {
            val layout = MailLayout(width, 800)
            assertTrue(layout.list in 332..432)
            assertTrue(layout.content - layout.folders - layout.list - 2 >= 380)
            assertEquals(width >= 1160, layout.folders > 0)
        }
    }
}
