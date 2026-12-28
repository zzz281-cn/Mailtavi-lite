package com.zmail.core.designsystem

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.zmail.core.model.MAIL_BODY_FONT_SIZE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MailTypographyTest {
    @Test fun theSameZoomMatchesNativePreviewAcrossDensities() {
        for (density in listOf(1f, 2.625f, 3.5f)) {
            for (fontScale in listOf(.85f, 1f, 1.3f, 1.7f, 2f)) {
                with(Density(density, fontScale)) {
                    val values = listOf(85, 100, 115, 130).map { percent ->
                        val zoom = mailBodyWebZoom(percent)
                        val cssSize = MAIL_BODY_FONT_SIZE.dp.toPx() * zoom / 100f
                        assertEquals(mailBodyTextSize(percent).toPx(), cssSize, 0.3f)
                        if (fontScale == 1f) assertEquals(percent, zoom)
                        zoom
                    }
                    assertTrue(values.zipWithNext().all { it.first < it.second })
                }
            }
        }
    }
}
