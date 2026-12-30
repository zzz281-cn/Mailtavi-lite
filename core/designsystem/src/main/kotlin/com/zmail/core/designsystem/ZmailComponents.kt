package com.zmail.core.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.Icons
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected as semanticsSelected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp

private val AvatarPaletteLight = listOf(
    Color(0xFF2563EB) to Color(0xFFEAF1FF),
    Color(0xFF059669) to Color(0xFFECFDF5),
    Color(0xFFD97706) to Color(0xFFFFFBEB),
    Color(0xFF7C3AED) to Color(0xFFF3E8FF),
    Color(0xFFDB2777) to Color(0xFFFDF2F8),
    Color(0xFF0891B2) to Color(0xFFECFEFF),
    Color(0xFF4F46E5) to Color(0xFFEEF2FF),
    Color(0xFFEA580C) to Color(0xFFFFF7ED)
)

private val AvatarPaletteDark = listOf(
    Color(0xFF60A5FA) to Color(0xFF172554),
    Color(0xFF34D399) to Color(0xFF064E3B),
    Color(0xFFFBBF24) to Color(0xFF451A03),
    Color(0xFFC084FC) to Color(0xFF3B0764),
    Color(0xFFF472B6) to Color(0xFF500724),
    Color(0xFF22D3EE) to Color(0xFF164E63),
    Color(0xFF818CF8) to Color(0xFF1E1B4B),
    Color(0xFFFB923C) to Color(0xFF431407)
)

fun avatarAccentColor(seed: String, isDark: Boolean): Color {
    val list = if (isDark) AvatarPaletteDark else AvatarPaletteLight
    return list[Math.floorMod(seed.hashCode(), list.size)].first
}

@Composable
fun ZmailBrandMark(
    modifier: Modifier = Modifier,
    size: Dp = 36.dp
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF3B82F6), Color(0xFF1D4ED8)),
                start = Offset.Zero,
                end = Offset(w, h)
            ),
            cornerRadius = CornerRadius(w * 0.28f, h * 0.28f)
        )
        // Minimal envelope + Z fold
        val padX = w * 0.23f
        val padY = h * 0.30f
        val env = Path().apply {
            moveTo(padX, padY)
            lineTo(w - padX, padY)
            lineTo(w / 2f, h * 0.56f)
            close()
        }
        drawPath(
            path = env,
            color = Color.White,
            style = Stroke(width = w * 0.07f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(padX, padY),
            size = androidx.compose.ui.geometry.Size(w - padX * 2, h - padY * 2),
            cornerRadius = CornerRadius(w * 0.06f, h * 0.06f),
            style = Stroke(width = w * 0.065f)
        )
    }
}

@Composable
fun SenderAvatar(
    label: String,
    seed: String = label,
    size: Dp = 42.dp,
    showUnreadDot: Boolean = false
) {
    val colors = ZmailTheme.colors
    val palette = if (colors.isDark) AvatarPaletteDark else AvatarPaletteLight
    val pair = palette[Math.floorMod(seed.hashCode(), palette.size)]
    val initial = label.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "@"

    Box(modifier = Modifier.size(size)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(pair.second)
                .border(1.dp, pair.first.copy(alpha = 0.16f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initial,
                color = pair.first,
                fontWeight = FontWeight.Bold,
                fontSize = (size.value * 0.40f).sp
            )
        }
        if (showUnreadDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(11.dp)
                    .clip(CircleShape)
                    .background(colors.card)
                    .padding(1.8.dp)
                    .clip(CircleShape)
                    .background(colors.primary)
            )
        }
    }
}

@Composable
fun ZmailCircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = ZmailTheme.colors.inkPrimary,
    containerColor: Color = ZmailTheme.colors.surfaceSoft,
    size: Dp = 38.dp,
    border: BorderStroke? = if (containerColor == ZmailTheme.colors.card) {
        BorderStroke(1.dp, ZmailTheme.colors.cardBorder)
    } else {
        null
    }
) {
    Surface(
        modifier = modifier.size(size),
        shape = CircleShape,
        color = containerColor,
        border = border,
        onClick = onClick,
        enabled = enabled
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (enabled) tint else tint.copy(alpha = 0.4f),
                modifier = Modifier.size(if (size <= 34.dp) 18.dp else 20.dp)
            )
        }
    }
}

