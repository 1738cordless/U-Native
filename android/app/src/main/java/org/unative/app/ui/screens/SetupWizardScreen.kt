package org.unative.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import org.unative.app.ui.components.ConsoleStatusPill
import org.unative.app.ui.components.ThemePreviewCard
import org.unative.app.ui.components.explicitBreathingCursor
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

/**
 * Deterministic Setup Wizard controller navigation commands routed directly from MainActivity.
 * Works immediately on frame 1 with zero Android Touch-Mode dead presses!
 */
enum class SetupNavCommand {
    UP, DOWN, LEFT, RIGHT, CONFIRM, BACK
}

data class SetupNavEvent(
    val command: SetupNavCommand,
    val seq: Long
)

// Explicit cursor targets across the 3 setup steps
private const val FOCUS_FOOTER_LEFT = 100   // Skip / Back
private const val FOCUS_FOOTER_RIGHT = 101  // Next / Finish
private const val FOCUS_THEME_LIGHT = 200
private const val FOCUS_THEME_DARK = 201
private const val FOCUS_THEME_SYSTEM = 202
private const val FOCUS_PICK_FOLDER = 300
private const val FOCUS_TOGGLE_SAME = 305
private const val FOCUS_PICK_BUILDS = 306
private const val FOCUS_PICK_SAVES = 307
private const val FOCUS_VOL_0 = 310
private const val FOCUS_VOL_1 = 311

