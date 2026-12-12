package org.unative.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.unative.app.model.ScreenMode
import org.unative.app.model.UNativeSettings
import org.unative.app.ui.theme.UNativeCyan
import org.unative.app.ui.theme.UNativeSurface
import org.unative.app.ui.theme.UNativeTextSecondary

@Composable
fun SettingsScreen(
    settings: UNativeSettings,
    onSettingsChanged: (UNativeSettings) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Graphics, Controls & Drivers", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = UNativeCyan)

        Card(
            colors = CardDefaults.cardColors(containerColor = UNativeSurface),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Vulkan GX2 Renderer", fontWeight = FontWeight.Bold)
                Text("Resolution Scale: ${"%.2f".format(settings.resolutionScale)}x", fontSize = 13.sp)
                Slider(
                    value = settings.resolutionScale,
                    onValueChange = { onSettingsChanged(settings.copy(resolutionScale = it)) },
                    valueRange = 0.75f..2.5f,
                    steps = 6
                )
                SettingToggle(
                    title = "V-Sync Frame Pacing",
                    subtitle = "Eliminates screen tearing on Vulkan swapchain",
                    checked = settings.vsyncEnabled,
                    onChecked = { onSettingsChanged(settings.copy(vsyncEnabled = it)) }
                )
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = UNativeSurface),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Wii U GamePad & Display Mode", fontWeight = FontWeight.Bold)
                ScreenMode.entries.forEach { mode ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = settings.screenMode == mode,
                            onClick = { onSettingsChanged(settings.copy(screenMode = mode)) }
                        )
                        Text(mode.label, fontSize = 14.sp)
                    }
                }
                SettingToggle(
                    title = "On-Screen Touch GamePad Overlay",
                    subtitle = "Disable when playing with Bluetooth/USB controllers",
                    checked = settings.showTouchOverlay,
                    onChecked = { onSettingsChanged(settings.copy(showTouchOverlay = it)) }
                )
                SettingToggle(
                    title = "Native Device Gyroscope → GamePad Motion",
                    subtitle = "Forwards Android IMU gyroscope directly to VPADRead",
                    checked = settings.gyroEnabled,
                    onChecked = { onSettingsChanged(settings.copy(gyroEnabled = it)) }
                )
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = UNativeSurface),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Custom GPU Driver (Adreno / Turnip)", fontWeight = FontWeight.Bold)
                Text(
                    "Optional path to a custom Mesa Turnip Vulkan driver (.so) for Qualcomm Adreno GPUs.",
                    color = UNativeTextSecondary,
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
}

@Composable
private fun SettingToggle(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, fontSize = 11.sp, color = UNativeTextSecondary)
        }
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}