@Composable
fun zmailSwitchColors(): SwitchColors {
    val colors = ZmailTheme.colors
    return SwitchDefaults.colors(
        checkedThumbColor = colors.onPrimary,
        checkedTrackColor = colors.primary,
        checkedBorderColor = colors.primary,
        uncheckedThumbColor = colors.inkSecondary,
        uncheckedTrackColor = colors.surfaceSoft,
        uncheckedBorderColor = colors.cardBorder
    )
}

@Composable
fun ZmailSearchPill(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    val colors = ZmailTheme.colors
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp),
        shape = RoundedCornerShape(22.dp),
        color = colors.surfaceSoft,
        border = BorderStroke(1.dp, colors.cardBorder.copy(alpha = 0.7f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = colors.inkMuted,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.inkPrimary),
                    cursorBrush = SolidColor(colors.primary),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (value.isNotEmpty()) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "清除",
                    tint = colors.inkMuted,
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .clickable { onValueChange("") }
                )
            }
        }
    }
}

@Composable
fun ZmailPillBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis
) {
    Surface(
        modifier = modifier,
        shape = if (maxLines > 1) RoundedCornerShape(14.dp) else RoundedCornerShape(999.dp),
        color = containerColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(11.dp))
            }
            Text(
                text = text,
                color = contentColor,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = maxLines,
                overflow = overflow
            )
        }
    }
}

@Composable
fun ZmailFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selectedContainerColor: Color = ZmailTheme.colors.primary,
    selectedContentColor: Color = ZmailTheme.colors.onPrimary
) {
    val colors = ZmailTheme.colors
    val bg by animateColorAsState(if (selected) selectedContainerColor else colors.card, label = "pillBg")
    val fg by animateColorAsState(if (selected) selectedContentColor else colors.inkSecondary, label = "pillFg")
    val border by animateColorAsState(
        if (selected) selectedContainerColor else colors.cardBorder,
        label = "pillBorder"
    )

    Surface(
        modifier = modifier
            .heightIn(min = 34.dp)
            .semantics { this.semanticsSelected = selected },
        shape = RoundedCornerShape(999.dp),
        color = bg,
        border = BorderStroke(1.dp, border),
        onClick = onClick
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = fg,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
fun ZmailOtpCapsule(
    code: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    prominent: Boolean = false,
    copied: Boolean = false,
    copyFailed: Boolean = false
) {
    val colors = ZmailTheme.colors
    val bg by animateColorAsState(
        when {
            copyFailed -> colors.roseSoft
            copied -> colors.emeraldSoft
            else -> colors.primarySoft
        },
        label = "otpBg"
    )
    val accent by animateColorAsState(
        when {
            copyFailed -> colors.rose
            copied -> colors.emerald
            else -> colors.primary
        },
        label = "otpAccent"
    )
    val border by animateColorAsState(
        when {
            copyFailed -> colors.rose.copy(alpha = 0.38f)
            copied -> colors.emerald.copy(alpha = 0.42f)
            else -> colors.primary.copy(alpha = 0.20f)
        },
        label = "otpBorder"
    )
    val statusIcon = when {
        copyFailed -> Icons.Default.ErrorOutline
        copied -> Icons.Default.Check
        else -> Icons.Default.ContentCopy
    }
    if (prominent) {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = bg,
            border = BorderStroke(1.dp, border),
            onClick = onClick
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            copyFailed -> "复制失败，请重试"
                            copied -> "已复制验证码"
                            else -> "识别到验证码"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = accent
                    )
                    Text(
                        text = code,
                        style = TextStyle(
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.6.sp,
                            color = colors.inkPrimary,
                            fontFeatureSettings = "tnum"
                        )
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = accent
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            statusIcon,
                            contentDescription = null,
                            tint = colors.onPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = when {
                                copyFailed -> "重试"
                                copied -> "已复制"
                                else -> "复制"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onPrimary
                        )
                    }
                }
            }
        }
    } else {
        Surface(
            modifier = modifier.heightIn(min = 30.dp),
            shape = RoundedCornerShape(999.dp),
            color = bg,
            border = BorderStroke(1.dp, border),
            onClick = onClick
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    statusIcon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = when {
                        copyFailed -> "复制失败，点此重试"
                        copied -> "已复制  $code"
                        else -> "复制验证码  $code"
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun ZmailSegmentedTabs(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = ZmailTheme.colors
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp),
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceSoft,
        border = BorderStroke(1.dp, colors.cardBorder.copy(alpha = 0.65f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEachIndexed { idx, label ->
                val selected = idx == selectedIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 34.dp)
                        .then(
                            if (selected) Modifier
                                .shadow(if (colors.isDark) 0.dp else 1.5.dp, RoundedCornerShape(11.dp))
                                .border(
                                    1.dp,
                                    if (colors.isDark) colors.primary.copy(alpha = 0.55f)
                                    else colors.primary.copy(alpha = 0.24f),
                                    RoundedCornerShape(11.dp)
                                )
                            else Modifier
                        )
                        .clip(RoundedCornerShape(11.dp))
                        .background(
                            if (selected) (if (colors.isDark) colors.primarySoft else colors.card)
                            else Color.Transparent
                        )
                        .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(idx) })
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) colors.primary else colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun ZmailSectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = ZmailTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        if (!title.isNullOrBlank()) {
            ZmailGroupTitle(title)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
            Spacer(Modifier.height(8.dp))
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = ZmailCardShape,
            color = colors.card
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content
            )
        }
    }
}

