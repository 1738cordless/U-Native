package org.unative.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.unative.app.R
import org.unative.app.model.AppThemeMode
import org.unative.app.storage.StorageManager
import org.unative.app.storage.StorageVolumeOption
import org.unative.app.ui.components.ConsoleGlassCard
import org.unative.app.ui.components.ConsolePrimaryButton
import org.unative.app.ui.components.ConsoleSecondaryButton
import org.unative.app.ui.components.ConsoleStatusPill
import org.unative.app.ui.components.ControllerHintStrip
import org.unative.app.ui.components.ThemePreviewCard
import org.unative.app.ui.components.consoleFocusable
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeAccentGreen
import org.unative.app.ui.theme.UNativeAzure
import org.unative.app.ui.theme.UNativeCyanGlow

/**
 * Extensible step registry for the U Native first-launch Setup Assistant.
 * Future startup options (e.g. Controller Mapping, GPU Drivers, Dual-Screen) can be appended here cleanly.
 */
enum class SetupStep(val title: String) {
    WELCOME("Welcome"),
    THEME("Appearance"),
    GAME_FOLDER("Game Files")
}

@Composable
fun SetupWizardScreen(
    currentThemeMode: AppThemeMode,
    gameFolderUris: List<String>,
    discoveredGameCount: Int,
    storageVolumes: List<StorageVolumeOption>,
    selectedStorageVolumeId: String,
    controllerConnected: Boolean,
    onSelectTheme: (AppThemeMode) -> Unit,
    onSelectGameFolder: () -> Unit,
    onRemoveGameFolder: (String) -> Unit,
    onSelectStorageVolume: (String) -> Unit,
    onCompleteSetup: () -> Unit
) {
    val palette = LocalUNativeColors.current
    val steps = remember { SetupStep.entries }
    var stepIndex by remember { mutableIntStateOf(0) }
    val currentStep = steps[stepIndex]

    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Compact Step Indicator Pills
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 14.dp)
            ) {
                steps.forEachIndexed { idx, step ->
                    val active = idx == stepIndex
                    val completed = idx < stepIndex
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                when {
                                    active -> palette.accentPrimary.copy(alpha = if (palette.isDark) 0.25f else 0.16f)
                                    completed -> UNativeAccentGreen.copy(alpha = 0.15f)
                                    else -> palette.pillBackground.copy(alpha = 0.65f)
                                }
                            )
                            .border(
                                width = 1.dp,
                                color = when {
                                    active -> palette.accentPrimary.copy(alpha = 0.7f)
                                    completed -> UNativeAccentGreen.copy(alpha = 0.45f)
                                    else -> palette.glassBorder
                                },
                                shape = RoundedCornerShape(999.dp)
                            )
                            .padding(horizontal = 11.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        active -> palette.accentPrimary
                                        completed -> UNativeAccentGreen
                                        else -> palette.textMuted.copy(alpha = 0.5f)
                                    }
                                )
                        )
                        Text(
                            text = step.title,
                            fontSize = 11.5.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) palette.textPrimary else palette.textSecondary
                        )
                    }
                }
            }

            // Main Frosted Ceramic Setup Panel
            ConsoleGlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                cornerRadius = 26.dp,
                elevated = true,
                contentPadding = PaddingValues(24.dp)
            ) {
                AnimatedContent(
                    targetState = currentStep,
                    transitionSpec = {
                        if (targetState.ordinal >= initialState.ordinal) {
                            (slideInHorizontally { it / 5 } + fadeIn()) togetherWith
                                (slideOutHorizontally { -it / 5 } + fadeOut())
                        } else {
                            (slideInHorizontally { -it / 5 } + fadeIn()) togetherWith
                                (slideOutHorizontally { it / 5 } + fadeOut())
                        }
                    },
                    label = "setupStepTransition"
                ) { step ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        when (step) {
                            SetupStep.WELCOME -> WelcomeStepContent()
                            SetupStep.THEME -> ThemeStepContent(
                                currentThemeMode = currentThemeMode,
                                onSelectTheme = onSelectTheme
                            )
                            SetupStep.GAME_FOLDER -> GameFolderStepContent(
                                gameFolderUris = gameFolderUris,
                                discoveredGameCount = discoveredGameCount,
                                storageVolumes = storageVolumes,
                                selectedStorageVolumeId = selectedStorageVolumeId,
                                onSelectGameFolder = onSelectGameFolder,
                                onRemoveGameFolder = onRemoveGameFolder,
                                onSelectStorageVolume = onSelectStorageVolume
                            )
                        }
                    }
                }

                Spacer(Modifier.height(20.dp))

                // Footer Navigation Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (stepIndex > 0) {
                        ConsoleSecondaryButton(
                            text = "Back",
                            onClick = { stepIndex -= 1 },
                            leadingIcon = {
                                Icon(
                                    Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    } else {
                        ConsoleSecondaryButton(
                            text = "Skip Setup",
                            onClick = onCompleteSetup
                        )
                    }

                    if (stepIndex < steps.lastIndex) {
                        ConsolePrimaryButton(
                            text = if (stepIndex == 0) "Get Started" else "Continue",
                            onClick = { stepIndex += 1 },
                            leadingIcon = {
                                Icon(
                                    Icons.AutoMirrored.Rounded.ArrowForward,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    } else {
                        ConsolePrimaryButton(
                            text = if (gameFolderUris.isNotEmpty()) "Launch Library" else "Finish Setup",
                            accentStart = UNativeAccentGreen,
                            accentEnd = Color(0xFF0E9F6E),
                            onClick = onCompleteSetup,
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        )
                    }
                }
            }

            if (controllerConnected) {
                Spacer(Modifier.height(12.dp))
                ControllerHintStrip(
                    hints = listOf(
                        "D-Pad" to "Navigate",
                        "A" to "Select",
                        "B" to "Back"
                    )
                )
            }
        }
    }
}

