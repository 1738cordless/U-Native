package org.unative.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.unative.app.model.AppThemeMode
import org.unative.app.model.OverlayVisibilityMode
import org.unative.app.model.ScreenMode
import org.unative.app.model.UNativeSettings
import org.unative.app.ui.theme.LocalUNativeColors

@Composable
fun SettingsScreen(
    settings: UNativeSettings,
    onSettingsChanged: (UNativeSettings) -> Unit
) {
    val palette = LocalUNativeColors.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(palette.glassCard)
                .border(1.dp, palette.glassBorder, RoundedCornerShape(20.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Text(
                "Appearance, Controls & Graphics",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
        }

        // Theme & Wallpaper Mode (Dark Horizon / Light Classic / Follow System)
        GlassSectionCard("Appearance & Wallpaper") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppThemeMode.entries.forEach { tm ->
                    FilterChip(
                        selected = settings.themeMode == tm,
                        onClick = { onSettingsChanged(settings.copy(themeMode = tm)) },
                        label = { Text(tm.label, fontSize = 12.sp) }
                    )
                }
            }
        }

        // On-Screen Controls & Hardware Controller Settings
        GlassSectionCard("On-Screen Controls & Gamepad") {
            Text("On-Screen Controls Visibility", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
            OverlayVisibilityMode.entries.forEach { om ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = settings.overlayMode == om,
                        onClick = { onSettingsChanged(settings.copy(overlayMode = om)) }
                    )
                    Text(om.label, fontSize = 13.sp, color = palette.textPrimary)
                }
            }

            Text("Touch Overlay Opacity: ${(settings.overlayOpacity * 100).toInt()}%", fontSize = 12.sp, color = palette.textSecondary)
            Slider(
                value = settings.overlayOpacity,
                onValueChange = { onSettingsChanged(settings.copy(overlayOpacity = it)) },
                valueRange = 0.25f..1.0f
            )

            Text("Touch Overlay Scale: ${(settings.overlayScale * 100).toInt()}%", fontSize = 12.sp, color = palette.textSecondary)
            Slider(
                value = settings.overlayScale,
                onValueChange = { onSettingsChanged(settings.copy(overlayScale = it)) },
                valueRange = 0.75f..1.35f
            )

            Text("Controller Stick Deadzone: ${(settings.stickDeadzone * 100).toInt()}%", fontSize = 12.sp, color = palette.textSecondary)
            Slider(
                value = settings.stickDeadzone,
                onValueChange = { onSettingsChanged(settings.copy(stickDeadzone = it)) },
                valueRange = 0.0f..0.35f
            )

            SettingToggle(
                title = "Nintendo Face Button Layout (A/B & X/Y)",
                subtitle = "Matches Wii U positions on Xbox/Android controllers",
                checked = settings.swapNintendoFaceButtons,
                onChecked = { onSettingsChanged(settings.copy(swapNintendoFaceButtons = it)) }
            )
            SettingToggle(
                title = "Touch Control Haptic Feedback",
                subtitle = "Subtle vibration when tapping on-screen buttons",
                checked = settings.hapticFeedback,
                onChecked = { onSettingsChanged(settings.copy(hapticFeedback = it)) }
            )
            SettingToggle(
                title = "Native Device Gyroscope → GamePad Motion",
                subtitle = "Forwards phone/handheld gyroscope directly into VPADRead",
                checked = settings.gyroEnabled,
                onChecked = { onSettingsChanged(settings.copy(gyroEnabled = it)) }
            )
        }

        // Graphics & Screen Mode
        GlassSectionCard("Vulkan GX2 Renderer & Display Mode") {
            Text("Resolution Scale: ${"%.2f".format(settings.resolutionScale)}x", fontSize = 13.sp, color = palette.textPrimary)
            Slider(
                value = settings.resolutionScale,
                onValueChange = { onSettingsChanged(settings.copy(resolutionScale = it)) },
                valueRange = 0.75f..2.5f,
                steps = 6
            )
            SettingToggle(
                title = "V-Sync Frame Pacing",
                subtitle = "Eliminates tearing on Vulkan swapchain",
                checked = settings.vsyncEnabled,
                onChecked = { onSettingsChanged(settings.copy(vsyncEnabled = it)) }
            )
            SettingToggle(
                title = "Show In-Game Performance Pill",
                subtitle = "Displays Vulkan AOT status & resolution scale",
                checked = settings.showPerfHud,
                onChecked = { onSettingsChanged(settings.copy(showPerfHud = it)) }
            )

            HorizontalDivider(color = palette.glassBorder)
            Text("Screen Mode (Single-Screen & Dual-Screen Ready)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
            ScreenMode.entries.forEach { mode ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = settings.screenMode == mode,
                        onClick = { onSettingsChanged(settings.copy(screenMode = mode)) }
                    )
                    Text(mode.label, fontSize = 13.sp, color = palette.textPrimary)
                }
            }
        }

        // Custom GPU Driver (Turnip)
        GlassSectionCard("Custom GPU Driver (Adreno / Mesa Turnip)") {
            Text(
                "Optional path to a custom Mesa Turnip Vulkan driver (.so) for Qualcomm Adreno devices.",
                color = palette.textSecondary,
                fontSize = 12.sp
            )
            OutlinedTextField(
                value = settings.customDriverPath,
                onValueChange = { onSettingsChanged(settings.copy(customDriverPath = it)) },
                label = { Text("Custom Vulkan Driver Path (blank = System)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun GlassSectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalUNativeColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(palette.glassCard)
            .border(1.dp, palette.glassBorder, RoundedCornerShape(20.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.textPrimary)
        content()
    }
}

@Composable
private fun SettingToggle(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit
) {
    val palette = LocalUNativeColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
            Text(subtitle, fontSize = 11.sp, color = palette.textSecondary)
        }
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}
