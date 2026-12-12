package org.unative.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// U Native Signature Palette: Wii U Cyan + Obsidian Dark
val UNativeCyan = Color(0xFF00A8E8)
val UNativeCyanDark = Color(0xFF007EA7)
val UNativeBg = Color(0xFF0B0F19)
val UNativeSurface = Color(0xFF131A29)
val UNativeSurfaceElevated = Color(0xFF1C263B)
val UNativeAccentGreen = Color(0xFF2EE59D)
val UNativeTextPrimary = Color(0xFFF1F5F9)
val UNativeTextSecondary = Color(0xFF94A3B8)

private val UNativeDarkColors = darkColorScheme(
    primary = UNativeCyan,
    onPrimary = Color(0xFF04131C),
    secondary = UNativeAccentGreen,
    background = UNativeBg,
    surface = UNativeSurface,
    surfaceVariant = UNativeSurfaceElevated,
    onBackground = UNativeTextPrimary,
    onSurface = UNativeTextPrimary,
    onSurfaceVariant = UNativeTextSecondary
)

@Composable
fun UNativeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = UNativeDarkColors,
        content = content
    )
}