@Composable
private fun WelcomeStepContent() {
    val palette = LocalUNativeColors.current

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        // Redesigned Glossy Ceramic App Icon Preview
        Box(
            modifier = Modifier
                .size(74.dp)
                .shadow(12.dp, RoundedCornerShape(22.dp), spotColor = UNativeCyanGlow.copy(alpha = 0.35f))
                .clip(RoundedCornerShape(22.dp))
                .border(1.5.dp, palette.glassHighlightTop, RoundedCornerShape(22.dp))
        ) {
            Image(
                painter = painterResource(R.drawable.ic_launcher_art),
                contentDescription = "U Native Icon",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        Image(
            painter = painterResource(R.drawable.u_native_logo),
            contentDescription = "U Native",
            contentScale = ContentScale.Fit,
            modifier = Modifier.height(28.dp)
        )

        Text(
            text = "Native Ahead-of-Time Wii U Runtime",
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = palette.textPrimary,
            textAlign = TextAlign.Center
        )

        Text(
            text = "Stream your legally dumped .wua game folders directly with zero file copying, zero console keys, and full hardware controller support.",
            fontSize = 13.sp,
            color = palette.textSecondary,
            textAlign = TextAlign.Center,
            lineHeight = 19.sp,
            modifier = Modifier.widthIn(max = 460.dp)
        )

        Spacer(Modifier.height(4.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ConsoleStatusPill("Zero-Copy .wua", palette.accentPrimary)
            ConsoleStatusPill("Native ARM64 AOT", UNativeAccentGreen)
            ConsoleStatusPill("Controller Ready", UNativeAzure)
        }
    }
}

@Composable
private fun ThemeStepContent(
    currentThemeMode: AppThemeMode,
    onSelectTheme: (AppThemeMode) -> Unit
) {
    val palette = LocalUNativeColors.current

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                Icons.Rounded.Palette,
                contentDescription = null,
                tint = palette.accentPrimary,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = "Choose Your Look",
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = palette.textPrimary
            )
        }

        Text(
            text = "Pick the atmosphere that feels best on your screen. You can change this anytime in Settings.",
            fontSize = 12.5.sp,
            color = palette.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 440.dp)
        )

        // Clean, compact side-by-side miniature previews of Light & Dark
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ThemePreviewCard(
                mode = AppThemeMode.LIGHT,
                title = "Classic Pearl",
                subtitle = "Bright glossy console glass",
                selected = currentThemeMode == AppThemeMode.LIGHT,
                onClick = { onSelectTheme(AppThemeMode.LIGHT) },
                modifier = Modifier.weight(1f)
            )
            ThemePreviewCard(
                mode = AppThemeMode.DARK,
                title = "Midnight Horizon",
                subtitle = "Sleek deep obsidian glow",
                selected = currentThemeMode == AppThemeMode.DARK,
                onClick = { onSelectTheme(AppThemeMode.DARK) },
                modifier = Modifier.weight(1f)
            )
        }

        ConsoleSecondaryButton(
            text = "Follow Device System Theme",
            selected = currentThemeMode == AppThemeMode.SYSTEM,
            onClick = { onSelectTheme(AppThemeMode.SYSTEM) },
            leadingIcon = {
                Icon(
                    Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp)
                )
            }
        )
    }
}