@Composable
fun ZmailCleanTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 6,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailingIcon: (@Composable () -> Unit)? = null
) {
    val colors = ZmailTheme.colors
    TextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        placeholder = if (placeholder.isNotEmpty()) {
            { Text(placeholder, color = colors.inkMuted, style = MaterialTheme.typography.bodyMedium) }
        } else null,
        trailingIcon = trailingIcon,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        visualTransformation = visualTransformation,
        shape = RoundedCornerShape(14.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.surfaceSoft,
            unfocusedContainerColor = colors.surfaceSoft,
            disabledContainerColor = colors.surfaceSoft.copy(alpha = 0.6f),
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            focusedLabelColor = colors.primary,
            unfocusedLabelColor = colors.inkSecondary,
            cursorColor = colors.primary
        ),
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
fun ZmailEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    inset: Dp = 16.dp,
    actions: @Composable (() -> Unit)? = null
) {
    val colors = ZmailTheme.colors
    BoxWithConstraints(modifier = modifier.fillMaxSize().padding(horizontal = inset), contentAlignment = Alignment.Center) {
        val scrolling = if (constraints.hasBoundedHeight) Modifier.verticalScroll(rememberScrollState()) else Modifier
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().then(scrolling).background(colors.card, ZmailCardShape)
                .padding(horizontal = 18.dp, vertical = 24.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(colors.primarySoft),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.inkPrimary,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
                textAlign = TextAlign.Center
            )
            if (actions != null) {
                Spacer(Modifier.height(20.dp))
                actions()
            }
        }
    }
}

@Composable
fun ZmailDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 6.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = ZmailTheme.colors
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        offset = offset,
        shape = RoundedCornerShape(18.dp),
        containerColor = colors.card,
        tonalElevation = 0.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, colors.cardBorder),
        content = content
    )
}

@Composable
fun ZmailDropdownMenuItem(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    selected: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true
) {
    val colors = ZmailTheme.colors
    val contentColor = when {
        destructive -> colors.rose
        selected -> colors.primary
        else -> colors.inkPrimary
    }
    val iconColor = when {
        destructive -> colors.rose
        selected -> colors.primary
        else -> colors.inkSecondary
    }
    DropdownMenuItem(
        text = {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        onClick = onClick,
        modifier = modifier
            .padding(horizontal = 6.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) colors.primarySoft else Color.Transparent),
        leadingIcon = if (leadingIcon != null) {
            {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
        } else null,
        trailingIcon = if (selected) {
            {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
            }
        } else null,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        colors = MenuDefaults.itemColors(
            textColor = contentColor,
            leadingIconColor = iconColor,
            trailingIconColor = contentColor,
            disabledTextColor = colors.inkMuted,
            disabledLeadingIconColor = colors.inkMuted,
            disabledTrailingIconColor = colors.inkMuted
        )
    )
}

@Composable
fun ZmailDropdownDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        thickness = 1.dp,
        color = ZmailTheme.colors.cardBorder
    )
}

@Composable
fun ZmailModalWindow(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = ZmailTheme.colors.card,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = ZmailTheme.colors
    val maxHeight = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.85f).dp
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismissRequest,
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismissRequest
                    )
            )
            Surface(
                modifier = modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .heightIn(max = maxHeight),
                shape = RoundedCornerShape(24.dp),
                color = containerColor,
                border = BorderStroke(1.dp, colors.cardBorder),
                shadowElevation = 14.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp, bottom = 6.dp),
                    content = content
                )
            }
        }
    }
}
