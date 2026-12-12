package org.unative.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import org.unative.app.model.AppThemeMode

// Palette sampled directly from U Native branding artwork (u_native_logo_clean & horizon wallpapers)
val UNativeCyan = Color(0xFF0095C8)
val UNativeCyanGlow = Color(0xFF28C3F5)
val UNativeAccentGreen = Color(0xFF22C58B)

data class UNativeExtraColors(
    val isDark: Boolean,
    val glassCard: Color,
    val glassCardElevated: Color,
    val glassBorder: Color,
    val glassNavBar: Color,
    val textPrimary: Color,
    val textSecondary: Color
)

private val DarkExtra = UNativeExtraColors(
    isDark = true,
    glassCard = Color(0xCC131C2B),
    glassCardElevated = Color(0xE01A273D),
    glassBorder = Color(0x4428C3F5),
    glassNavBar = Color(0xE60E1522),
    textPrimary = Color(0xFFF1F5F9),
    textSecondary = Color(0xFF9FB0C7)
)

private val LightExtra = UNativeExtraColors(
    isDark = false,
    glassCard = Color(0xD9FFFFFF),
    glassCardElevated = Color(0xF0F4F9FC),
    glassBorder = Color(0x550095C8),
    glassNavBar = Color(0xEBFFFFFF),
    textPrimary = Color(0xFF142130),
    textSecondary = Color(0xFF5A6B7D)
)

val LocalUNativeColors = staticCompositionLocalOf { DarkExtra }

private val DarkScheme = darkColorScheme(
    primary = UNativeCyanGlow,
    onPrimary = Color(0xFF04141E),
    secondary = UNativeAccentGreen,
    onSecondary = Color(0xFF041A12),
    background = Color(0xFF0E141F),
    surface = Color(0xFF141E2E),
    surfaceVariant = Color(0xFF1C293D),
    onBackground = Color(0xFFF1F5F9),
    onSurface = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF9FB0C7)
)

private val LightScheme = lightColorScheme(
    primary = UNativeCyan,
    onPrimary = Color.White,
    secondary = UNativeAccentGreen,
    onSecondary = Color.White,
    background = Color(0xFFF3F6F9),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFE8F0F6),
    onBackground = Color(0xFF142130),
    onSurface = Color(0xFF142130),
    onSurfaceVariant = Color(0xFF5A6B7D)
)

@Composable
fun UNativeTheme(
    themeMode: AppThemeMode = AppThemeMode.DARK,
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
            content = content
        )
    }
}