@Composable
fun SetupWizardScreen(
    currentThemeMode: AppThemeMode,
    gameFolderUris: List<String>,
    discoveredGameCount: Int,
    storageVolumes: List<StorageVolumeOption>,
    selectedStorageVolumeId: String,
    sameBuildsAndSaves: Boolean = true,
    buildsLocationDisplay: String = "",
    savesLocationDisplay: String = "",
    controllerConnected: Boolean,
    showControllerHints: Boolean = false,
    navEvent: SetupNavEvent? = null,
    onSelectTheme: (AppThemeMode) -> Unit,
    onSelectGameFolder: () -> Unit,
    onRemoveGameFolder: (String) -> Unit,
    onSelectStorageVolume: (String) -> Unit,
    onSameBuildsAndSavesChanged: (Boolean) -> Unit = {},
    onPickBuildsFolder: () -> Unit = {},
    onPickSavesFolder: () -> Unit = {},
    onCompleteSetup: () -> Unit,
    onBackAtFirstStep: () -> Unit = {}
) {
    val palette = LocalUNativeColors.current
    val steps = remember { SetupStep.entries }
    var stepIndex by remember { mutableIntStateOf(0) }
    val currentStep = steps[stepIndex]

    // Deterministic active focus target — ALWAYS visibly highlighted from frame 1!
    var focusTarget by remember { mutableIntStateOf(FOCUS_FOOTER_RIGHT) }

    // Set sensible initial cursor target whenever the step changes
    LaunchedEffect(stepIndex) {
        focusTarget = when (steps[stepIndex]) {
            SetupStep.WELCOME -> FOCUS_FOOTER_RIGHT
            SetupStep.THEME -> when (currentThemeMode) {
                AppThemeMode.DARK -> FOCUS_THEME_DARK
                AppThemeMode.SYSTEM -> FOCUS_THEME_SYSTEM
                else -> FOCUS_THEME_LIGHT
            }
            SetupStep.GAME_FOLDER -> FOCUS_PICK_FOLDER
        }
    }

    val curStep by rememberUpdatedState(currentStep)
    val curVolumes by rememberUpdatedState(storageVolumes)
    val curSameFolders by rememberUpdatedState(sameBuildsAndSaves)

    // Deterministic controller handling for all Setup steps
    LaunchedEffect(navEvent?.seq) {
        val ev = navEvent ?: return@LaunchedEffect
        val hasMultiVols = curVolumes.size > 1
        when (ev.command) {
            SetupNavCommand.BACK -> {
                if (stepIndex > 0) stepIndex -= 1 else onBackAtFirstStep()
            }
            SetupNavCommand.LEFT -> {
                focusTarget = when (focusTarget) {
                    FOCUS_FOOTER_RIGHT -> FOCUS_FOOTER_LEFT
                    FOCUS_THEME_DARK -> FOCUS_THEME_LIGHT
                    FOCUS_PICK_SAVES -> FOCUS_PICK_BUILDS
                    FOCUS_VOL_1 -> FOCUS_VOL_0
                    else -> focusTarget
                }
            }
            SetupNavCommand.RIGHT -> {
                focusTarget = when (focusTarget) {
                    FOCUS_FOOTER_LEFT -> FOCUS_FOOTER_RIGHT
                    FOCUS_THEME_LIGHT -> FOCUS_THEME_DARK
                    FOCUS_PICK_BUILDS -> if (!curSameFolders) FOCUS_PICK_SAVES else FOCUS_PICK_BUILDS
                    FOCUS_VOL_0 -> if (hasMultiVols) FOCUS_VOL_1 else FOCUS_VOL_0
                    else -> focusTarget
                }
            }
            SetupNavCommand.UP -> {
                focusTarget = when (curStep) {
                    SetupStep.WELCOME -> focusTarget
                    SetupStep.THEME -> when (focusTarget) {
                        FOCUS_FOOTER_LEFT -> FOCUS_THEME_SYSTEM
                        FOCUS_FOOTER_RIGHT -> FOCUS_THEME_SYSTEM
                        FOCUS_THEME_SYSTEM -> if (currentThemeMode == AppThemeMode.DARK) FOCUS_THEME_DARK else FOCUS_THEME_LIGHT
                        else -> focusTarget
                    }
                    SetupStep.GAME_FOLDER -> when (focusTarget) {
                        FOCUS_FOOTER_LEFT, FOCUS_FOOTER_RIGHT -> if (hasMultiVols) FOCUS_VOL_0 else FOCUS_PICK_BUILDS
                        FOCUS_VOL_0, FOCUS_VOL_1 -> FOCUS_PICK_BUILDS
                        FOCUS_PICK_BUILDS, FOCUS_PICK_SAVES -> FOCUS_TOGGLE_SAME
                        FOCUS_TOGGLE_SAME -> FOCUS_PICK_FOLDER
                        else -> focusTarget
                    }
                }
            }
            SetupNavCommand.DOWN -> {
                focusTarget = when (curStep) {
                    SetupStep.WELCOME -> focusTarget
                    SetupStep.THEME -> when (focusTarget) {
                        FOCUS_THEME_LIGHT, FOCUS_THEME_DARK -> FOCUS_THEME_SYSTEM
                        FOCUS_THEME_SYSTEM -> FOCUS_FOOTER_RIGHT
                        else -> focusTarget
                    }
                    SetupStep.GAME_FOLDER -> when (focusTarget) {
                        FOCUS_PICK_FOLDER -> FOCUS_TOGGLE_SAME
                        FOCUS_TOGGLE_SAME -> FOCUS_PICK_BUILDS
                        FOCUS_PICK_BUILDS, FOCUS_PICK_SAVES -> if (hasMultiVols) FOCUS_VOL_0 else FOCUS_FOOTER_RIGHT
                        FOCUS_VOL_0, FOCUS_VOL_1 -> FOCUS_FOOTER_RIGHT
                        else -> focusTarget
                    }
                }
            }
            SetupNavCommand.CONFIRM -> {
                when (focusTarget) {
                    FOCUS_FOOTER_LEFT -> {
                        if (stepIndex == 0) onCompleteSetup() else stepIndex -= 1
                    }
                    FOCUS_FOOTER_RIGHT -> {
                        if (stepIndex < steps.lastIndex) stepIndex += 1 else onCompleteSetup()
                    }
                    FOCUS_THEME_LIGHT -> {
                        onSelectTheme(AppThemeMode.LIGHT)
                        focusTarget = FOCUS_FOOTER_RIGHT
                    }
                    FOCUS_THEME_DARK -> {
                        onSelectTheme(AppThemeMode.DARK)
                        focusTarget = FOCUS_FOOTER_RIGHT
                    }
                    FOCUS_THEME_SYSTEM -> {
                        onSelectTheme(AppThemeMode.SYSTEM)
                        focusTarget = FOCUS_FOOTER_RIGHT
                    }
                    FOCUS_PICK_FOLDER -> onSelectGameFolder()
                    FOCUS_TOGGLE_SAME -> onSameBuildsAndSavesChanged(!curSameFolders)
                    FOCUS_PICK_BUILDS -> onPickBuildsFolder()
                    FOCUS_PICK_SAVES -> onPickSavesFolder()
                    FOCUS_VOL_0 -> curVolumes.getOrNull(0)?.let { onSelectStorageVolume(it.id) }
                    FOCUS_VOL_1 -> curVolumes.getOrNull(1)?.let { onSelectStorageVolume(it.id) }
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .displayCutoutPadding()
    ) {
        // 1. Fixed Minimal Header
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

        // 2. Flexible Scrollable Center Stage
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
                            focusTarget = focusTarget,
                            onSelectTheme = { mode ->
                                onSelectTheme(mode)
                                focusTarget = when (mode) {
                                    AppThemeMode.LIGHT -> FOCUS_THEME_LIGHT
                                    AppThemeMode.DARK -> FOCUS_THEME_DARK
                                    AppThemeMode.SYSTEM -> FOCUS_THEME_SYSTEM
                                }
                            }
                        )
                        SetupStep.GAME_FOLDER -> GameFolderStepContent(
                            gameFolderUris = gameFolderUris,
                            discoveredGameCount = discoveredGameCount,
                            storageVolumes = storageVolumes,
                            selectedStorageVolumeId = selectedStorageVolumeId,
                            sameBuildsAndSaves = sameBuildsAndSaves,
                            buildsLocationDisplay = buildsLocationDisplay,
                            savesLocationDisplay = savesLocationDisplay,
                            focusTarget = focusTarget,
                            onSelectGameFolder = {
                                focusTarget = FOCUS_PICK_FOLDER
                                onSelectGameFolder()
                            },
                            onRemoveGameFolder = onRemoveGameFolder,
                            onSameBuildsAndSavesChanged = { same ->
                                focusTarget = FOCUS_TOGGLE_SAME
                                onSameBuildsAndSavesChanged(same)
                            },
                            onPickBuildsFolder = {
                                focusTarget = FOCUS_PICK_BUILDS
                                onPickBuildsFolder()
                            },
                            onPickSavesFolder = {
                                focusTarget = FOCUS_PICK_SAVES
                                onPickSavesFolder()
                            },
                            onSelectStorageVolume = { idx, volId ->
                                focusTarget = if (idx == 0) FOCUS_VOL_0 else FOCUS_VOL_1
                                onSelectStorageVolume(volId)
                            }
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = palette.divider)

        // 3. Pinned Equal-Sized Footer Buttons with live breathing cyan cursor
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.glassNavBar)
                .padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SetupPillButton(
                text = if (stepIndex == 0) "Skip" else "Back",
                isPrimary = false,
                focused = focusTarget == FOCUS_FOOTER_LEFT,
                onClick = {
                    focusTarget = FOCUS_FOOTER_LEFT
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

            SetupPillButton(
                text = if (stepIndex < steps.lastIndex) "Next" else "Finish",
                isPrimary = true,
                primaryColor = if (stepIndex == steps.lastIndex) UNativeAccentGreen else palette.accentPrimary,
                focused = focusTarget == FOCUS_FOOTER_RIGHT,
                onClick = {
                    focusTarget = FOCUS_FOOTER_RIGHT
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
private fun SetupPillButton(
    text: String,
    isPrimary: Boolean,
    focused: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primaryColor: Color = LocalUNativeColors.current.accentPrimary,
    selected: Boolean = false,
    leadingIcon: (@Composable () -> Unit)? = null
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(12.dp)
    val bg = when {
        isPrimary -> primaryColor
        selected -> palette.accentPrimary.copy(alpha = if (palette.isDark) 0.22f else 0.12f)
        else -> palette.pillBackground
    }
    val fg = when {
        isPrimary -> Color.White
        selected -> palette.accentPrimary
        else -> palette.textPrimary
    }

    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 42.dp)
            .explicitBreathingCursor(
                active = focused,
                cornerRadius = 12.dp,
                scaleWhenActive = 1.035f
            )
            .clip(shape)
            .background(bg)
            .then(
                if (!isPrimary) {
                    Modifier.border(
                        1.dp,
                        if (selected) palette.accentPrimary.copy(alpha = 0.7f) else palette.glassBorder,
                        shape
                    )
                } else Modifier
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leadingIcon != null) {
            leadingIcon()
            Spacer(Modifier.width(7.dp))
        }
        Text(
            text = text,
            color = fg,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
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
    focusTarget: Int,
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
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .explicitBreathingCursor(
                        active = focusTarget == FOCUS_THEME_LIGHT,
                        cornerRadius = 16.dp,
                        scaleWhenActive = 1.03f
                    )
            ) {
                ThemePreviewCard(
                    mode = AppThemeMode.LIGHT,
                    title = "Light",
                    subtitle = "Classic Pearl",
                    selected = currentThemeMode == AppThemeMode.LIGHT,
                    onClick = { onSelectTheme(AppThemeMode.LIGHT) },
                    modifier = Modifier.fillMaxWidth(),
                    externalFocusControlled = true
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .explicitBreathingCursor(
                        active = focusTarget == FOCUS_THEME_DARK,
                        cornerRadius = 16.dp,
                        scaleWhenActive = 1.03f
                    )
            ) {
                ThemePreviewCard(
                    mode = AppThemeMode.DARK,
                    title = "Dark",
                    subtitle = "Midnight Slate",
                    selected = currentThemeMode == AppThemeMode.DARK,
                    onClick = { onSelectTheme(AppThemeMode.DARK) },
                    modifier = Modifier.fillMaxWidth(),
                    externalFocusControlled = true
                )
            }
        }

        SetupPillButton(
            text = "Match System Theme",
            isPrimary = false,
            selected = currentThemeMode == AppThemeMode.SYSTEM,
            focused = focusTarget == FOCUS_THEME_SYSTEM,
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
    sameBuildsAndSaves: Boolean,
    buildsLocationDisplay: String,
    savesLocationDisplay: String,
    focusTarget: Int,
    onSelectGameFolder: () -> Unit,
    onRemoveGameFolder: (String) -> Unit,
    onSameBuildsAndSavesChanged: (Boolean) -> Unit,
    onPickBuildsFolder: () -> Unit,
    onPickSavesFolder: () -> Unit,
    onSelectStorageVolume: (Int, String) -> Unit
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

        SetupPillButton(
            text = if (gameFolderUris.isEmpty()) "Select Game Folder" else "Add Another Folder",
            isPrimary = true,
            focused = focusTarget == FOCUS_PICK_FOLDER,
            onClick = onSelectGameFolder,
            leadingIcon = {
                Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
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
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onRemoveGameFolder(uri) }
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

        // Builds & Saves Folder Configuration (same folder or two separate folders)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(palette.glassCard)
                .border(1.dp, palette.glassBorder, RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.SdStorage, null, tint = palette.accentPrimary, modifier = Modifier.size(15.dp))
                    Text(
                        text = "Builds & Saves Folders",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                }
                SetupPillButton(
                    text = if (sameBuildsAndSaves) "Same Folder" else "Separate Folders",
                    isPrimary = false,
                    selected = sameBuildsAndSaves,
                    focused = focusTarget == FOCUS_TOGGLE_SAME,
                    onClick = { onSameBuildsAndSavesChanged(!sameBuildsAndSaves) }
                )
            }

            if (sameBuildsAndSaves) {
                Text(
                    text = "Shared root: ${buildsLocationDisplay.ifBlank { "Default App Storage" }} (each game saved under its game name)",
                    fontSize = 11.sp,
                    color = palette.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                SetupPillButton(
                    text = "Choose Builds & Saves Folder",
                    isPrimary = false,
                    focused = focusTarget == FOCUS_PICK_BUILDS,
                    onClick = onPickBuildsFolder,
                    modifier = Modifier.fillMaxWidth(),
                    leadingIcon = { Icon(Icons.Rounded.FolderOpen, null, tint = palette.textPrimary, modifier = Modifier.size(15.dp)) }
                )
            } else {
                Text(
                    text = "Builds: ${buildsLocationDisplay.ifBlank { "Default" }}\nSaves: ${savesLocationDisplay.ifBlank { "Default" }}",
                    fontSize = 11.sp,
                    color = palette.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SetupPillButton(
                        text = "Builds Folder",
                        isPrimary = false,
                        focused = focusTarget == FOCUS_PICK_BUILDS,
                        onClick = onPickBuildsFolder,
                        modifier = Modifier.weight(1f)
                    )
                    SetupPillButton(
                        text = "Saves Folder",
                        isPrimary = false,
                        focused = focusTarget == FOCUS_PICK_SAVES,
                        onClick = onPickSavesFolder,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (storageVolumes.size > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    storageVolumes.take(2).forEachIndexed { idx, vol ->
                        val isSelected = selectedStorageVolumeId == vol.id ||
                            (selectedStorageVolumeId.isBlank() && vol.isRemovableSdCard)
                        val isFocusedVol = focusTarget == (if (idx == 0) FOCUS_VOL_0 else FOCUS_VOL_1)
                        SetupPillButton(
                            text = "${if (vol.isRemovableSdCard) "SD Card" else "Internal"} (${StorageManager.formatBytes(vol.freeBytes)})",
                            isPrimary = false,
                            selected = isSelected,
                            focused = isFocusedVol,
                            onClick = { onSelectStorageVolume(idx, vol.id) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}
