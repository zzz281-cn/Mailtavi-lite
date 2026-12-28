package com.zmail.core.designsystem

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zmail.core.model.MAIL_BODY_FONT_SIZE
import kotlin.math.roundToInt

fun mailBodyTextSize(zoom: Int): TextUnit = (MAIL_BODY_FONT_SIZE * zoom / 100f).sp

/** Use Compose's actual SP conversion so Android's nonlinear font scaling is applied once. */
fun Density.mailBodyWebZoom(zoom: Int): Int =
    (100f * mailBodyTextSize(zoom).toPx() / MAIL_BODY_FONT_SIZE.dp.toPx()).roundToInt().coerceAtLeast(1)
