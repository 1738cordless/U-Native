package org.unative.app.ui.theme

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
import org.unative.app.model.AppThemeMode

// Clean Wii / Wii U-inspired console palette (100% original, restrained, crisp)
val UNativeCyan = Color(0xFF00A0E4)
val UNativeCyanGlow = Color(0xFF3CD4FF)
val UNativeAzure = Color(0xFF0077C2)
val UNativeAccentGreen = Color(0xFF17A873)
val UNativeAmber = Color(0xFFE08C14)
val UNativeCoral = Color(0xFFD94A5C)
val UNativeViolet = Color(0xFF5C66E6)

@Immutable
data class UNativeExtraColors(
    val isDark: Boolean,
    val backdropTop: Color,
    val backdropBottom: Color,
    val backdropDotColor: Color,
    val glassCard: Color,
    val glassCardElevated: Color,
    val glassCardSubtle: Color,
    val glassBorder: Color,
    val glassHighlightTop: Color,
    val glassNavBar: Color,
    val pillBackground: Color,
    val tileFrame: Color,
    val tileSurface: Color,
    val emptySlotFill: Color,
    val emptySlotBorder: Color,
    val focusRingPrimary: Color,
    val focusRingOuterGlow: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accentPrimary: Color,
    val accentSuccess: Color,
    val accentWarning: Color,
    val accentDanger: Color,
    val divider: Color
)

private val DarkExtra = UNativeExtraColors(
    isDark = true,
    backdropTop = Color(0xFF10151E),
    backdropBottom = Color(0xFF161E2B),
    backdropDotColor = Color(0xFF1C2433),
    glassCard = Color(0xFF1A212E),
    glassCardElevated = Color(0xFF202838),
    glassCardSubtle = Color(0xFF151B26),
    glassBorder = Color(0xFF2D384D),
    glassHighlightTop = Color(0xFF3E4C66),
    glassNavBar = Color(0xFA171E2B),
    pillBackground = Color(0xF71E2636),
    tileFrame = Color(0xFF273144),
    tileSurface = Color(0xFF161C28),
    emptySlotFill = Color(0x501E2636),
    emptySlotBorder = Color(0x552E3A50),
    focusRingPrimary = Color(0xFF14CCFA),
    focusRingOuterGlow = Color(0xFF5CF4FF),
    textPrimary = Color(0xFFF3F6FB),
    textSecondary = Color(0xFF98A7BC),
    textMuted = Color(0xFF66768E),
    accentPrimary = Color(0xFF18C2EC),
    accentSuccess = Color(0xFF1DB47E),
    accentWarning = Color(0xFFE69A1E),
    accentDanger = Color(0xFFE5566A),
    divider = Color(0xFF273145)
)

private val LightExtra = UNativeExtraColors(
    isDark = false,
    // Studio-lit porcelain Wii / Wii U ceramic canvas
    backdropTop = Color(0xFFF8FAFC),
    backdropBottom = Color(0xFFEDF1F6),
    backdropDotColor = Color(0xFFE4E9F0),
    glassCard = Color(0xFFFFFFFF),
    glassCardElevated = Color(0xFFFFFFFF),
    glassCardSubtle = Color(0xFFF3F6FA),
    glassBorder = Color(0xFFD3DCE7),
    glassHighlightTop = Color(0xFFFFFFFF),
    glassNavBar = Color(0xFAFFFFFF),
    pillBackground = Color(0xFAFFFFFF),
    // Tactile porcelain recessed tile cushion
    tileFrame = Color(0xFFE4E9F0),
    tileSurface = Color(0xFFF3F6FA),
    emptySlotFill = Color(0x6CE3E8F0),
    emptySlotBorder = Color(0x75CFD8E5),
    focusRingPrimary = Color(0xFF00B4EA),
    focusRingOuterGlow = Color(0xFF4CF0FF),
    textPrimary = Color(0xFF1A222E),
    textSecondary = Color(0xFF5A6678),
    textMuted = Color(0xFF8B96A8),
    accentPrimary = Color(0xFF009CE0),
    accentSuccess = Color(0xFF149E6E),
    accentWarning = Color(0xFFD68410),
    accentDanger = Color(0xFFD43E52),
    divider = Color(0xFFDFE6EF)
)

val LocalUNativeColors = staticCompositionLocalOf { LightExtra }

private val DarkScheme = darkColorScheme(
    primary = UNativeCyanGlow,
    onPrimary = Color(0xFF04141F),
    primaryContainer = Color(0xFF16324A),
    onPrimaryContainer = Color(0xFFD4F2FF),
    secondary = UNativeAccentGreen,
    onSecondary = Color(0xFF041A12),
    background = Color(0xFF11151D),
    surface = Color(0xFF1B212E),
    surfaceVariant = Color(0xFF212938),
    onBackground = Color(0xFFF2F5FA),
    onSurface = Color(0xFFF2F5FA),
    onSurfaceVariant = Color(0xFF96A5BA),
    error = Color(0xFFEF5A6F),
    onError = Color.White
)

private val LightScheme = lightColorScheme(
    primary = UNativeCyan,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDF3FF),
    onPrimaryContainer = Color(0xFF00324A),
    secondary = UNativeAccentGreen,
    onSecondary = Color.White,
    background = Color(0xFFF8F9FB),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFF3F5F9),
    onBackground = Color(0xFF1D2430),
    onSurface = Color(0xFF1D2430),
    onSurfaceVariant = Color(0xFF5A6577),
    error = Color(0xFFD43E52),
    onError = Color.White
)

private val UNativeTypography = Typography(
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

@Composable
fun UNativeTheme(
    themeMode: AppThemeMode = AppThemeMode.LIGHT,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val extra = if (useDark) DarkExtra else LightExtra
    CompositionLocalProvider(LocalUNativeColors provides extra) {
        MaterialTheme(
            colorScheme = if (useDark) DarkScheme else LightScheme,
            typography = UNativeTypography,
            content = content
        )
    }
}
