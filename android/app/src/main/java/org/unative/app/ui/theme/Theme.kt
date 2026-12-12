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

// Clean, restrained console accent palette (Wii / Wii U inspired, 100% original)
val UNativeCyan = Color(0xFF0091D5)
val UNativeCyanGlow = Color(0xFF2CB7F5)
val UNativeAzure = Color(0xFF0072B5)
val UNativeAccentGreen = Color(0xFF18A974)
val UNativeAmber = Color(0xFFD98A16)
val UNativeCoral = Color(0xFFD94B5C)
val UNativeViolet = Color(0xFF6366F1)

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
    backdropTop = Color(0xFF11151C),
    backdropBottom = Color(0xFF151B24),
    backdropDotColor = Color(0x12FFFFFF),
    glassCard = Color(0xFF1A202B),
    glassCardElevated = Color(0xFF212938),
    glassCardSubtle = Color(0xFF151A23),
    glassBorder = Color(0xFF2B3547),
    glassHighlightTop = Color(0xFF344156),
    glassNavBar = Color(0xF0181E29),
    pillBackground = Color(0xFF1D2431),
    tileFrame = Color(0xFF252F40),
    tileSurface = Color(0xFF171D28),
    focusRingPrimary = Color(0xFF2CB7F5),
    focusRingOuterGlow = Color(0x402CB7F5),
    textPrimary = Color(0xFFF1F5F9),
    textSecondary = Color(0xFF94A3B8),
    textMuted = Color(0xFF64748B),
    accentPrimary = Color(0xFF2CB7F5),
    accentSuccess = Color(0xFF22C58B),
    accentWarning = Color(0xFFF5A524),
    accentDanger = Color(0xFFEF5A6F),
    divider = Color(0xFF263042)
)

private val LightExtra = UNativeExtraColors(
    isDark = false,
    backdropTop = Color(0xFFF2F5F9),
    backdropBottom = Color(0xFFE9EFF6),
    backdropDotColor = Color(0x1A647A94),
    glassCard = Color(0xFFFFFFFF),
    glassCardElevated = Color(0xFFFFFFFF),
    glassCardSubtle = Color(0xFFF4F7FB),
    glassBorder = Color(0xFFD8E1EC),
    glassHighlightTop = Color(0xFFFFFFFF),
    glassNavBar = Color(0xF5FFFFFF),
    pillBackground = Color(0xFFFFFFFF),
    tileFrame = Color(0xFFFFFFFF),
    tileSurface = Color(0xFFF3F6FA),
    focusRingPrimary = Color(0xFF0095DB),
    focusRingOuterGlow = Color(0x380095DB),
    textPrimary = Color(0xFF15202E),
    textSecondary = Color(0xFF526378),
    textMuted = Color(0xFF8393A7),
    accentPrimary = Color(0xFF0091D5),
    accentSuccess = Color(0xFF159C6A),
    accentWarning = Color(0xFFD4820E),
    accentDanger = Color(0xFFD43E52),
    divider = Color(0xFFE3EAF2)
)

val LocalUNativeColors = staticCompositionLocalOf { LightExtra }

private val DarkScheme = darkColorScheme(
    primary = UNativeCyanGlow,
    onPrimary = Color(0xFF04141F),
    primaryContainer = Color(0xFF173147),
    onPrimaryContainer = Color(0xFFD4F2FF),
    secondary = UNativeAccentGreen,
    onSecondary = Color(0xFF041A12),
    background = Color(0xFF11151C),
    surface = Color(0xFF1A202B),
    surfaceVariant = Color(0xFF212938),
    onBackground = Color(0xFFF1F5F9),
    onSurface = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF94A3B8),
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
    background = Color(0xFFF2F5F9),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFF4F7FB),
    onBackground = Color(0xFF15202E),
    onSurface = Color(0xFF15202E),
    onSurfaceVariant = Color(0xFF526378),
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
