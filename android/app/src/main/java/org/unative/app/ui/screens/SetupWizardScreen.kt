package org.unative.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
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
import org.unative.app.ui.components.ConsolePrimaryButton
import org.unative.app.ui.components.ConsoleSecondaryButton
import org.unative.app.ui.components.ConsoleStatusPill
import org.unative.app.ui.components.ThemePreviewCard
import org.unative.app.ui.components.consoleFocusable
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeAccentGreen

/**
 * Extensible first-launch setup steps. Additional startup options can be added here cleanly.
 */
enum class SetupStep(val title: String) {
    WELCOME("Welcome"),
    THEME("Appearance"),
    GAME_FOLDER("Game Folder")
}

@Composable
fun SetupWizardScreen(
    currentThemeMode: AppThemeMode,
    gameFolderUris: List<String>,
    discoveredGameCount: Int,
    storageVolumes: List<StorageVolumeOption>,
    selectedStorageVolumeId: String,
    controllerConnected: Boolean,
    showControllerHints: Boolean = false,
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .displayCutoutPadding()
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.key == Key.ButtonB && stepIndex > 0) {
                    stepIndex -= 1
                    true
                } else {
                    false
                }
            }
    ) {
        // 1. Fixed Minimal Header (always visible, compact)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_launcher_art),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(7.dp))
                )
                Text(
                    text = "U Native",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary
                )
            }

            // Clean step dots + label
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = currentStep.title,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.textSecondary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    steps.forEachIndexed { idx, _ ->
                        Box(
                            modifier = Modifier
                                .height(6.dp)
                                .width(if (idx == stepIndex) 18.dp else 6.dp)
                                .clip(CircleShape)
                                .background(
                                    if (idx <= stepIndex) palette.accentPrimary
                                    else palette.glassBorder
                                )
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = palette.divider)

        // 2. Flexible Scrollable Center Stage (weight(1f) guarantees footer NEVER clips or disappears!)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(
                targetState = currentStep,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "setupStepFade"
            ) { step ->
                Column(
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 16.dp),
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
        }

        HorizontalDivider(color = palette.divider)

        // 3. Pinned Bottom Navigation Footer — Equal-sized, clearly labeled buttons!
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.glassNavBar)
                .padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ConsoleSecondaryButton(
                text = if (stepIndex == 0) "Skip" else "Back",
                onClick = {
                    if (stepIndex == 0) onCompleteSetup() else stepIndex -= 1
                },
                modifier = Modifier
                    .width(136.dp)
                    .height(44.dp)
            )

            if (showControllerHints && controllerConnected) {
                Text(
                    text = "D-Pad Navigate  •  A Confirm  •  B Back",
                    fontSize = 11.sp,
                    color = palette.textMuted
                )
            }

            ConsolePrimaryButton(
                text = if (stepIndex < steps.lastIndex) "Next" else "Finish",
                accentStart = if (stepIndex == steps.lastIndex) UNativeAccentGreen else palette.accentPrimary,
                accentEnd = if (stepIndex == steps.lastIndex) UNativeAccentGreen else palette.accentPrimary,
                onClick = {
                    if (stepIndex < steps.lastIndex) stepIndex += 1 else onCompleteSetup()
                },
                modifier = Modifier
                    .width(136.dp)
                    .height(44.dp)
            )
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
        Image(
            painter = painterResource(R.drawable.ic_launcher_art),
            contentDescription = "U Native",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(16.dp))
                .border(1.dp, palette.glassBorder, RoundedCornerShape(16.dp))
        )

        Text(
            text = "Welcome to U Native",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = palette.textPrimary,
            textAlign = TextAlign.Center
        )

        Text(
            text = "Choose your theme and point U Native to your .wua game folder. Your files stay in place with no copying required.",
            fontSize = 13.5.sp,
            color = palette.textSecondary,
            textAlign = TextAlign.Center,
            lineHeight = 20.sp,
            modifier = Modifier.widthIn(max = 420.dp)
        )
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
        Text(
            text = "Choose Appearance",
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            color = palette.textPrimary
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            ThemePreviewCard(
                mode = AppThemeMode.LIGHT,
                title = "Light",
                subtitle = "Classic Pearl",
                selected = currentThemeMode == AppThemeMode.LIGHT,
                onClick = { onSelectTheme(AppThemeMode.LIGHT) },
                modifier = Modifier.weight(1f)
            )
            ThemePreviewCard(
                mode = AppThemeMode.DARK,
                title = "Dark",
                subtitle = "Midnight Slate",
                selected = currentThemeMode == AppThemeMode.DARK,
                onClick = { onSelectTheme(AppThemeMode.DARK) },
                modifier = Modifier.weight(1f)
            )
        }

        ConsoleSecondaryButton(
            text = "Match System Theme",
            selected = currentThemeMode == AppThemeMode.SYSTEM,
            onClick = { onSelectTheme(AppThemeMode.SYSTEM) }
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
        Text(
            text = "Where Are Your Game Files?",
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            color = palette.textPrimary,
            textAlign = TextAlign.Center
        )

        Text(
            text = "Select the folder containing your .wua files on internal storage or microSD.",
            fontSize = 13.sp,
            color = palette.textSecondary,
            textAlign = TextAlign.Center
        )

        ConsolePrimaryButton(
            text = if (gameFolderUris.isEmpty()) "Select Game Folder" else "Add Another Folder",
            onClick = onSelectGameFolder,
            leadingIcon = {
                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(17.dp))
            }
        )

        if (gameFolderUris.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.glassCard)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Selected Folders",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    ConsoleStatusPill(
                        text = if (discoveredGameCount == 1) "1 game" else "$discoveredGameCount games",
                        accentColor = UNativeAccentGreen
                    )
                }

                gameFolderUris.forEach { uri ->
                    val readable = uri.substringAfterLast("%3A").replace("%2F", "/").ifBlank { uri }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.glassCardSubtle)
                            .border(1.dp, palette.glassBorder, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.FolderOpen,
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
                                .consoleFocusable(cornerRadius = 8.dp, onClick = { onRemoveGameFolder(uri) })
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

        if (storageVolumes.size > 1) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.glassCard)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.SdStorage, null, tint = palette.accentPrimary, modifier = Modifier.size(15.dp))
                    Text(
                        text = "Build & Save Storage",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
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
