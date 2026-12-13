package org.unative.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import org.unative.app.gpu.InstalledGpuDriver
import org.unative.app.model.AppThemeMode
import org.unative.app.model.BuildResultInfo
import org.unative.app.model.UNativeSettings
import org.unative.app.model.WuaGameEntry
import org.unative.app.storage.StorageManager
import org.unative.app.storage.StorageVolumeOption
import org.unative.app.ui.components.ConsoleGlassCard
import org.unative.app.ui.components.ConsoleMainTopBar
import org.unative.app.ui.components.ConsolePrimaryButton
import org.unative.app.ui.components.ConsoleSecondaryButton
import org.unative.app.ui.components.ControllerHintStrip
import org.unative.app.ui.components.HorizonBackdrop
import org.unative.app.ui.components.ProvideCursorBreath
import org.unative.app.ui.components.TopBarAction
import org.unative.app.ui.components.consoleFocusable
import org.unative.app.ui.screens.BuildScreen
import org.unative.app.ui.screens.GamePageScreen
import org.unative.app.ui.screens.HomeNavEvent
import org.unative.app.ui.screens.LibraryScreen
import org.unative.app.ui.screens.SettingsScreen
import org.unative.app.ui.screens.SetupNavEvent
import org.unative.app.ui.screens.SetupWizardScreen
import org.unative.app.ui.state.BuildHistoryEntry
import org.unative.app.ui.state.FrameGenMode
import org.unative.app.ui.state.PerGameProfile
import org.unative.app.ui.state.PlaytimeStats
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeTheme

@Composable
fun UNativeAppShell(
    settings: UNativeSettings,
    setupCompleted: Boolean,
    showControllerHints: Boolean,
    globalFrameGen: FrameGenMode,
    globalAsyncShaders: Boolean,
    currentTab: Int,
    openGamePage: WuaGameEntry?,
    openGamePageInitialTab: Int,
    perGameProfiles: Map<String, PerGameProfile>,
    homeTopBarFocused: Boolean,
    focusedTopBarIndex: Int,
    homeNavEvent: HomeNavEvent?,
    setupNavEvent: SetupNavEvent?,
    games: List<WuaGameEntry>,
    activeBuildGame: WuaGameEntry?,
    isBuilding: Boolean,
    lastBuildResult: BuildResultInfo?,
    buildHistory: List<BuildHistoryEntry>,
    playtimeByTitleId: Map<String, PlaytimeStats>,
    diagnosticsText: String,
    statusBanner: String?,
    buildLocationPath: String,
    installedDrivers: List<InstalledGpuDriver>,
    storageVolumes: List<StorageVolumeOption>,
    gameFolderUris: List<String>,
    cacheSizeBytes: Long,
    controllerConnected: Boolean,
    controllerName: String?,
    showBuildLocationDialog: Boolean,
    hasPendingBuildGame: Boolean,
    showLibraryFilterDialog: Boolean,
    showExitPrompt: Boolean,
    exitPromptTick: Int,
    onTopBarActionClick: (TopBarAction) -> Unit,
    onRequestFocusTopBar: () -> Unit,
    onRequestFocusGrid: () -> Unit,
    onOpenGamePage: (WuaGameEntry, Int) -> Unit,
    onCloseGamePage: () -> Unit,
    onUpdatePerGameProfile: (PerGameProfile) -> Unit,
    onResetPerGameProfile: (String) -> Unit,
    onClearGameShaderCache: (WuaGameEntry) -> Unit,
    onDriverDownloadedForGame: (InstalledGpuDriver) -> Unit,
    onSelectTab: (Int) -> Unit,
    onSelectGame: (WuaGameEntry) -> Unit,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onShowControllerHintsChanged: (Boolean) -> Unit,
    onGlobalFrameGenChanged: (FrameGenMode) -> Unit,
    onGlobalAsyncShadersChanged: (Boolean) -> Unit,
    onCompleteSetup: () -> Unit,
    onBackAtFirstSetupStep: () -> Unit,
    onRerunSetup: () -> Unit,
    onSelectGameFolderClick: () -> Unit,
    onImportWuaClick: () -> Unit,
    onRescanFoldersClick: () -> Unit,
    onRemoveGameFolderClick: (String) -> Unit,
    onDismissLibraryFilter: () -> Unit,
    onShareLogsClick: (String?) -> Unit,
    onDismissBanner: () -> Unit,
    onBuildClick: (WuaGameEntry) -> Unit,
    onPlayClick: (WuaGameEntry) -> Unit,
    onChangeBuildLocationClick: () -> Unit,
    onRefreshDiagnostics: () -> Unit,
    onClearBuildHistory: () -> Unit,
    onSettingsChanged: (UNativeSettings) -> Unit,
    onInstallDriverZipClick: () -> Unit,
    onDriverDownloadedAndInstalled: (InstalledGpuDriver) -> Unit,
    onDeleteDriverClick: (InstalledGpuDriver) -> Unit,
    onClearCacheClick: () -> Unit,
    onSelectStorageVolumeInDialog: (String) -> Unit,
    onConfirmBuildLocationDialog: () -> Unit,
    onDismissBuildLocationDialog: () -> Unit
) {
    var libraryHasActiveFilter by remember { mutableStateOf(false) }

    UNativeTheme(themeMode = settings.themeMode) {
        ProvideCursorBreath {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onPreviewKeyEvent { ev ->
                        if (!setupCompleted || openGamePage != null || showBuildLocationDialog || showLibraryFilterDialog) {
                            return@onPreviewKeyEvent false
                        }
                        if (ev.type == KeyEventType.KeyDown) {
                            when (ev.key) {
                                Key.ButtonL1 -> {
                                    onSelectTab((currentTab + 2) % 3)
                                    true
                                }
                                Key.ButtonR1 -> {
                                    onSelectTab((currentTab + 1) % 3)
                                    true
                                }
                                else -> false
                            }
                        } else false
                    }
            ) {
                HorizonBackdrop()

                if (!setupCompleted) {
                    SetupWizardScreen(
                        currentThemeMode = settings.themeMode,
                        gameFolderUris = gameFolderUris,
                        discoveredGameCount = games.size,
                        storageVolumes = storageVolumes,
                        selectedStorageVolumeId = settings.dataStorageVolumeId,
                        controllerConnected = controllerConnected,
                        showControllerHints = showControllerHints,
                        navEvent = setupNavEvent,
                        onSelectTheme = onSelectThemeMode,
                        onSelectGameFolder = onSelectGameFolderClick,
                        onRemoveGameFolder = onRemoveGameFolderClick,
                        onSelectStorageVolume = { volId ->
                            onSettingsChanged(settings.copy(dataStorageVolumeId = volId))
                        },
                        onCompleteSetup = onCompleteSetup,
                        onBackAtFirstStep = onBackAtFirstSetupStep
                    )
                } else if (openGamePage != null) {
                    val activeProfile = perGameProfiles[openGamePage.titleId] ?: PerGameProfile(openGamePage.titleId)
                    val latestBuildForGame = remember(buildHistory, openGamePage.titleId) {
                        buildHistory.firstOrNull { it.titleId == openGamePage.titleId }
                    }
                    GamePageScreen(
                        game = openGamePage,
                        initialTabIndex = openGamePageInitialTab,
                        globalSettings = settings,
                        globalFrameGen = globalFrameGen,
                        globalAsyncShaders = globalAsyncShaders,
                        profile = activeProfile,
                        playtimeStats = playtimeByTitleId[openGamePage.titleId],
                        latestBuildEntry = latestBuildForGame,
                        installedDrivers = installedDrivers,
                        buildLocationPath = buildLocationPath,
                        isBuilding = isBuilding,
                        onBackClick = onCloseGamePage,
                        onPlayClick = { onPlayClick(openGamePage) },
                        onBuildClick = { onBuildClick(openGamePage) },
                        onProfileChanged = onUpdatePerGameProfile,
                        onResetProfile = { onResetPerGameProfile(openGamePage.titleId) },
                        onInstallDriverZipClick = onInstallDriverZipClick,
                        onDriverDownloadedForGame = onDriverDownloadedForGame,
                        onChangeBuildLocationClick = onChangeBuildLocationClick,
                        onClearGameShaderCacheClick = { onClearGameShaderCache(openGamePage) },
                        onShareLogsClick = { onShareLogsClick(openGamePage.titleName) }
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .displayCutoutPadding()
                    ) {
                        // Main-Reference open top icon bar + clock/battery readout
                        ConsoleMainTopBar(
                            currentTab = currentTab,
                            focusedTopBarIndex = if (currentTab == 0 && homeTopBarFocused) focusedTopBarIndex else null,
                            isBuilding = isBuilding,
                            hasActiveFilter = libraryHasActiveFilter,
                            controllerConnected = controllerConnected,
                            onActionClick = onTopBarActionClick
                        )

                        // Full-width Tab Stage
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        ) {
                            AnimatedContent(
                                targetState = currentTab,
                                transitionSpec = {
                                    val dir = if (targetState >= initialState) 1 else -1
                                    (fadeIn(tween(180)) + slideInVertically(tween(200)) { dir * it / 32 }) togetherWith
                                        (fadeOut(tween(120)) + slideOutVertically(tween(140)) { -dir * it / 40 })
                                },
                                label = "mainTabTransition"
                            ) { tab ->
                                when (tab) {
                                    0 -> LibraryScreen(
                                        games = games,
                                        statusBanner = statusBanner,
                                        playtimeByTitleId = playtimeByTitleId,
                                        perGameProfiles = perGameProfiles,
                                        isGridFocused = !homeTopBarFocused,
                                        navEvent = homeNavEvent,
                                        showFilterDialog = showLibraryFilterDialog,
                                        onRequestFocusTopBar = onRequestFocusTopBar,
                                        onRequestFocusGrid = onRequestFocusGrid,
                                        onDismissFilterDialog = onDismissLibraryFilter,
                                        onFilterActiveChanged = { libraryHasActiveFilter = it },
                                        onSelectGameFolderClick = onSelectGameFolderClick,
                                        onImportWuaClick = onImportWuaClick,
                                        onRescanFoldersClick = onRescanFoldersClick,
                                        onShareLogsClick = { onShareLogsClick(null) },
                                        onOpenGamePage = onOpenGamePage,
                                        onPlayClick = onPlayClick,
                                        onSelectGame = onSelectGame,
                                        onDismissBanner = onDismissBanner
                                    )
                                    1 -> BuildScreen(
                                        activeBuildGame = activeBuildGame,
                                        buildLocationPath = buildLocationPath,
                                        isBuilding = isBuilding,
                                        lastResult = lastBuildResult,
                                        diagnosticsText = diagnosticsText,
                                        allGames = games,
                                        buildHistory = buildHistory,
                                        onGoToLibraryClick = { onSelectTab(0) },
                                        onChangeBuildLocationClick = onChangeBuildLocationClick,
                                        onRunBuild = onBuildClick,
                                        onLaunchGame = onPlayClick,
                                        onOpenGamePage = { g -> onOpenGamePage(g, 0) },
                                        onRefreshDiagnostics = onRefreshDiagnostics,
                                        onShareLogsClick = onShareLogsClick,
                                        onClearHistoryClick = onClearBuildHistory
                                    )
                                    else -> SettingsScreen(
                                        settings = settings,
                                        installedDrivers = installedDrivers,
                                        storageVolumes = storageVolumes,
                                        gameFolderUris = gameFolderUris,
                                        cacheSizeBytes = cacheSizeBytes,
                                        controllerConnected = controllerConnected,
                                        controllerName = controllerName,
                                        showControllerHints = showControllerHints,
                                        globalFrameGen = globalFrameGen,
                                        globalAsyncShaders = globalAsyncShaders,
                                        onShowControllerHintsChanged = onShowControllerHintsChanged,
                                        onGlobalFrameGenChanged = onGlobalFrameGenChanged,
                                        onGlobalAsyncShadersChanged = onGlobalAsyncShadersChanged,
                                        onSettingsChanged = onSettingsChanged,
                                        onInstallDriverZipClick = onInstallDriverZipClick,
                                        onDriverDownloadedAndInstalled = onDriverDownloadedAndInstalled,
                                        onDeleteDriverClick = onDeleteDriverClick,
                                        onAddGameFolderClick = onSelectGameFolderClick,
                                        onRemoveGameFolderClick = onRemoveGameFolderClick,
                                        onClearCacheClick = onClearCacheClick,
                                        onRescanFoldersClick = onRescanFoldersClick,
                                        onRerunSetupClick = onRerunSetup,
                                        onShareLogsClick = { onShareLogsClick(null) }
                                    )
                                }
                            }
                        }

                        // Opt-in Controller Hints Strip (OFF by default; toggleable in Settings -> Appearance)
                        if (showControllerHints && controllerConnected) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                ControllerHintStrip(
                                    hints = when (currentTab) {
                                        0 -> listOf("D-Pad" to "Browse", "A" to "Open Game", "X" to "Profile", "L1/R1" to "Tabs")
                                        1 -> listOf("D-Pad" to "Navigate", "A" to "Select", "B" to "Home")
                                        else -> listOf("D-Pad" to "Adjust", "A" to "Toggle", "B" to "Home")
                                    }
                                )
                            }
                        }
                    }
                }

                // Buttery, clean double-press B / Back exit confirmation pill on Home
                ExitConfirmPillOverlay(
                    visible = showExitPrompt,
                    tick = exitPromptTick,
                    controllerConnected = controllerConnected,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 26.dp)
                )

                if (showBuildLocationDialog) {
                    BuildLocationDialog(
                        volumes = storageVolumes,
                        selectedVolumeId = settings.dataStorageVolumeId,
                        hasPendingBuild = hasPendingBuildGame,
                        onSelectVolume = onSelectStorageVolumeInDialog,
                        onConfirm = onConfirmBuildLocationDialog,
                        onDismiss = onDismissBuildLocationDialog
                    )
                }
            }
        }
    }
}

