package org.unative.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.unative.app.gpu.InstalledGpuDriver
import org.unative.app.model.AppThemeMode
import org.unative.app.model.OverlayVisibilityMode
import org.unative.app.model.ScreenMode
import org.unative.app.model.UNativeSettings
import org.unative.app.storage.StorageManager
import org.unative.app.storage.StorageVolumeOption
import org.unative.app.ui.theme.LocalUNativeColors

@Composable
fun SettingsScreen(
    settings: UNativeSettings,
    installedDrivers: List<InstalledGpuDriver>,
    storageVolumes: List<StorageVolumeOption>,
    gameFolderUris: List<String>,
    cacheSizeBytes: Long,
    onSettingsChanged: (UNativeSettings) -> Unit,
    onInstallDriverZipClick: () -> Unit,
    onDeleteDriverClick: (InstalledGpuDriver) -> Unit,
    onAddGameFolderClick: () -> Unit,
    onRemoveGameFolderClick: (String) -> Unit,
    onClearCacheClick: () -> Unit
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
                "Storage, Drivers, Controls & Graphics",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
        }

        // 1. Storage & Folders (SD Card <-> Internal Storage switching, Peanuts Native-style)
        GlassSectionCard("Storage & Directories (Minimize Internal Space)") {
            Text(
                "Data, Shader Cache & Saves Location",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary
            )
            storageVolumes.forEach { vol ->
                val isSelected = settings.dataStorageVolumeId == vol.id ||
                    (settings.dataStorageVolumeId.isBlank() && vol.isRemovableSdCard) ||
                    (settings.dataStorageVolumeId.isBlank() && storageVolumes.size == 1)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = isSelected,
                        onClick = { onSettingsChanged(settings.copy(dataStorageVolumeId = vol.id)) }
                    )
                    Icon(
                        Icons.Default.SdStorage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(vol.label, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                        Text(
                            "${StorageManager.formatBytes(vol.freeBytes)} free • ${vol.rootPath}",
                            fontSize = 11.sp,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Build & Shader Cache: ${StorageManager.formatBytes(cacheSizeBytes)}",
                    fontSize = 12.sp,
                    color = palette.textSecondary
                )
                OutlinedButton(onClick = onClearCacheClick, shape = RoundedCornerShape(12.dp)) {
                    Text("Clear Cache", fontSize = 12.sp)
                }
            }

            HorizontalDivider(color = palette.glassBorder)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Wii U (.wua) Game Folders", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                FilledTonalButton(onClick = onAddGameFolderClick, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add Folder", fontSize = 12.sp)
                }
            }

            if (gameFolderUris.isEmpty()) {
                Text(
                    "Add a folder on your SD card or internal storage to auto-scan all .wua games with zero copying.",
                    fontSize = 12.sp,
                    color = palette.textSecondary
                )
            } else {
                gameFolderUris.forEach { folderUri ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            folderUri.substringAfterLast("%3A").replace("%2F", "/"),
                            fontSize = 12.sp,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { onRemoveGameFolderClick(folderUri) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Remove Folder", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        // 2. Custom GPU Driver Manager (.zip Mesa Turnip / Adreno via libadrenotools)
        GlassSectionCard("GPU Driver (Mesa Turnip .zip / Adreno 722 & 650)") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Supports standard Turnip .zip driver packages via libadrenotools.",
                    fontSize = 12.sp,
                    color = palette.textSecondary,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Button(onClick = onInstallDriverZipClick, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Install .zip", fontSize = 12.sp)
                }
            }

            // System Default Driver option
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = settings.selectedDriverFolder.isBlank(),
                    onClick = { onSettingsChanged(settings.copy(selectedDriverFolder = "")) }
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text("System Vulkan Driver (Default)", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                    Text("Recommended fallback if an experimental Adreno 722 Turnip build fails", fontSize = 11.sp, color = palette.textSecondary)
                }
            }

            installedDrivers.forEach { drv ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = settings.selectedDriverFolder == drv.folderName,
                        onClick = { onSettingsChanged(settings.copy(selectedDriverFolder = drv.folderName)) }
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(drv.label, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                        Text(
                            listOf(drv.vendor, drv.libraryName, drv.description).filter { it.isNotBlank() }.joinToString(" • "),
                            fontSize = 11.sp,
                            color = palette.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = { onDeleteDriverClick(drv) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete Driver", modifier = Modifier.size(18.dp))
                    }
                }
            }

            SettingToggle(
                title = "Adreno BCn Texture Patch (libadrenotools)",
                subtitle = "Enables hardware BC1–BC7 texture decode for Wii U textures on Adreno GPUs",
                checked = settings.patchBcnTextures,
                onChecked = { onSettingsChanged(settings.copy(patchBcnTextures = it)) }
            )
        }

        // 3. Appearance & Wallpaper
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

        // 4. On-Screen Controls & Hardware Controller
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

        // 5. Graphics & Screen Mode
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
