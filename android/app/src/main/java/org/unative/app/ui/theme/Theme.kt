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
    backdropTop = Color(0xFF11151D),
    backdropBottom = Color(0xFF151A24),
    backdropDotColor = Color(0xFF1A202D),
    glassCard = Color(0xFF1B212E),
    glassCardElevated = Color(0xFF212938),
    glassCardSubtle = Color(0xFF161B26),
    glassBorder = Color(0xFF2D374A),
    glassHighlightTop = Color(0xFF38455C),
    glassNavBar = Color(0xF5171D28),
    pillBackground = Color(0xF01D2432),
    tileFrame = Color(0xFF262F40),
    tileSurface = Color(0xFF181E2A),
    emptySlotFill = Color(0x551F2634),
    emptySlotBorder = Color(0x552E384B),
    focusRingPrimary = Color(0xFF1EC8FF),
    focusRingOuterGlow = Color(0x5500B4FF),
    textPrimary = Color(0xFFF2F5FA),
    textSecondary = Color(0xFF96A5BA),
    textMuted = Color(0xFF66758C),
    accentPrimary = Color(0xFF1EC8FF),
    accentSuccess = Color(0xFF22C58B),
    accentWarning = Color(0xFFF5A524),
    accentDanger = Color(0xFFEF5A6F),
    divider = Color(0xFF273143)
)

private val LightExtra = UNativeExtraColors(
    isDark = false,
    // Crisp bright porcelain-white canvas with soft circular dot texture matching main reference
    backdropTop = Color(0xFFF8F9FB),
    backdropBottom = Color(0xFFF2F4F8),
    backdropDotColor = Color(0xFFEAECEF),
    glassCard = Color(0xFFFFFFFF),
    glassCardElevated = Color(0xFFFFFFFF),
    glassCardSubtle = Color(0xFFF3F5F9),
    glassBorder = Color(0xFFD9DFE8),
    glassHighlightTop = Color(0xFFFFFFFF),
    glassNavBar = Color(0xF7FFFFFF),
    pillBackground = Color(0xF7FFFFFF),
    // Signature recessed light-ceramic tile bezel from main reference
    tileFrame = Color(0xFFE7EAEF),
    tileSurface = Color(0xFFF4F6FA),
    emptySlotFill = Color(0x70E7EBF1),
    emptySlotBorder = Color(0x70D8DEE8),
    focusRingPrimary = Color(0xFF00A8EC),
    focusRingOuterGlow = Color(0x4D00B4FF),
    textPrimary = Color(0xFF1D2430),
    textSecondary = Color(0xFF5A6577),
    textMuted = Color(0xFF8C97A8),
    accentPrimary = Color(0xFF009CE0),
    accentSuccess = Color(0xFF159E6C),
    accentWarning = Color(0xFFD68410),
    accentDanger = Color(0xFFD43E52),
    divider = Color(0xFFE2E7EF)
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