@Composable
private fun ExitConfirmPillOverlay(
    visible: Boolean,
    tick: Int,
    controllerConnected: Boolean,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    val countdown = remember { Animatable(1f) }
    LaunchedEffect(visible, tick) {
        if (visible) {
            countdown.snapTo(1f)
            countdown.animateTo(0f, animationSpec = tween(durationMillis = 2400, easing = LinearEasing))
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(
            animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
            initialOffsetY = { it / 2 }
        ) + fadeIn(tween(180)),
        exit = slideOutVertically(
            animationSpec = tween(180),
            targetOffsetY = { it / 2 }
        ) + fadeOut(tween(160)),
        modifier = modifier
    ) {
        val shape = RoundedCornerShape(18.dp)
        Column(
            modifier = Modifier
                .shadow(12.dp, shape, ambientColor = Color.Black.copy(alpha = 0.25f))
                .clip(shape)
                .background(palette.glassCardElevated.copy(alpha = 0.96f))
                .border(1.dp, palette.accentPrimary.copy(alpha = 0.55f), shape)
                .padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ExitToApp,
                    contentDescription = null,
                    tint = palette.accentPrimary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = if (controllerConnected) "Press B again to exit" else "Press Back again to exit",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary
                )
            }
            Box(
                modifier = Modifier
                    .width(160.dp)
                    .height(2.5.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(palette.glassBorder)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(countdown.value.coerceIn(0f, 1f))
                        .clip(RoundedCornerShape(999.dp))
                        .background(palette.accentPrimary)
                )
            }
        }
    }
}

