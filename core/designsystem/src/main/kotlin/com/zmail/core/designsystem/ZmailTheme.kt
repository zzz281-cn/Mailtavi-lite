package com.zmail.core.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.zmail.core.model.ThemeMode

@Immutable
data class ZmailPalette(
    val isDark: Boolean,
    val canvas: Color,
    val card: Color,
    val cardBorder: Color,
    val surfaceSoft: Color,
    val primary: Color,
    val primarySoft: Color,
    val onPrimary: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val inkMuted: Color,
    val emerald: Color,
    val emeraldSoft: Color,
    val amber: Color,
    val amberSoft: Color,
    val indigo: Color,
    val indigoSoft: Color,
    val rose: Color,
    val roseSoft: Color
)

val PorcelainLightPalette = ZmailPalette(
    isDark = false,
    canvas = Color(0xFFF4F6FA),
    card = Color(0xFFFFFFFF),
    cardBorder = Color(0xFFE4E9F2),
    surfaceSoft = Color(0xFFEEF2F7),
    primary = Color(0xFF2563EB),
    primarySoft = Color(0xFFEAF1FF),
    onPrimary = Color(0xFFFFFFFF),
    inkPrimary = Color(0xFF0F172A),
    inkSecondary = Color(0xFF475569),
    inkMuted = Color(0xFF94A3B8),
    emerald = Color(0xFF059669),
    emeraldSoft = Color(0xFFECFDF5),
    amber = Color(0xFFD97706),
    amberSoft = Color(0xFFFFFBEB),
    indigo = Color(0xFF4F46E5),
    indigoSoft = Color(0xFFEEF2FF),
    rose = Color(0xFFE11D48),
    roseSoft = Color(0xFFFFF1F2)
)

val ObsidianDarkPalette = ZmailPalette(
    isDark = true,
    canvas = Color(0xFF0B0F17),
    card = Color(0xFF131A26),
    cardBorder = Color(0xFF1F2937),
    surfaceSoft = Color(0xFF1B2433),
    primary = Color(0xFF60A5FA),
    primarySoft = Color(0xFF172554),
    onPrimary = Color(0xFF0B1120),
    inkPrimary = Color(0xFFF8FAFC),
    inkSecondary = Color(0xFF94A3B8),
    inkMuted = Color(0xFF64748B),
    emerald = Color(0xFF34D399),
    emeraldSoft = Color(0xFF064E3B),
    amber = Color(0xFFFBBF24),
    amberSoft = Color(0xFF451A03),
    indigo = Color(0xFF818CF8),
    indigoSoft = Color(0xFF1E1B4B),
    rose = Color(0xFFFB7185),
    roseSoft = Color(0xFF4C0519)
)

val LocalZmailColors = staticCompositionLocalOf { PorcelainLightPalette }

object ZmailTheme {
    val colors: ZmailPalette
        @Composable get() = LocalZmailColors.current
}

private val ZmailTypography = Typography(
    headlineSmall = TextStyle(
        fontSize = 24.sp,
        lineHeight = 30.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.5).sp
    ),
    titleLarge = TextStyle(
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.3).sp
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.15).sp
    ),
    titleSmall = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold
    ),
    bodyLarge = TextStyle(
        fontSize = 15.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Normal
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal
    ),
    bodySmall = TextStyle(
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Normal
    ),
    labelLarge = TextStyle(
        fontSize = 13.5.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium
    )
)

@Composable
fun ZmailDesignTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val palette = if (isDark) ObsidianDarkPalette else PorcelainLightPalette

    val colorScheme = if (isDark) {
        darkColorScheme(
            primary = palette.primary,
            onPrimary = palette.onPrimary,
            primaryContainer = palette.primarySoft,
            onPrimaryContainer = palette.primary,
            secondary = palette.inkSecondary,
            secondaryContainer = palette.surfaceSoft,
            onSecondaryContainer = palette.inkPrimary,
            background = palette.canvas,
            onBackground = palette.inkPrimary,
            surface = palette.card,
            onSurface = palette.inkPrimary,
            surfaceVariant = palette.surfaceSoft,
            onSurfaceVariant = palette.inkSecondary,
            surfaceContainerLowest = palette.card,
            surfaceContainerLow = palette.card,
            surfaceContainer = palette.card,
            surfaceContainerHigh = palette.surfaceSoft,
            surfaceContainerHighest = palette.surfaceSoft,
            outline = palette.cardBorder,
            outlineVariant = palette.cardBorder,
            error = palette.rose,
            errorContainer = palette.roseSoft,
            onErrorContainer = palette.rose
        )
    } else {
        lightColorScheme(
            primary = palette.primary,
            onPrimary = palette.onPrimary,
            primaryContainer = palette.primarySoft,
            onPrimaryContainer = palette.primary,
            secondary = palette.inkSecondary,
            secondaryContainer = palette.surfaceSoft,
            onSecondaryContainer = palette.inkPrimary,
            background = palette.canvas,
            onBackground = palette.inkPrimary,
            surface = palette.card,
            onSurface = palette.inkPrimary,
            surfaceVariant = palette.surfaceSoft,
            onSurfaceVariant = palette.inkSecondary,
            surfaceContainerLowest = palette.card,
            surfaceContainerLow = palette.card,
            surfaceContainer = palette.card,
            surfaceContainerHigh = palette.surfaceSoft,
            surfaceContainerHighest = palette.surfaceSoft,
            outline = palette.cardBorder,
            outlineVariant = palette.cardBorder,
            error = palette.rose,
            errorContainer = palette.roseSoft,
            onErrorContainer = palette.rose
        )
    }

    CompositionLocalProvider(LocalZmailColors provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = ZmailTypography,
            content = content
        )
    }
}
