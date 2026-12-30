package com.zmail.core.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

val ZmailCardShape = RoundedCornerShape(21.dp)

@Composable
fun ZmailTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    compact: Boolean = false,
    titleContent: (@Composable RowScope.() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val colors = ZmailTheme.colors
    val narrow = compact && LocalConfiguration.current.screenWidthDp < 380
    val edge = when { narrow -> 10.dp; compact -> 14.dp; else -> 18.dp }
    val gap = when { narrow -> 4.dp; compact -> 6.dp; else -> 10.dp }
    val typography = MaterialTheme.typography
    val titleStyle = when {
        narrow -> typography.titleMedium
        compact -> typography.titleLarge
        else -> typography.headlineSmall
    }
    Row(modifier.fillMaxWidth().padding(horizontal = edge, vertical = if (compact) 8.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
        if (onBack != null) ZmailCircleIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回", onBack,
            containerColor = colors.card)
        leading?.invoke()
        if (titleContent != null) titleContent()
        else Text(title, style = titleStyle,
            color = colors.inkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        actions()
    }
}

@Composable
fun zmailAccentGradient(): Brush {
    val dark = ZmailTheme.colors.isDark
    return Brush.linearGradient(
        if (dark) listOf(Color(0xFF19356B), Color(0xFF203B84), Color(0xFF343688))
        else listOf(Color(0xFF1257D2), Color(0xFF2468EC), Color(0xFF5654DD))
    )
}

@Composable
fun ZmailBanner(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
    content: @Composable RowScope.() -> Unit
) {
    Surface(modifier = modifier, shape = RoundedCornerShape(16.dp), color = Color.Transparent) {
        Box(Modifier.fillMaxWidth().background(zmailAccentGradient())
            .then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick))) {
            Canvas(Modifier.matchParentSize()) {
                val center = Offset(size.width * .88f, size.height * 1.45f)
                for (i in 1..4) drawCircle(Color.White.copy(alpha = .095f),
                    size.height * (.35f + i * .26f), center, style = Stroke(1.dp.toPx()))
            }
            Row(
                Modifier.fillMaxWidth().padding(contentPadding),
                verticalAlignment = Alignment.CenterVertically,
                content = content
            )
        }
    }
}

@Composable
fun ZmailBrandPanel(
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    compact: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val scale = LocalMailLayout.current.fontScale
    ZmailBanner(
        modifier = modifier,
        onClick = onClick,
        contentPadding = if (compact) PaddingValues(horizontal = 10.dp, vertical = 6.dp)
        else PaddingValues(horizontal = 12.dp, vertical = 9.dp)
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val inlineCompact = compact && maxWidth >= (250 * scale).dp
            val stacked = !compact && maxWidth < (240 * scale).dp
            val actionChip: @Composable () -> Unit = {
                if (action != null && onClick != null) {
                    Row(Modifier.background(Color.White.copy(alpha = .18f), RoundedCornerShape(50))
                        .padding(start = 9.dp, end = 5.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(action, style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 1)
                        Icon(Icons.Rounded.ChevronRight, null, tint = Color.White, modifier = Modifier.size(14.dp))
                    }
                }
            }
            if (inlineCompact) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(Modifier.background(Color.White, RoundedCornerShape(8.dp)).padding(2.5.dp)) {
                        ZmailBrandMark(size = 20.dp)
                    }
                    Text(
                        title,
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        description,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = .86f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    actionChip()
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.background(Color.White, RoundedCornerShape(10.dp)).padding(3.dp)) {
                        ZmailBrandMark(size = if (compact) 22.dp else 28.dp)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            title,
                            style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            description,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = .88f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (stacked) actionChip()
                    }
                    if (!stacked) actionChip()
                }
            }
        }
    }
}

@Composable
fun RowScope.ZmailMetric(
    label: String,
    count: Int,
    selected: Boolean = false,
    alert: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val fg = if (selected) Color(0xFF174AB3) else Color.White
    val bg = when {
        selected -> Color.White
        alert && count > 0 -> Color.White.copy(alpha = .15f)
        else -> Color.Transparent
    }
    Surface(modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp), color = bg) {
        Column(Modifier.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 2.dp, vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(count.toString(), color = fg, style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Bold, maxLines = 1)
            Text(label, color = fg, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun ZmailIconTile(icon: ImageVector, tint: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(36.dp).background(tint.copy(alpha = .12f), RoundedCornerShape(11.dp)),
        contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(21.dp))
    }
}

@Composable
fun ZmailLinkRow(icon: ImageVector, tint: Color, title: String, value: String, onClick: () -> Unit) {
    val c = ZmailTheme.colors
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 61.dp)
        .padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        ZmailIconTile(icon, tint)
        Spacer(Modifier.width(13.dp))
        Text(title, color = c.inkPrimary, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(value, color = c.inkSecondary, style = MaterialTheme.typography.bodySmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 125.dp))
        Spacer(Modifier.width(5.dp))
        Icon(Icons.Rounded.ChevronRight, null, tint = c.inkMuted, modifier = Modifier.size(18.dp))
    }
}

@Composable
fun ZmailGroupTitle(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = ZmailTheme.colors.inkSecondary,
        modifier = Modifier.padding(start = 5.dp))
}

@Composable
fun ZmailLinkGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), color = ZmailTheme.colors.card, shape = ZmailCardShape) {
        Column(content = content)
    }
}

@Composable
fun ZmailSnackbarHost(state: SnackbarHostState) {
    SnackbarHost(state) { data ->
        Snackbar(
            snackbarData = data,
            shape = RoundedCornerShape(16.dp),
            containerColor = ZmailTheme.colors.inkPrimary,
            contentColor = ZmailTheme.colors.canvas,
            actionColor = if (ZmailTheme.colors.isDark) Color(0xFF174AB3) else Color(0xFFACCEFF)
        )
    }
}

@Composable
fun ZmailMessageEffect(message: String?, state: SnackbarHostState, consume: () -> Unit) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(message) {
        if (message == null) return@LaunchedEffect
        // Clear the one-shot event before navigating away can cancel the snackbar.
        consume()
        scope.launch { state.showSnackbar(message) }
    }
}