@Composable
private fun BuildLocationDialog(
    volumes: List<StorageVolumeOption>,
    selectedVolumeId: String,
    hasPendingBuild: Boolean,
    onSelectVolume: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalUNativeColors.current
    val firstVolFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos {}
        runCatching { firstVolFocus.requestFocus() }
    }
    Dialog(onDismissRequest = onDismiss) {
        ConsoleGlassCard(
            modifier = Modifier.widthIn(min = 310.dp, max = 480.dp),
            cornerRadius = 20.dp,
            elevated = true,
            contentPadding = PaddingValues(20.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Rounded.SdStorage, null, tint = palette.accentPrimary, modifier = Modifier.size(22.dp))
                Text(
                    text = "Choose Build Storage",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Select where U Native saves compiled ARM64 builds, shader caches, and game saves.",
                fontSize = 12.5.sp,
                color = palette.textSecondary
            )
            Spacer(Modifier.height(14.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                volumes.forEachIndexed { idx, vol ->
                    val isSelected = selectedVolumeId == vol.id ||
                        (selectedVolumeId.isBlank() && vol.isRemovableSdCard) ||
                        (selectedVolumeId.isBlank() && volumes.size == 1)
                    val shape = RoundedCornerShape(14.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (idx == 0) Modifier.focusRequester(firstVolFocus) else Modifier)
                            .consoleFocusable(
                                cornerRadius = 14.dp,
                                scaleOnFocus = 1.02f,
                                isSelected = isSelected,
                                onClick = { onSelectVolume(vol.id) }
                            )
                            .background(
                                if (isSelected) palette.accentPrimary.copy(alpha = if (palette.isDark) 0.18f else 0.10f)
                                else palette.glassCardSubtle,
                                shape
                            )
                            .border(
                                width = if (isSelected) 1.4.dp else 1.dp,
                                color = if (isSelected) palette.accentPrimary.copy(alpha = 0.7f) else palette.glassBorder,
                                shape = shape
                            )
                            .padding(horizontal = 13.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .border(2.dp, if (isSelected) palette.accentPrimary else palette.textMuted, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isSelected) {
                                Icon(Icons.Rounded.CheckCircle, null, tint = palette.accentPrimary, modifier = Modifier.size(18.dp))
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(vol.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                            Text(
                                "${StorageManager.formatBytes(vol.freeBytes)} free",
                                fontSize = 11.5.sp,
                                color = palette.textSecondary
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ConsoleSecondaryButton(text = "Cancel", onClick = onDismiss)
                Spacer(Modifier.width(8.dp))
                ConsolePrimaryButton(
                    text = if (hasPendingBuild) "Save & Build" else "Save Location",
                    onClick = onConfirm
                )
            }
        }
    }
}