@Composable
private fun GameFolderStepContent(
    gameFolderUris: List<String>,
    discoveredGameCount: Int,
    storageVolumes: List<StorageVolumeOption>,
    selectedStorageVolumeId: String,
    onSelectGameFolder: () -> Unit,
    onRemoveGameFolder: (String) -> Unit,
    onSelectStorageVolume: (String) -> Unit
) {
    val palette = LocalUNativeColors.current

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                Icons.Rounded.FolderOpen,
                contentDescription = null,
                tint = palette.accentPrimary,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = "Where Are Your Game Files?",
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = palette.textPrimary
            )
        }

        Text(
            text = "Point U Native to the folder containing your .wua archives on internal storage or microSD. Your files stay right where they are.",
            fontSize = 12.5.sp,
            color = palette.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 460.dp)
        )

        ConsolePrimaryButton(
            text = if (gameFolderUris.isEmpty()) "Select Game Folder" else "Add Another Folder",
            onClick = onSelectGameFolder,
            leadingIcon = {
                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        )

        if (gameFolderUris.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(palette.glassCardSubtle)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(16.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Linked Folders (${gameFolderUris.size})",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                    ConsoleStatusPill(
                        text = if (discoveredGameCount == 1) "1 game found" else "$discoveredGameCount games found",
                        accentColor = UNativeAccentGreen
                    )
                }

                gameFolderUris.forEach { uri ->
                    val readable = uri.substringAfterLast("%3A").replace("%2F", "/").ifBlank { uri }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.pillBackground)
                            .border(1.dp, palette.glassBorder, RoundedCornerShape(12.dp))
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.SportsEsports,
                            contentDescription = null,
                            tint = palette.accentPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = readable,
                            fontSize = 12.sp,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .consoleFocusable(cornerRadius = 10.dp, onClick = { onRemoveGameFolder(uri) })
                                .padding(4.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = "Remove Folder",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        // Compact build storage selector only if multiple storage volumes (e.g. SD card) exist
        if (storageVolumes.size > 1) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(palette.glassCardSubtle)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(16.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        Icons.Rounded.SdStorage,
                        contentDescription = null,
                        tint = palette.accentPrimary,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "Compiled Builds & Saves Storage",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    storageVolumes.forEach { vol ->
                        val isSelected = selectedStorageVolumeId == vol.id ||
                            (selectedStorageVolumeId.isBlank() && vol.isRemovableSdCard)
                        ConsoleSecondaryButton(
                            text = "${if (vol.isRemovableSdCard) "SD Card" else "Internal"} (${StorageManager.formatBytes(vol.freeBytes)})",
                            selected = isSelected,
                            onClick = { onSelectStorageVolume(vol.id) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}
