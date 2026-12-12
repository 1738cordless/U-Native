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

// Core U Native Brand Accents — 100% original Horizon Ceramic Glass palette
val UNativeCyan = Color(0xFF0096D6)
val UNativeCyanGlow = Color(0xFF28C8FF)
val UNativeAzure = Color(0xFF0072B5)
val UNativeAccentGreen = Color(0xFF1EC98B)
val UNativeAmber = Color(0xFFF5A524)
val UNativeCoral = Color(0xFFEF5A6F)
val UNativeViolet = Color(0xFF7B74FF)

@Immutable
data class UNativeExtraColors(
    val isDark: Boolean,
    // Backdrop layers
    val backdropTop: Color,
    val backdropBottom: Color,
    val backdropDotColor: Color,
    val backdropOrbColor: Color,
    val horizonGlow: Color,
    // Frosted ceramic / glass cards & pills
    val glassCard: Color,
    val glassCardElevated: Color,
    val glassCardSubtle: Color,
    val glassBorder: Color,
    val glassHighlightTop: Color,
    val glassNavBar: Color,
    val pillBackground: Color,
    // Game tiles
    val tileFrame: Color,
    val tileSurface: Color,
    // Controller focus ring
    val focusRingPrimary: Color,
    val focusRingOuterGlow: Color,
    // Text
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    // Accents
    val accentPrimary: Color,
    val accentSuccess: Color,
    val accentWarning: Color,
    val accentDanger: Color,
    val divider: Color
)

private val DarkExtra = UNativeExtraColors(
    isDark = true,
    backdropTop = Color(0xFF0B1220),
    backdropBottom = Color(0xFF0F1B2E),
    backdropDotColor = Color(0x16FFFFFF),
    backdropOrbColor = Color(0x1428C8FF),
    horizonGlow = Color(0x8828C8FF),
    glassCard = Color(0xD4121D2F),
    glassCardElevated = Color(0xE81A2A42),
    glassCardSubtle = Color(0xA8101A2B),
    glassBorder = Color(0x4538C8FF),
    glassHighlightTop = Color(0x2EFFFFFF),
    glassNavBar = Color(0xE80E1726),
    pillBackground = Color(0xDE16243A),
    tileFrame = Color(0xFF22334D),
    tileSurface = Color(0xFF162236),
    focusRingPrimary = Color(0xFF35D0FF),
    focusRingOuterGlow = Color(0x6628C8FF),
    textPrimary = Color(0xFFF4F8FC),
    textSecondary = Color(0xFFA7BBD4),
    textMuted = Color(0xFF6F84A0),
    accentPrimary = Color(0xFF28C8FF),
    accentSuccess = Color(0xFF22D392),
    accentWarning = Color(0xFFF7B23B),
    accentDanger = Color(0xFFFF6B7D),
    divider = Color(0x24FFFFFF)
)

private val LightExtra = UNativeExtraColors(
    isDark = false,
    backdropTop = Color(0xFFF5F9FD),
    backdropBottom = Color(0xFFE5EFF8),
    backdropDotColor = Color(0x1E7B98B6),
    backdropOrbColor = Color(0x2600A8E8),
    horizonGlow = Color(0xAA00A8E8),
    glassCard = Color(0xEBFFFFFF),
    glassCardElevated = Color(0xF8FFFFFF),
    glassCardSubtle = Color(0xC8F1F7FC),
    glassBorder = Color(0x400084C2),
    glassHighlightTop = Color(0xFFFFFFFF),
    glassNavBar = Color(0xF2FFFFFF),
    pillBackground = Color(0xE8FFFFFF),
    tileFrame = Color(0xFFD8E5F1),
    tileSurface = Color(0xFFF7FBFF),
    focusRingPrimary = Color(0xFF00A8E8),
    focusRingOuterGlow = Color(0x5500A8E8),
    textPrimary = Color(0xFF142436),
    textSecondary = Color(0xFF4F667E),
    textMuted = Color(0xFF7B90A6),
    accentPrimary = Color(0xFF0096D6),
    accentSuccess = Color(0xFF16A874),
    accentWarning = Color(0xFFDD8A14),
    accentDanger = Color(0xFFD94458),
    divider = Color(0x1F1A3450)
)

val LocalUNativeColors = staticCompositionLocalOf { LightExtra }

private val DarkScheme = darkColorScheme(
    primary = UNativeCyanGlow,
    onPrimary = Color(0xFF031521),
    primaryContainer = Color(0xFF123650),
    onPrimaryContainer = Color(0xFFCFF3FF),
    secondary = UNativeAccentGreen,
    onSecondary = Color(0xFF031D14),
    secondaryContainer = Color(0xFF10382B),
    onSecondaryContainer = Color(0xFFC5F7E3),
    background = Color(0xFF0B1220),
    surface = Color(0xFF121D2F),
    surfaceVariant = Color(0xFF1A2A42),
    onBackground = Color(0xFFF4F8FC),
    onSurface = Color(0xFFF4F8FC),
    onSurfaceVariant = Color(0xFFA7BBD4),
    error = Color(0xFFFF6B7D),
    onError = Color(0xFF28060B)
)

private val LightScheme = lightColorScheme(
    primary = UNativeCyan,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD8F3FF),
    onPrimaryContainer = Color(0xFF00354D),
    secondary = Color(0xFF16A874),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD2F7E8),
    onSecondaryContainer = Color(0xFF043B27),
    background = Color(0xFFF2F7FC),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFE7F0F8),
    onBackground = Color(0xFF142436),
    onSurface = Color(0xFF142436),
    onSurfaceVariant = Color(0xFF4F667E),
    error = Color(0xFFD94458),
    onError = Color.White
)

private val UNativeTypography = Typography(
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.3).sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp,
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
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp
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
