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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.unative.app.gpu.InstalledGpuDriver
import org.unative.app.model.AppThemeMode
import org.unative.app.model.UNativeSettings
import org.unative.app.model.WuaGameEntry
import org.unative.app.service.AotBuildProgressSnapshot
import org.unative.app.storage.StorageManager
import org.unative.app.storage.StorageVolumeOption
import org.unative.app.ui.components.BuildCrashPromptContent
import org.unative.app.ui.components.ConsoleMainTopBar
import org.unative.app.ui.components.ConsolePrimaryButton
import org.unative.app.ui.components.ConsoleSecondaryButton
import org.unative.app.ui.components.ConsoleToggleSwitch
import org.unative.app.ui.components.ControllerHintStrip
import org.unative.app.ui.components.FloatingConsoleSheet
import org.unative.app.ui.components.FloatingSheetHeader
import org.unative.app.ui.components.FloatingToastNotification
import org.unative.app.ui.components.HorizonBackdrop
import org.unative.app.ui.components.OledBuildSleepCurtain
import org.unative.app.ui.components.ProvideCursorBreath
import org.unative.app.ui.components.TopBarAction
import org.unative.app.ui.components.UpdateAvailableSheetContent
import org.unative.app.ui.components.consoleFocusable
import org.unative.app.ui.screens.BuildScreen
import org.unative.app.ui.screens.DriverDownloaderSheetContent
import org.unative.app.ui.screens.GameMenuNavEvent
import org.unative.app.ui.screens.GamePageScreen
import org.unative.app.ui.screens.HomeNavEvent
import org.unative.app.ui.screens.LibraryFilterSortSheetContent
import org.unative.app.ui.screens.LibraryScreen
import org.unative.app.ui.screens.LibrarySortOrder
import org.unative.app.ui.screens.LibraryViewFilter
import org.unative.app.ui.screens.SettingsScreen
import org.unative.app.ui.screens.SetupNavEvent
import org.unative.app.ui.screens.SetupWizardScreen
import org.unative.app.ui.state.AppUpdateChecker
import org.unative.app.ui.state.AppUpdateDownloadState
import org.unative.app.ui.state.AppUpdateInfo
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
    isSleepScreenActive: Boolean,
    currentTab: Int,
    openGamePage: WuaGameEntry?,
    openGamePageInitialTab: Int,
    gameMenuNavEvent: GameMenuNavEvent?,
    crashedBuildAlert: Pair<String, String>?,
    crashPromptButtonIndex: Int = 1,
    perGameProfiles: Map<String, PerGameProfile>,
    homeTopBarFocused: Boolean,
    focusedTopBarIndex: Int,
    homeNavEvent: HomeNavEvent?,
    setupNavEvent: SetupNavEvent?,
    games: List<WuaGameEntry>,
    isScanningLibrary: Boolean = false,
    buildSnapshot: AotBuildProgressSnapshot,
    isLoadingLaunch: Boolean,
    buildHistory: List<BuildHistoryEntry>,
    playtimeByTitleId: Map<String, PlaytimeStats>,
    statusBanner: String?,
    statusBannerTick: Int,
    buildLocationPath: String,
    savesLocationPath: String,
    sameBuildsAndSaves: Boolean,
    hasCustomStorageFolders: Boolean,
    pendingBuildGameName: String?,
    installedDrivers: List<InstalledGpuDriver>,
    storageVolumes: List<StorageVolumeOption>,
    gameFolderUris: List<String>,
    cacheSizeBytes: Long,
    controllerConnected: Boolean,
    controllerName: String?,
    showBuildLocationDialog: Boolean,
    hasPendingBuildGame: Boolean,
    showLibraryFilterDialog: Boolean,
    showDriverDownloader: Boolean,
    availableUpdate: AppUpdateInfo? = null,
    showUpdateDialog: Boolean = false,
    isCheckingUpdate: Boolean = false,
    updateDownloadState: AppUpdateDownloadState = AppUpdateDownloadState(),
    updatePromptButtonIndex: Int = 1,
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
    onOpenDriverDownloader: () -> Unit,
    onDismissDriverDownloader: () -> Unit,
    onDriverDownloaded: (InstalledGpuDriver) -> Unit,
    onDismissCrashAlert: () -> Unit,
    onSelectTab: (Int) -> Unit,
    onSelectGame: (WuaGameEntry) -> Unit,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onShowControllerHintsChanged: (Boolean) -> Unit,
    onGlobalFrameGenChanged: (FrameGenMode) -> Unit,
    onGlobalAsyncShadersChanged: (Boolean) -> Unit,
    onEnterSleepScreenClick: () -> Unit,
    onWakeSleepScreenClick: () -> Unit,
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
    onClearBuildHistory: () -> Unit,
    onSettingsChanged: (UNativeSettings) -> Unit,
    onInstallDriverZipClick: () -> Unit,
    onDeleteDriverClick: (InstalledGpuDriver) -> Unit,
    onClearCacheClick: () -> Unit,
    onSameBuildsAndSavesChanged: (Boolean) -> Unit,
    onPickBuildsFolderClick: () -> Unit,
    onPickSavesFolderClick: () -> Unit,
    onResetCustomStorageFoldersClick: () -> Unit,
    onSelectStorageVolumeInDialog: (String) -> Unit,
    onConfirmBuildLocationDialog: () -> Unit,
    onDismissBuildLocationDialog: () -> Unit,
    onOpenUpdateSheetClick: () -> Unit = {},
    onDismissUpdateSheet: () -> Unit = {},
    onCheckForUpdateClick: () -> Unit = {},
    onDownloadAndInstallUpdateClick: () -> Unit = {},
    onOpenUpdateInBrowserClick: () -> Unit = {},
    logRefreshTick: Int = 0
) {
    var activeFilter by remember { mutableStateOf(LibraryViewFilter.ALL) }
    var activeSort by remember { mutableStateOf(LibrarySortOrder.ALPHABETICAL) }
    val hasActiveFilterOrSort = activeFilter != LibraryViewFilter.ALL || activeSort != LibrarySortOrder.ALPHABETICAL

    // Cache last opened game & crash alert so pop-out exit animations render smoothly
    var cachedGameSheetEntry by remember { mutableStateOf<WuaGameEntry?>(null) }
    LaunchedEffect(openGamePage) {
        if (openGamePage != null) cachedGameSheetEntry = openGamePage
    }
    var cachedCrashAlert by remember { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(crashedBuildAlert) {
        if (crashedBuildAlert != null) cachedCrashAlert = crashedBuildAlert
    }

    val anyPopupOpen = openGamePage != null ||
        showBuildLocationDialog ||
        showLibraryFilterDialog ||
        showDriverDownloader ||
        showUpdateDialog ||
        crashedBuildAlert != null

    val effectiveBuilding = buildSnapshot.isBuilding || isLoadingLaunch

    UNativeTheme(themeMode = settings.themeMode) {
        ProvideCursorBreath {
            Box(modifier = Modifier.fillMaxSize()) {
                HorizonBackdrop()

                if (!setupCompleted) {
                    SetupWizardScreen(
                        currentThemeMode = settings.themeMode,
                        gameFolderUris = gameFolderUris,
                        discoveredGameCount = games.size,
                        storageVolumes = storageVolumes,
                        selectedStorageVolumeId = settings.dataStorageVolumeId,
                        sameBuildsAndSaves = sameBuildsAndSaves,
                        buildsLocationDisplay = buildLocationPath,
                        savesLocationDisplay = savesLocationPath,
                        controllerConnected = controllerConnected,
                        showControllerHints = showControllerHints,
                        navEvent = setupNavEvent,
                        onSelectTheme = onSelectThemeMode,
                        onSelectGameFolder = onSelectGameFolderClick,
                        onRemoveGameFolder = onRemoveGameFolderClick,
                        onSelectStorageVolume = { volId ->
                            onSettingsChanged(settings.copy(dataStorageVolumeId = volId))
                        },
                        onSameBuildsAndSavesChanged = onSameBuildsAndSavesChanged,
                        onPickBuildsFolder = onPickBuildsFolderClick,
                        onPickSavesFolder = onPickSavesFolderClick,
                        onCompleteSetup = onCompleteSetup,
                        onBackAtFirstStep = onBackAtFirstSetupStep
                    )
                } else {
                    // Main Full-Tab Stage: Library (0), Builds (1), Settings (2)
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .displayCutoutPadding()
                    ) {
                        ConsoleMainTopBar(
                            currentTab = currentTab,
                            focusedTopBarIndex = if (currentTab == 0 && !anyPopupOpen && homeTopBarFocused) focusedTopBarIndex else null,
                            isBuilding = buildSnapshot.isBuilding,
                            hasActiveFilter = hasActiveFilterOrSort,
                            controllerConnected = controllerConnected,
                            availableUpdate = availableUpdate,
                            onUpdatePillClick = onOpenUpdateSheetClick,
                            onActionClick = onTopBarActionClick
                        )

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        ) {
                            AnimatedContent(
                                targetState = currentTab,
                                transitionSpec = {
                                    fadeIn(tween(150)) togetherWith fadeOut(tween(110))
                                },
                                label = "mainFullTabTransition"
                            ) { tab ->
                                when (tab) {
                                    0 -> LibraryScreen(
                                        games = games,
                                        isScanningLibrary = isScanningLibrary,
                                        activeFilter = activeFilter,
                                        activeSort = activeSort,
                                        playtimeByTitleId = playtimeByTitleId,
                                        perGameProfiles = perGameProfiles,
                                        isGridFocused = !anyPopupOpen && !homeTopBarFocused,
                                        navEvent = homeNavEvent,
                                        onRequestFocusTopBar = onRequestFocusTopBar,
                                        onRequestFocusGrid = onRequestFocusGrid,
                                        onResetFilterClick = { activeFilter = LibraryViewFilter.ALL },
                                        onSelectGameFolderClick = onSelectGameFolderClick,
                                        onImportWuaClick = onImportWuaClick,
                                        onShareLogsClick = { onShareLogsClick(null) },
                                        onOpenGamePage = onOpenGamePage,
                                        onPlayClick = onPlayClick,
                                        onSelectGame = onSelectGame
                                    )
                                    1 -> BuildScreen(
                                        activeBuildGame = buildSnapshot.activeGame,
                                        buildLocationPath = buildLocationPath,
                                        savesLocationPath = savesLocationPath,
                                        isBuilding = buildSnapshot.isBuilding,
                                        elapsedSeconds = buildSnapshot.elapsedSeconds,
                                        activeStageIndex = buildSnapshot.stageIndex,
                                        buildProgress = buildSnapshot.progress,
                                        buildFilesDone = buildSnapshot.filesDone,
                                        buildFilesTotal = buildSnapshot.filesTotal,
                                        buildBytesDone = buildSnapshot.bytesDone,
                                        buildBytesTotal = buildSnapshot.bytesTotal,
                                        buildDetail = buildSnapshot.detail,
                                        allGames = games,
                                        buildHistory = buildHistory,
                                        onEnterSleepScreenClick = onEnterSleepScreenClick,
                                        onGoToLibraryClick = { onSelectTab(0) },
                                        onChangeBuildLocationClick = onChangeBuildLocationClick,
                                        onRunBuild = onBuildClick,
                                        onLaunchGame = onPlayClick,
                                        onOpenGamePage = { g -> onOpenGamePage(g, 0) },
                                        onShareFailedLogClick = onShareLogsClick,
                                        onClearHistoryClick = onClearBuildHistory
                                    )
                                    else -> SettingsScreen(
                                        settings = settings,
                                        installedDrivers = installedDrivers,
                                        storageVolumes = storageVolumes,
                                        sameBuildsAndSaves = sameBuildsAndSaves,
                                        buildsLocationDisplay = buildLocationPath,
                                        savesLocationDisplay = savesLocationPath,
                                        hasCustomStorageFolders = hasCustomStorageFolders,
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
                                        onSameBuildsAndSavesChanged = onSameBuildsAndSavesChanged,
                                        onPickBuildsFolderClick = onPickBuildsFolderClick,
                                        onPickSavesFolderClick = onPickSavesFolderClick,
                                        onResetCustomStorageFoldersClick = onResetCustomStorageFoldersClick,
                                        onOpenDriverDownloaderClick = onOpenDriverDownloader,
                                        onSettingsChanged = onSettingsChanged,
                                        onInstallDriverZipClick = onInstallDriverZipClick,
                                        onDeleteDriverClick = onDeleteDriverClick,
                                        onAddGameFolderClick = onSelectGameFolderClick,
                                        onRemoveGameFolderClick = onRemoveGameFolderClick,
                                        onClearCacheClick = onClearCacheClick,
                                        onRescanFoldersClick = onRescanFoldersClick,
                                        onRerunSetupClick = onRerunSetup,
                                        onShareLogsClick = { onShareLogsClick(null) },
                                        availableUpdate = availableUpdate,
                                        isCheckingUpdate = isCheckingUpdate,
                                        onCheckForUpdateClick = onCheckForUpdateClick,
                                        onOpenUpdateSheetClick = onOpenUpdateSheetClick
                                    )
                                }
                            }
                        }

                        // Opt-in Controller Hints Strip (OFF by default; toggleable in Settings -> Appearance)
                        if (showControllerHints && controllerConnected && !anyPopupOpen) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                ControllerHintStrip(
                                    hints = when (currentTab) {
                                        0 -> listOf("D-Pad" to "Browse", "A" to "Play / Build", "Y" to "Game Menu", "L1/R1" to "Tabs")
                                        1 -> listOf("D-Pad" to "Navigate", "A" to "Select", "B" to "Home")
                                        else -> listOf("D-Pad" to "Adjust", "A" to "Toggle", "B" to "Home")
                                    }
                                )
                            }
                        }
                    }

                    // 1. Floating Game Menu Popup (ONLY the Game Menu pops up over the screen!)
                    FloatingConsoleSheet(
                        visible = openGamePage != null,
                        onDismiss = onCloseGamePage,
                        maxWidth = 780.dp,
                        maxHeightFraction = 0.88f
                    ) {
                        val sheetGame = openGamePage ?: cachedGameSheetEntry
                        if (sheetGame != null) {
                            val activeProfile = perGameProfiles[sheetGame.titleId] ?: PerGameProfile(sheetGame.titleId)
                            val latestBuildForGame = remember(buildHistory, sheetGame.titleId) {
                                buildHistory.firstOrNull { it.titleId == sheetGame.titleId }
                            }
                            GamePageScreen(
                                game = sheetGame,
                                initialTabIndex = openGamePageInitialTab,
                                navEvent = gameMenuNavEvent,
                                globalSettings = settings,
                                globalFrameGen = globalFrameGen,
                                globalAsyncShaders = globalAsyncShaders,
                                profile = activeProfile,
                                playtimeStats = playtimeByTitleId[sheetGame.titleId],
                                latestBuildEntry = latestBuildForGame,
                                installedDrivers = installedDrivers,
                                buildLocationPath = buildLocationPath,
                                savesLocationPath = savesLocationPath,
                                isBuilding = effectiveBuilding,
                                onBackClick = onCloseGamePage,
                                onPlayClick = { onPlayClick(sheetGame) },
                                onBuildClick = { onBuildClick(sheetGame) },
                                onProfileChanged = onUpdatePerGameProfile,
                                onResetProfile = { onResetPerGameProfile(sheetGame.titleId) },
                                onOpenDriverDownloaderClick = onOpenDriverDownloader,
                                onInstallDriverZipClick = onInstallDriverZipClick,
                                onChangeBuildLocationClick = onChangeBuildLocationClick,
                                onClearGameShaderCacheClick = { onClearGameShaderCache(sheetGame) },
                                logRefreshTick = logRefreshTick
                            )
                        }
                    }

                    // 2. Floating Library Filter & Sort Popup
                    FloatingConsoleSheet(
                        visible = showLibraryFilterDialog,
                        onDismiss = onDismissLibraryFilter,
                        maxWidth = 480.dp,
                        fillHeight = false
                    ) {
                        LibraryFilterSortSheetContent(
                            activeFilter = activeFilter,
                            activeSort = activeSort,
                            totalGames = games.size,
                            compiledCount = games.count { it.isBuilt },
                            pendingCount = games.count { !it.isBuilt },
                            onFilterSelected = { activeFilter = it },
                            onSortSelected = { activeSort = it },
                            onSelectFolderClick = {
                                onDismissLibraryFilter()
                                onSelectGameFolderClick()
                            },
                            onImportSingleWuaClick = {
                                onDismissLibraryFilter()
                                onImportWuaClick()
                            },
                            onRescanClick = {
                                onDismissLibraryFilter()
                                onRescanFoldersClick()
                            },
                            onDismiss = onDismissLibraryFilter
                        )
                    }

                    // 3. Floating Builds & Saves Folder Picker Popup
                    FloatingConsoleSheet(
                        visible = showBuildLocationDialog,
                        onDismiss = onDismissBuildLocationDialog,
                        maxWidth = 520.dp,
                        fillHeight = false
                    ) {
                        BuildLocationSheetContent(
                            volumes = storageVolumes,
                            selectedVolumeId = settings.dataStorageVolumeId,
                            sameBuildsAndSaves = sameBuildsAndSaves,
                            buildsLocationDisplay = buildLocationPath,
                            savesLocationDisplay = savesLocationPath,
                            hasCustomStorageFolders = hasCustomStorageFolders,
                            sampleGameName = pendingBuildGameName ?: "Game Name",
                            hasPendingBuild = hasPendingBuildGame,
                            onSameBuildsAndSavesChanged = onSameBuildsAndSavesChanged,
                            onPickBuildsFolderClick = onPickBuildsFolderClick,
                            onPickSavesFolderClick = onPickSavesFolderClick,
                            onResetCustomStorageFoldersClick = onResetCustomStorageFoldersClick,
                            onSelectVolume = onSelectStorageVolumeInDialog,
                            onConfirm = onConfirmBuildLocationDialog,
                            onDismiss = onDismissBuildLocationDialog
                        )
                    }

                    // 4. Floating GPU Driver Downloader Popup
                    FloatingConsoleSheet(
                        visible = showDriverDownloader,
                        onDismiss = onDismissDriverDownloader,
                        maxWidth = 600.dp,
                        maxHeightFraction = 0.84f
                    ) {
                        DriverDownloaderSheetContent(
                            onDriverInstalled = { drv ->
                                onDriverDownloaded(drv)
                                onDismissDriverDownloader()
                            },
                            onDismiss = onDismissDriverDownloader
                        )
                    }

                    // 5. Floating Build Crash / Share Log Prompt (ONLY appears when a build actually crashes/fails!)
                    FloatingConsoleSheet(
                        visible = crashedBuildAlert != null,
                        onDismiss = onDismissCrashAlert,
                        maxWidth = 480.dp,
                        fillHeight = false
                    ) {
                        val crashInfo = crashedBuildAlert ?: cachedCrashAlert
                        if (crashInfo != null) {
                            BuildCrashPromptContent(
                                gameTitle = crashInfo.first,
                                errorMessage = crashInfo.second,
                                selectedButtonIndex = crashPromptButtonIndex,
                                onShareLog = {
                                    onDismissCrashAlert()
                                    onShareLogsClick(crashInfo.first)
                                },
                                onDismiss = onDismissCrashAlert
                            )
                        }
                    }
                    // 6. Floating Update Available Sheet
                    FloatingConsoleSheet(
                        visible = showUpdateDialog && availableUpdate != null,
                        onDismiss = onDismissUpdateSheet,
                        maxWidth = 580.dp,
                        maxHeightFraction = 0.90f,
                        fillHeight = true,
                        dismissOnScrimTap = !updateDownloadState.isDownloading
                    ) {
                        val upd = availableUpdate
                        if (upd != null) {
                            UpdateAvailableSheetContent(
                                update = upd,
                                currentVersion = AppUpdateChecker.currentVersionName(),
                                downloadState = updateDownloadState,
                                focusedButtonIndex = updatePromptButtonIndex,
                                onDismiss = onDismissUpdateSheet,
                                onDownloadAndInstall = onDownloadAndInstallUpdateClick,
                                onOpenInBrowser = onOpenUpdateInBrowserClick
                            )
                        }
                    }
                }

                // True Floating Top Notification Toast — pops in, auto-fades, NEVER moves the grid!
                FloatingToastNotification(
                    message = statusBanner,
                    tick = statusBannerTick,
                    onDismiss = onDismissBanner
                )

                // Clean double-press B / Back exit confirmation pill on Home
                ExitConfirmPillOverlay(
                    visible = showExitPrompt,
                    tick = exitPromptTick,
                    controllerConnected = controllerConnected,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 24.dp)
                )

                // Pure solid black screen-off curtain (zero text, 1 tap or any button press wakes immediately!)
                OledBuildSleepCurtain(
                    visible = isSleepScreenActive && buildSnapshot.isBuilding,
                    onWake = onWakeSleepScreenClick
                )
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
        val shape = RoundedCornerShape(16.dp)
        Column(
            modifier = Modifier
                .clip(shape)
                .background(palette.glassCardElevated.copy(alpha = 0.97f))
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
private fun BuildLocationSheetContent(
    volumes: List<StorageVolumeOption>,
    selectedVolumeId: String,
    sameBuildsAndSaves: Boolean,
    buildsLocationDisplay: String,
    savesLocationDisplay: String,
    hasCustomStorageFolders: Boolean,
    sampleGameName: String,
    hasPendingBuild: Boolean,
    onSameBuildsAndSavesChanged: (Boolean) -> Unit,
    onPickBuildsFolderClick: () -> Unit,
    onPickSavesFolderClick: () -> Unit,
    onResetCustomStorageFoldersClick: () -> Unit,
    onSelectVolume: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalUNativeColors.current
    val firstFocus = remember { FocusRequester() }
    val sampleFolder = remember(sampleGameName) {
        StorageManager.sanitizeGameFolderName(sampleGameName, "Game")
    }
    LaunchedEffect(Unit) {
        withFrameNanos {}
        runCatching { firstFocus.requestFocus() }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        FloatingSheetHeader(
            title = "Builds & Saves Folders",
            subtitle = "Each game is stored in a folder named after the game",
            onClose = onDismiss
        )
        HorizontalDivider(color = palette.divider)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 480.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(firstFocus)
                    .consoleFocusable(
                        cornerRadius = 12.dp,
                        scaleOnFocus = 1.015f,
                        onClick = { onSameBuildsAndSavesChanged(!sameBuildsAndSaves) }
                    )
                    .background(palette.glassCardSubtle, RoundedCornerShape(12.dp))
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = "Use Same Folder for Builds & Saves",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    Text(
                        text = if (sameBuildsAndSaves) "Both live under one shared root folder" else "Pick independent folders for Builds and Saves",
                        fontSize = 11.sp,
                        color = palette.textSecondary
                    )
                }
                ConsoleToggleSwitch(checked = sameBuildsAndSaves)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.glassCardSubtle)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Builds → $buildsLocationDisplay/$sampleFolder",
                    fontSize = 11.5.sp,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Saves  → $savesLocationDisplay/$sampleFolder",
                    fontSize = 11.5.sp,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (sameBuildsAndSaves) {
                        ConsoleSecondaryButton(
                            text = "Choose Folder",
                            onClick = onPickBuildsFolderClick,
                            modifier = Modifier.weight(1f),
                            leadingIcon = { Icon(Icons.Rounded.FolderOpen, null, Modifier.size(15.dp)) }
                        )
                    } else {
                        ConsoleSecondaryButton(
                            text = "Builds Folder",
                            onClick = onPickBuildsFolderClick,
                            modifier = Modifier.weight(1f),
                            leadingIcon = { Icon(Icons.Rounded.FolderOpen, null, Modifier.size(15.dp)) }
                        )
                        ConsoleSecondaryButton(
                            text = "Saves Folder",
                            onClick = onPickSavesFolderClick,
                            modifier = Modifier.weight(1f),
                            leadingIcon = { Icon(Icons.Rounded.FolderOpen, null, Modifier.size(15.dp)) }
                        )
                    }
                    if (hasCustomStorageFolders) {
                        ConsoleSecondaryButton(
                            text = "Default",
                            onClick = onResetCustomStorageFoldersClick
                        )
                    }
                }
            }

            if (volumes.isNotEmpty()) {
                HorizontalDivider(color = palette.divider)
                Text("Storage Volume", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.textSecondary)
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    volumes.forEach { vol ->
                        val isSelected = selectedVolumeId == vol.id ||
                            (selectedVolumeId.isBlank() && vol.isRemovableSdCard) ||
                            (selectedVolumeId.isBlank() && volumes.size == 1)
                        val shape = RoundedCornerShape(12.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .consoleFocusable(
                                    cornerRadius = 12.dp,
                                    scaleOnFocus = 1.015f,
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
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .border(2.dp, if (isSelected) palette.accentPrimary else palette.textMuted, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isSelected) {
                                    Icon(Icons.Rounded.CheckCircle, null, tint = palette.accentPrimary, modifier = Modifier.size(16.dp))
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(vol.label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                                Text(
                                    "${StorageManager.formatBytes(vol.freeBytes)} free",
                                    fontSize = 11.sp,
                                    color = palette.textSecondary
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ConsoleSecondaryButton(text = "Cancel", onClick = onDismiss)
                Spacer(Modifier.width(8.dp))
                ConsolePrimaryButton(
                    text = if (hasPendingBuild) "Save & Build" else "Save Folders",
                    onClick = onConfirm
                )
            }
        }
    }
}
