package org.unative.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.input.InputManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.unative.app.gpu.GpuDriverManager
import org.unative.app.gpu.InstalledGpuDriver
import org.unative.app.model.AppThemeMode
import org.unative.app.model.BuildResultInfo
import org.unative.app.model.OverlayVisibilityMode
import org.unative.app.model.ScreenMode
import org.unative.app.model.UNativeSettings
import org.unative.app.model.WuaGameEntry
import org.unative.app.nativebridge.UNativeBridge
import org.unative.app.service.AotBuildCoordinator
import org.unative.app.service.AotBuildRequest
import org.unative.app.storage.StorageManager
import org.unative.app.storage.StorageVolumeOption
import org.unative.app.ui.UNativeAppShell
import org.unative.app.ui.components.TopBarAction
import org.unative.app.ui.screens.GameMenuNavCommand
import org.unative.app.ui.screens.GameMenuNavEvent
import org.unative.app.ui.screens.HomeNavCommand
import org.unative.app.ui.screens.HomeNavEvent
import org.unative.app.ui.screens.SetupNavCommand
import org.unative.app.ui.screens.SetupNavEvent
import org.unative.app.ui.state.AppUpdateChecker
import org.unative.app.ui.state.AppUpdateDownloadState
import org.unative.app.ui.state.AppUpdateInfo
import org.unative.app.ui.state.AppUpdateInstallBus
import org.unative.app.ui.state.AppUpdateInstallEvent
import org.unative.app.ui.state.BuildHistoryEntry
import org.unative.app.ui.state.BuildHistoryStore
import org.unative.app.ui.state.FrameGenMode
import org.unative.app.ui.state.PerGameProfile
import org.unative.app.ui.state.PerGameProfileStore
import org.unative.app.ui.state.PlaytimeStats
import org.unative.app.ui.state.PlaytimeStore
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import org.unative.app.util.LogShareHelper
import java.io.File
import java.io.FileOutputStream

class MainActivity : ComponentActivity(), InputManager.InputDeviceListener {

    private var gamesState = mutableStateOf<List<WuaGameEntry>>(emptyList())
    private var isScanningLibraryState = mutableStateOf(false)
    private var selectedGameState = mutableStateOf<WuaGameEntry?>(null)
    private var openGamePageState = mutableStateOf<WuaGameEntry?>(null)
    private var openGamePageInitialTabState = mutableIntStateOf(0)
    private var perGameProfilesState = mutableStateOf<Map<String, PerGameProfile>>(emptyMap())
    private var globalFrameGenState = mutableStateOf(FrameGenMode.OFF)
    private var globalAsyncShadersState = mutableStateOf(true)
    private var isSleepScreenActiveState = mutableStateOf(false)
    private var currentTabState = mutableIntStateOf(0)
    private var buildSnapshotState = mutableStateOf(AotBuildCoordinator.state.value)
    private var isLoadingLaunchState = mutableStateOf(false)
    private var buildHistoryState = mutableStateOf<List<BuildHistoryEntry>>(emptyList())
    private var playtimeState = mutableStateOf<Map<String, PlaytimeStats>>(emptyMap())
    private var statusBannerState = mutableStateOf<String?>(null)
    private var statusBannerTickState = mutableIntStateOf(0)
    private var settingsState = mutableStateOf(UNativeSettings(themeMode = AppThemeMode.LIGHT))
    private var driversState = mutableStateOf<List<InstalledGpuDriver>>(emptyList())
    private var volumesState = mutableStateOf<List<StorageVolumeOption>>(emptyList())
    private var gameFoldersState = mutableStateOf<List<String>>(emptyList())
    private var sameBuildsAndSavesState = mutableStateOf(true)
    private var customBuildsFolderUriState = mutableStateOf("")
    private var customSavesFolderUriState = mutableStateOf("")
    private var cacheBytesState = mutableLongStateOf(0L)
    private var showBuildLocationDialogState = mutableStateOf(false)
    private var showLibraryFilterDialogState = mutableStateOf(false)
    private var showDriverDownloaderState = mutableStateOf(false)
    private var availableUpdateState = mutableStateOf<AppUpdateInfo?>(null)
    private var showUpdateDialogState = mutableStateOf(false)
    private var isCheckingUpdateState = mutableStateOf(false)
    private var updateDownloadState = mutableStateOf(AppUpdateDownloadState())
    private var updatePromptButtonIndexState = mutableIntStateOf(1)
    private var pendingInstallAfterPermissionPath: String? = null
    private var crashedBuildAlertState = mutableStateOf<Pair<String, String>?>(null)
    private var crashPromptButtonIndexState = mutableIntStateOf(1)
    private var showExitPromptState = mutableStateOf(false)
    private var exitPromptTickState = mutableIntStateOf(0)
    private var homeTopBarFocusedState = mutableStateOf(false)
    private var focusedTopBarIndexState = mutableIntStateOf(0)
    private var homeNavEventState = mutableStateOf<HomeNavEvent?>(null)
    private var gameMenuNavEventState = mutableStateOf<GameMenuNavEvent?>(null)
    private var setupNavEventState = mutableStateOf<SetupNavEvent?>(null)
    private var pendingBuildGameState = mutableStateOf<WuaGameEntry?>(null)
    private var setupCompletedState = mutableStateOf(false)
    private var showControllerHintsState = mutableStateOf(false)
    private var logRefreshTickState = mutableIntStateOf(0)
    private var controllerConnectedState = mutableStateOf(false)
    private var controllerNameState = mutableStateOf<String?>(null)
    private var activeCompiledPath: String? = null
    private var exitPromptHideJob: Job? = null
    private var homeNavSeq: Long = 0L
    private var gameMenuNavSeq: Long = 0L
    private var setupNavSeq: Long = 0L
    private var lastObservedCompletionSeq: Long = AotBuildCoordinator.state.value.completionSeq

    private val prefs by lazy { getSharedPreferences("unative_prefs", Context.MODE_PRIVATE) }
    private var inputManager: InputManager? = null
    private var lastStickNavDir = 0
    private var lastStickNavMs = 0L
    private var stickHoldRepeating = false
    private var lastDpadRepeatMs = 0L
    private val consumedDownKeyCodes = mutableSetOf<Int>()

    private val requestNotificationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Permission result handled gracefully by AotBuildService */ }

    private val pickWuaLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) importWuaZeroCopy(uri)
    }

    private val pickGameFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) addGameFolder(treeUri)
    }

    private val pickDriverZipLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) installTurnipDriverZip(uri)
    }

    private val pickBuildsFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) setCustomBuildsFolder(treeUri)
    }

    private val pickSavesFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) setCustomSavesFolder(treeUri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enterImmersiveFullscreen()
        LogShareHelper.installCrashHandler(applicationContext)

        loadSavedSettings()
        setupCompletedState.value = prefs.getBoolean("setup_completed", false)
        showControllerHintsState.value = prefs.getBoolean("show_controller_hints", false)
        sameBuildsAndSavesState.value = prefs.getBoolean("same_builds_and_saves", true)
        customBuildsFolderUriState.value = prefs.getString("custom_builds_folder_uri", "") ?: ""
        customSavesFolderUriState.value = prefs.getString("custom_saves_folder_uri", "") ?: ""
        buildHistoryState.value = BuildHistoryStore.getHistory(this)
        playtimeState.value = PlaytimeStore.getAll(this)
        perGameProfilesState.value = PerGameProfileStore.getAll(this)
        globalFrameGenState.value = PerGameProfileStore.getGlobalFrameGen(this)
        globalAsyncShadersState.value = PerGameProfileStore.getGlobalAsyncShaders(this)

        // Observe background AotBuildService seamlessly across screen-off / resume cycles
        lifecycleScope.launch {
            AotBuildCoordinator.state.collect { snap ->
                buildSnapshotState.value = snap
                if (!snap.isBuilding && isSleepScreenActiveState.value) {
                    isSleepScreenActiveState.value = false
                }
                if (snap.completionSeq > lastObservedCompletionSeq) {
                    lastObservedCompletionSeq = snap.completionSeq
                    snap.updatedHistory?.let { buildHistoryState.value = it }
                    val builtPath = snap.completedFilePath
                    val res = snap.lastResult
                    if (res != null && res.success && builtPath != null) {
                        activeCompiledPath = builtPath
                        showToast("Build complete: ${res.titleName.ifBlank { "Game" }} is ready to play")
                        gamesState.value = gamesState.value.map {
                            if (it.filePath == builtPath) it.copy(isBuilt = true) else it
                        }
                        selectedGameState.value = selectedGameState.value?.let {
                            if (it.filePath == builtPath) it.copy(isBuilt = true) else it
                        }
                        openGamePageState.value = openGamePageState.value?.let {
                            if (it.filePath == builtPath) it.copy(isBuilt = true) else it
                        }
                        refreshStorageAndDrivers()
                    } else if (res != null && !res.success) {
                        // Pop up the clean Share Log crash prompt ONLY when a build actually crashes/fails!
                        val failedTitle = res.titleName.ifBlank { selectedGameState.value?.titleName ?: "Game" }
                        crashPromptButtonIndexState.intValue = 1
                        crashedBuildAlertState.value = failedTitle to (res.errorMessage ?: "Unexpected compilation error")
                    }
                }
            }
        }

        inputManager = getSystemService(Context.INPUT_SERVICE) as? InputManager
        inputManager?.registerInputDeviceListener(this, Handler(Looper.getMainLooper()))
        refreshControllerPresence()

        AppUpdateInstallBus.setListener { ev ->
            when (ev) {
                is AppUpdateInstallEvent.PendingUserAction -> {
                    updateDownloadState.value = updateDownloadState.value.copy(
                        isStagingInstall = false,
                        errorMessage = null
                    )
                    runCatching {
                        startActivity(ev.confirmIntent)
                    }.onFailure { err ->
                        updateDownloadState.value = updateDownloadState.value.copy(
                            isStagingInstall = false,
                            errorMessage = "Could not open Android update prompt: ${err.message ?: "unknown error"}"
                        )
                    }
                }
                AppUpdateInstallEvent.Success -> {
                    updateDownloadState.value = updateDownloadState.value.copy(
                        isStagingInstall = false,
                        errorMessage = null
                    )
                    showToast("Update installed!")
                }
                AppUpdateInstallEvent.Aborted -> {
                    updateDownloadState.value = updateDownloadState.value.copy(
                        isStagingInstall = false
                    )
                    showToast("Update cancelled")
                }
                is AppUpdateInstallEvent.Failure -> {
                    val isSig = ev.friendlyMessage.contains("signing key", ignoreCase = true) ||
                        (ev.rawStatusMessage?.contains("UPDATE_INCOMPATIBLE", ignoreCase = true) == true)
                    updateDownloadState.value = updateDownloadState.value.copy(
                        isStagingInstall = false,
                        signatureMismatch = isSig,
                        errorMessage = ev.friendlyMessage
                    )
                }
            }
        }

        refreshStorageAndDrivers()
        loadCachedLibrary()
        reloadSavedWuaLibrary()
        checkForAppUpdates(userInitiated = false)

        // Smart Back / B handling: non-Home tabs return to Home first; Home requires double-press to exit
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackOrBNavigation()
            }
        })

        setContent {
            val settings = settingsState.value
            val sameFolders = sameBuildsAndSavesState.value
            val customBuildsUri = customBuildsFolderUriState.value
            val customSavesUri = if (sameFolders) customBuildsUri else customSavesFolderUriState.value
            val buildsDisplay = if (customBuildsUri.isNotBlank()) {
                val base = StorageManager.formatTreeUriDisplay(customBuildsUri)
                if (sameFolders) "$base/Builds" else base
            } else {
                StorageManager.buildsRootDir(this@MainActivity, settings.dataStorageVolumeId).absolutePath
            }
            val savesDisplay = if (customSavesUri.isNotBlank()) {
                val base = StorageManager.formatTreeUriDisplay(customSavesUri)
                if (sameFolders) "$base/Saves" else base
            } else {
                StorageManager.savesDir(this@MainActivity, settings.dataStorageVolumeId).absolutePath
            }
            UNativeAppShell(
                settings = settings,
                setupCompleted = setupCompletedState.value,
                showControllerHints = showControllerHintsState.value,
                globalFrameGen = globalFrameGenState.value,
                globalAsyncShaders = globalAsyncShadersState.value,
                isSleepScreenActive = isSleepScreenActiveState.value,
                currentTab = currentTabState.intValue,
                openGamePage = openGamePageState.value,
                openGamePageInitialTab = openGamePageInitialTabState.intValue,
                gameMenuNavEvent = gameMenuNavEventState.value,
                crashedBuildAlert = crashedBuildAlertState.value,
                crashPromptButtonIndex = crashPromptButtonIndexState.intValue,
                perGameProfiles = perGameProfilesState.value,
                homeTopBarFocused = homeTopBarFocusedState.value,
                focusedTopBarIndex = focusedTopBarIndexState.intValue,
                homeNavEvent = homeNavEventState.value,
                setupNavEvent = setupNavEventState.value,
                games = gamesState.value,
                isScanningLibrary = isScanningLibraryState.value,
                buildSnapshot = buildSnapshotState.value,
                isLoadingLaunch = isLoadingLaunchState.value,
                buildHistory = buildHistoryState.value,
                playtimeByTitleId = playtimeState.value,
                statusBanner = statusBannerState.value,
                statusBannerTick = statusBannerTickState.intValue,
                buildLocationPath = buildsDisplay,
                savesLocationPath = savesDisplay,
                sameBuildsAndSaves = sameFolders,
                hasCustomStorageFolders = customBuildsUri.isNotBlank() || customSavesFolderUriState.value.isNotBlank(),
                pendingBuildGameName = pendingBuildGameState.value?.titleName ?: openGamePageState.value?.titleName,
                installedDrivers = driversState.value,
                storageVolumes = volumesState.value,
                gameFolderUris = gameFoldersState.value,
                cacheSizeBytes = cacheBytesState.longValue,
                controllerConnected = controllerConnectedState.value,
                controllerName = controllerNameState.value,
                showBuildLocationDialog = showBuildLocationDialogState.value,
                hasPendingBuildGame = pendingBuildGameState.value != null,
                showLibraryFilterDialog = showLibraryFilterDialogState.value,
                showDriverDownloader = showDriverDownloaderState.value,
                availableUpdate = availableUpdateState.value,
                showUpdateDialog = showUpdateDialogState.value,
                isCheckingUpdate = isCheckingUpdateState.value,
                updateDownloadState = updateDownloadState.value,
                updatePromptButtonIndex = updatePromptButtonIndexState.intValue,
                showExitPrompt = showExitPromptState.value,
                exitPromptTick = exitPromptTickState.intValue,
                onTopBarActionClick = { action -> handleTopBarAction(action) },
                onRequestFocusTopBar = {
                    homeTopBarFocusedState.value = true
                    focusedTopBarIndexState.intValue = 0
                },
                onRequestFocusGrid = { homeTopBarFocusedState.value = false },
                onOpenGamePage = { game, initialTab ->
                    dismissExitPrompt()
                    homeNavEventState.value = null
                    gameMenuNavEventState.value = null
                    homeTopBarFocusedState.value = false
                    selectedGameState.value = game
                    openGamePageInitialTabState.intValue = initialTab
                    openGamePageState.value = game
                    refreshStorageAndDrivers()
                },
                onCloseGamePage = {
                    homeNavEventState.value = null
                    gameMenuNavEventState.value = null
                    openGamePageState.value = null
                },
                onUpdatePerGameProfile = { updatedProfile ->
                    perGameProfilesState.value = PerGameProfileStore.save(this@MainActivity, updatedProfile)
                },
                onResetPerGameProfile = { titleId ->
                    perGameProfilesState.value = PerGameProfileStore.reset(this@MainActivity, titleId)
                },
                onClearGameShaderCache = { game ->
                    clearGameShaderCache(game)
                },
                onOpenDriverDownloader = {
                    showDriverDownloaderState.value = true
                },
                onDismissDriverDownloader = {
                    showDriverDownloaderState.value = false
                },
                onDriverDownloaded = { drv ->
                    val openGame = openGamePageState.value
                    if (openGame != null) {
                        val existing = PerGameProfileStore.getForTitle(this@MainActivity, openGame.titleId)
                        perGameProfilesState.value = PerGameProfileStore.save(
                            this@MainActivity,
                            existing.copy(enabled = true, driverOverride = drv.folderName)
                        )
                        refreshStorageAndDrivers()
                        showToast("Assigned ${drv.label} to ${openGame.titleName}")
                    } else {
                        val updated = settingsState.value.copy(selectedDriverFolder = drv.folderName)
                        settingsState.value = updated
                        saveSettings(updated)
                        refreshStorageAndDrivers()
                        showToast("Installed GPU driver: ${drv.label}")
                    }
                },
                onDismissCrashAlert = {
                    crashedBuildAlertState.value = null
                },
                onSelectTab = { newTab ->
                    dismissExitPrompt()
                    homeNavEventState.value = null
                    gameMenuNavEventState.value = null
                    homeTopBarFocusedState.value = false
                    openGamePageState.value = null
                    currentTabState.intValue = newTab
                    if (newTab == 2) refreshStorageAndDrivers()
                },
                onSelectGame = { game -> selectedGameState.value = game },
                onSelectThemeMode = { mode ->
                    val updated = settingsState.value.copy(themeMode = mode)
                    settingsState.value = updated
                    saveSettings(updated)
                },
                onShowControllerHintsChanged = { enabled ->
                    showControllerHintsState.value = enabled
                    prefs.edit().putBoolean("show_controller_hints", enabled).apply()
                },
                onGlobalFrameGenChanged = { mode ->
                    globalFrameGenState.value = mode
                    PerGameProfileStore.setGlobalFrameGen(this@MainActivity, mode)
                },
                onGlobalAsyncShadersChanged = { enabled ->
                    globalAsyncShadersState.value = enabled
                    PerGameProfileStore.setGlobalAsyncShaders(this@MainActivity, enabled)
                },
                onEnterSleepScreenClick = {
                    if (buildSnapshotState.value.isBuilding) {
                        isSleepScreenActiveState.value = true
                    }
                },
                onWakeSleepScreenClick = {
                    isSleepScreenActiveState.value = false
                },
                onCompleteSetup = {
                    prefs.edit().putBoolean("setup_completed", true).apply()
                    setupCompletedState.value = true
                    homeTopBarFocusedState.value = false
                    reloadSavedWuaLibrary()
                },
                onBackAtFirstSetupStep = {
                    if (showExitPromptState.value) {
                        dismissExitPrompt()
                        finish()
                    } else {
                        triggerExitPrompt()
                    }
                },
                onRerunSetup = {
                    currentTabState.intValue = 0
                    openGamePageState.value = null
                    setupCompletedState.value = false
                },
                onSelectGameFolderClick = { pickGameFolderLauncher.launch(null) },
                onImportWuaClick = { pickWuaLauncher.launch(arrayOf("*/*")) },
                onRescanFoldersClick = {
                    showToast("Rescanning linked game folders...")
                    reloadSavedWuaLibrary()
                },
                onRemoveGameFolderClick = { folderUri -> removeGameFolder(folderUri) },
                onDismissLibraryFilter = { showLibraryFilterDialogState.value = false },
                onShareLogsClick = { gameName -> shareCurrentLogs(gameName) },
                onDismissBanner = { statusBannerState.value = null },
                onBuildClick = { game -> requestBuildWithLocationCheck(game) },
                onPlayClick = { game -> launchOrPrepareGame(game) },
                onChangeBuildLocationClick = {
                    refreshStorageAndDrivers()
                    showBuildLocationDialogState.value = true
                },
                onClearBuildHistory = {
                    BuildHistoryStore.clearHistory(this@MainActivity)
                    buildHistoryState.value = emptyList()
                },
                onSettingsChanged = { updated ->
                    settingsState.value = updated
                    saveSettings(updated)
                    refreshStorageAndDrivers()
                },
                onInstallDriverZipClick = {
                    pickDriverZipLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                },
                onDeleteDriverClick = { drv ->
                    GpuDriverManager.deleteDriver(this@MainActivity, drv.folderName)
                    if (settingsState.value.selectedDriverFolder == drv.folderName) {
                        val reset = settingsState.value.copy(selectedDriverFolder = "")
                        settingsState.value = reset
                        saveSettings(reset)
                    }
                    refreshStorageAndDrivers()
                },
                onClearCacheClick = {
                    val freed = StorageManager.clearCaches(this@MainActivity, settingsState.value.dataStorageVolumeId)
                    showToast("Cleared ${StorageManager.formatBytes(freed)} of cache")
                    refreshStorageAndDrivers()
                },
                onSameBuildsAndSavesChanged = { same ->
                    sameBuildsAndSavesState.value = same
                    prefs.edit().putBoolean("same_builds_and_saves", same).apply()
                    if (same && customBuildsFolderUriState.value.isNotBlank()) {
                        customSavesFolderUriState.value = customBuildsFolderUriState.value
                        prefs.edit().putString("custom_saves_folder_uri", customBuildsFolderUriState.value).apply()
                    }
                },
                onPickBuildsFolderClick = { pickBuildsFolderLauncher.launch(null) },
                onPickSavesFolderClick = { pickSavesFolderLauncher.launch(null) },
                onResetCustomStorageFoldersClick = {
                    customBuildsFolderUriState.value = ""
                    customSavesFolderUriState.value = ""
                    prefs.edit()
                        .remove("custom_builds_folder_uri")
                        .remove("custom_saves_folder_uri")
                        .apply()
                    showToast("Reset Builds & Saves to default storage")
                },
                onSelectStorageVolumeInDialog = { volId ->
                    val upd = settingsState.value.copy(dataStorageVolumeId = volId)
                    settingsState.value = upd
                    saveSettings(upd)
                    prefs.edit().putBoolean("build_location_confirmed", true).apply()
                    refreshStorageAndDrivers()
                },
                onConfirmBuildLocationDialog = {
                    prefs.edit().putBoolean("build_location_confirmed", true).apply()
                    showBuildLocationDialogState.value = false
                    pendingBuildGameState.value?.let { pending ->
                        pendingBuildGameState.value = null
                        openGamePageState.value = null
                        selectedGameState.value = pending
                        currentTabState.intValue = 1
                        triggerBuild(pending)
                    }
                },
                onDismissBuildLocationDialog = {
                    showBuildLocationDialogState.value = false
                    pendingBuildGameState.value = null
                },
                onOpenUpdateSheetClick = {
                    if (availableUpdateState.value != null) {
                        updatePromptButtonIndexState.intValue = 1
                        showUpdateDialogState.value = true
                    }
                },
                onDismissUpdateSheet = {
                    if (!updateDownloadState.value.isDownloading && !updateDownloadState.value.isStagingInstall) {
                        availableUpdateState.value?.let { AppUpdateChecker.markDismissed(this@MainActivity, it.tagName) }
                        showUpdateDialogState.value = false
                    }
                },
                onCheckForUpdateClick = { checkForAppUpdates(userInitiated = true) },
                onDownloadAndInstallUpdateClick = { startUpdateDownloadAndInstall() },
                onOpenUpdateInBrowserClick = { openAvailableUpdateInBrowser() },
                logRefreshTick = logRefreshTickState.intValue
            )
        }
    }

    override fun onResume() {
        super.onResume()
        enterImmersiveFullscreen()
        // Refresh recorded playtime & captured per-game launch logs immediately when returning from GameActivity
        playtimeState.value = PlaytimeStore.getAll(this)
        logRefreshTickState.intValue += 1
        refreshControllerPresence()
        // If the user just granted "Install unknown apps" permission, resume installing the downloaded APK automatically!
        val pendingApk = pendingInstallAfterPermissionPath
        if (!pendingApk.isNullOrBlank()) {
            val f = File(pendingApk)
            if (f.exists() && (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls())) {
                pendingInstallAfterPermissionPath = null
                stageAndInstallDownloadedApk(f, availableUpdateState.value?.apkFileName ?: f.name)
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersiveFullscreen()
    }

    private fun enterImmersiveFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        AppUpdateInstallBus.setListener(null)
        inputManager?.unregisterInputDeviceListener(this)
    }

    private fun showToast(message: String) {
        statusBannerState.value = message
        statusBannerTickState.intValue += 1
    }

    private fun isDeterministicSetupActive(): Boolean = !setupCompletedState.value

    private fun emitSetupNavCommand(cmd: SetupNavCommand) {
        if (cmd != SetupNavCommand.BACK) dismissExitPrompt()
        setupNavSeq += 1L
        setupNavEventState.value = SetupNavEvent(cmd, setupNavSeq)
    }

    private fun isDeterministicHomeActive(): Boolean =
        setupCompletedState.value &&
            openGamePageState.value == null &&
            currentTabState.intValue == 0 &&
            !showBuildLocationDialogState.value &&
            !showLibraryFilterDialogState.value &&
            !showDriverDownloaderState.value &&
            !showUpdateDialogState.value &&
            crashedBuildAlertState.value == null &&
            !isSleepScreenActiveState.value

    private fun isDeterministicGameMenuActive(): Boolean =
        setupCompletedState.value &&
            openGamePageState.value != null &&
            !showBuildLocationDialogState.value &&
            !showLibraryFilterDialogState.value &&
            !showDriverDownloaderState.value &&
            !showUpdateDialogState.value &&
            crashedBuildAlertState.value == null &&
            !isSleepScreenActiveState.value

    private fun emitGameMenuNavCommand(cmd: GameMenuNavCommand) {
        gameMenuNavSeq += 1L
        gameMenuNavEventState.value = GameMenuNavEvent(cmd, gameMenuNavSeq)
    }

    private fun handleTopBarAction(action: TopBarAction) {
        dismissExitPrompt()
        when (action) {
            TopBarAction.LIBRARY -> {
                currentTabState.intValue = 0
                homeTopBarFocusedState.value = false
            }
            TopBarAction.BUILDS -> {
                homeTopBarFocusedState.value = false
                currentTabState.intValue = 1
            }
            TopBarAction.FILTER -> {
                currentTabState.intValue = 0
                homeTopBarFocusedState.value = false
                showLibraryFilterDialogState.value = true
            }
            TopBarAction.SETTINGS -> {
                homeTopBarFocusedState.value = false
                currentTabState.intValue = 2
                refreshStorageAndDrivers()
            }
        }
    }

    private fun handleHomeNavCommand(cmd: HomeNavCommand) {
        dismissExitPrompt()
        if (homeTopBarFocusedState.value) {
            val count = TopBarAction.entries.size
            when (cmd) {
                HomeNavCommand.LEFT -> {
                    focusedTopBarIndexState.intValue = (focusedTopBarIndexState.intValue - 1 + count) % count
                }
                HomeNavCommand.RIGHT -> {
                    focusedTopBarIndexState.intValue = (focusedTopBarIndexState.intValue + 1) % count
                }
                HomeNavCommand.DOWN -> {
                    homeTopBarFocusedState.value = false
                }
                HomeNavCommand.CONFIRM -> {
                    val idx = focusedTopBarIndexState.intValue.coerceIn(0, count - 1)
                    handleTopBarAction(TopBarAction.entries[idx])
                }
                HomeNavCommand.UP, HomeNavCommand.DETAILS -> Unit
            }
            return
        }
        homeNavSeq += 1L
        homeNavEventState.value = HomeNavEvent(cmd, homeNavSeq)
    }

    private fun dismissExitPrompt() {
        exitPromptHideJob?.cancel()
        exitPromptHideJob = null
        showExitPromptState.value = false
    }

    private fun handleBackOrBNavigation() {
        if (isSleepScreenActiveState.value) {
            isSleepScreenActiveState.value = false
            return
        }
        if (showUpdateDialogState.value) {
            if (!updateDownloadState.value.isDownloading) {
                availableUpdateState.value?.let { AppUpdateChecker.markDismissed(this, it.tagName) }
                showUpdateDialogState.value = false
            }
            return
        }
        if (crashedBuildAlertState.value != null) {
            crashedBuildAlertState.value = null
            return
        }
        if (showDriverDownloaderState.value) {
            showDriverDownloaderState.value = false
            return
        }
        if (showBuildLocationDialogState.value) {
            showBuildLocationDialogState.value = false
            pendingBuildGameState.value = null
            return
        }
        if (showLibraryFilterDialogState.value) {
            showLibraryFilterDialogState.value = false
            return
        }
        if (!setupCompletedState.value) {
            emitSetupNavCommand(SetupNavCommand.BACK)
            return
        }
        // If inside a floating Game Menu, close cleanly back to Library (preserving exact tile selection!)
        if (openGamePageState.value != null) {
            homeNavEventState.value = null
            openGamePageState.value = null
            return
        }
        // If Builds or Settings floating sheet is open, close cleanly back to Home (Library)
        if (currentTabState.intValue != 0) {
            dismissExitPrompt()
            homeNavEventState.value = null
            homeTopBarFocusedState.value = false
            currentTabState.intValue = 0
            return
        }
        // If focused in Top Bar on Home, drop smoothly back to the game grid first
        if (homeTopBarFocusedState.value) {
            homeTopBarFocusedState.value = false
            return
        }
        // On Home (Library): require a clean second press within 2.4s to exit
        if (showExitPromptState.value) {
            dismissExitPrompt()
            finish()
        } else {
            triggerExitPrompt()
        }
    }

    private fun triggerExitPrompt() {
        exitPromptHideJob?.cancel()
        exitPromptTickState.intValue += 1
        showExitPromptState.value = true
        exitPromptHideJob = lifecycleScope.launch {
            delay(2400L)
            showExitPromptState.value = false
        }
    }

    // Deterministic Setup & Home navigation + calm D-Pad pacing + bulletproof B/Y/A/L1/R1 routing
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val isDown = event.action == KeyEvent.ACTION_DOWN

        // Consume any ACTION_UP matching a DOWN we already handled (prevents ghost-clicks in newly popped sheets!)
        if (!isDown && consumedDownKeyCodes.remove(code)) {
            return true
        }

        // OLED Sleep Curtain: any physical button wakes the display immediately
        if (isSleepScreenActiveState.value) {
            if (isDown && event.repeatCount == 0) {
                consumedDownKeyCodes.add(code)
                isSleepScreenActiveState.value = false
            }
            return true
        }

        // Deterministic Update Available Sheet controller support (Left/Right selects Later vs Update Now, A confirms, B closes)
        if (showUpdateDialogState.value && availableUpdateState.value != null) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (isDown) updatePromptButtonIndexState.intValue = 0
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (isDown) updatePromptButtonIndexState.intValue = 1
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_A,
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER,
                KeyEvent.KEYCODE_SPACE -> {
                    val dl = updateDownloadState.value
                    if (isDown && event.repeatCount == 0 && !dl.isDownloading && !dl.isStagingInstall) {
                        consumedDownKeyCodes.add(code)
                        if (updatePromptButtonIndexState.intValue == 0) {
                            if (!dl.errorMessage.isNullOrBlank()) {
                                openAvailableUpdateInBrowser()
                            } else {
                                availableUpdateState.value?.let { AppUpdateChecker.markDismissed(this, it.tagName) }
                                showUpdateDialogState.value = false
                            }
                        } else {
                            val upd = availableUpdateState.value
                            if (upd != null && (!upd.apkDownloadUrl.isNullOrBlank() || !dl.downloadedApkPath.isNullOrBlank() || dl.signatureMismatch)) {
                                startUpdateDownloadAndInstall()
                            } else {
                                openAvailableUpdateInBrowser()
                            }
                        }
                    }
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_ESCAPE -> {
                    val dl = updateDownloadState.value
                    if (isDown && event.repeatCount == 0 && !dl.isDownloading && !dl.isStagingInstall) {
                        consumedDownKeyCodes.add(code)
                        availableUpdateState.value?.let { AppUpdateChecker.markDismissed(this, it.tagName) }
                        showUpdateDialogState.value = false
                    }
                    return true
                }
            }
            return true
        }

        // Deterministic Build Crash Prompt controller support (Left/Right selects Dismiss vs Share Log, A confirms)
        val activeCrash = crashedBuildAlertState.value
        if (activeCrash != null) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (isDown) crashPromptButtonIndexState.intValue = 0
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (isDown) crashPromptButtonIndexState.intValue = 1
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_A,
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER,
                KeyEvent.KEYCODE_SPACE -> {
                    if (isDown && event.repeatCount == 0) {
                        consumedDownKeyCodes.add(code)
                        val title = activeCrash.first
                        crashedBuildAlertState.value = null
                        if (crashPromptButtonIndexState.intValue == 1) {
                            shareCurrentLogs(title)
                        }
                    }
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_ESCAPE -> {
                    if (isDown && event.repeatCount == 0) {
                        consumedDownKeyCodes.add(code)
                        crashedBuildAlertState.value = null
                    }
                    return true
                }
            }
            return true
        }

        val isDpad = code == KeyEvent.KEYCODE_DPAD_UP ||
            code == KeyEvent.KEYCODE_DPAD_DOWN ||
            code == KeyEvent.KEYCODE_DPAD_LEFT ||
            code == KeyEvent.KEYCODE_DPAD_RIGHT

        if (isDpad && isDown && event.repeatCount > 0) {
            val now = SystemClock.uptimeMillis()
            if (now - lastDpadRepeatMs < 135L) return true
            lastDpadRepeatMs = now
        }

        // 1. Deterministic Setup Wizard controller handling — works on frame 1 with zero touch-mode lag!
        if (isDeterministicSetupActive()) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (isDown) emitSetupNavCommand(SetupNavCommand.UP)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (isDown) emitSetupNavCommand(SetupNavCommand.DOWN)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (isDown) emitSetupNavCommand(SetupNavCommand.LEFT)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (isDown) emitSetupNavCommand(SetupNavCommand.RIGHT)
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_A,
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER,
                KeyEvent.KEYCODE_SPACE -> {
                    if (isDown && event.repeatCount == 0) {
                        consumedDownKeyCodes.add(code)
                        emitSetupNavCommand(SetupNavCommand.CONFIRM)
                    }
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_ESCAPE -> {
                    if (isDown && event.repeatCount == 0) {
                        consumedDownKeyCodes.add(code)
                        emitSetupNavCommand(SetupNavCommand.BACK)
                    }
                    return true
                }
            }
            return super.dispatchKeyEvent(event)
        }

        // Bulletproof Back / B / Escape handling across EVERY floating sheet (impossible to get stuck!)
        if (code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_ESCAPE) {
            if (isDown && event.repeatCount == 0) {
                consumedDownKeyCodes.add(code)
                handleBackOrBNavigation()
            }
            return true
        }

        if (openGamePageState.value == null &&
            !showBuildLocationDialogState.value &&
            !showLibraryFilterDialogState.value &&
            !showDriverDownloaderState.value &&
            !showUpdateDialogState.value &&
            crashedBuildAlertState.value == null
        ) {
            if (code == KeyEvent.KEYCODE_BUTTON_L1) {
                if (isDown && event.repeatCount == 0) {
                    consumedDownKeyCodes.add(code)
                    dismissExitPrompt()
                    homeTopBarFocusedState.value = false
                    val next = (currentTabState.intValue + 2) % 3
                    currentTabState.intValue = next
                    if (next == 2) refreshStorageAndDrivers()
                }
                return true
            }
            if (code == KeyEvent.KEYCODE_BUTTON_R1) {
                if (isDown && event.repeatCount == 0) {
                    consumedDownKeyCodes.add(code)
                    dismissExitPrompt()
                    homeTopBarFocusedState.value = false
                    val next = (currentTabState.intValue + 1) % 3
                    currentTabState.intValue = next
                    if (next == 2) refreshStorageAndDrivers()
                }
                return true
            }
        }

        // 2. Deterministic Floating Game Menu controller engine — works immediately on frame 1!
        if (isDeterministicGameMenuActive()) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (isDown) emitGameMenuNavCommand(GameMenuNavCommand.UP)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (isDown) emitGameMenuNavCommand(GameMenuNavCommand.DOWN)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (isDown) emitGameMenuNavCommand(GameMenuNavCommand.LEFT)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (isDown) emitGameMenuNavCommand(GameMenuNavCommand.RIGHT)
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_A,
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER,
                KeyEvent.KEYCODE_SPACE -> {
                    if (isDown && event.repeatCount == 0) {
                        consumedDownKeyCodes.add(code)
                        emitGameMenuNavCommand(GameMenuNavCommand.CONFIRM)
                    }
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_L1 -> {
                    if (isDown && event.repeatCount == 0) {
                        consumedDownKeyCodes.add(code)
                        emitGameMenuNavCommand(GameMenuNavCommand.TAB_PREV)
                    }
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_R1 -> {
                    if (isDown && event.repeatCount == 0) {
                        consumedDownKeyCodes.add(code)
                        emitGameMenuNavCommand(GameMenuNavCommand.TAB_NEXT)
                    }
                    return true
                }
            }
        }

        // 3. Deterministic Home / Library 5x3 grid + top-bar controller engine
        if (isDeterministicHomeActive()) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (isDown) handleHomeNavCommand(HomeNavCommand.UP)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (isDown) handleHomeNavCommand(HomeNavCommand.DOWN)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (isDown) handleHomeNavCommand(HomeNavCommand.LEFT)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (isDown) handleHomeNavCommand(HomeNavCommand.RIGHT)
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_A,
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER,
                KeyEvent.KEYCODE_SPACE -> {
                    if (isDown && event.repeatCount == 0) {
                        consumedDownKeyCodes.add(code)
                        handleHomeNavCommand(HomeNavCommand.CONFIRM)
                    }
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_Y,
                KeyEvent.KEYCODE_BUTTON_X -> {
                    if (isDown && event.repeatCount == 0) {
                        consumedDownKeyCodes.add(code)
                        handleHomeNavCommand(HomeNavCommand.DETAILS)
                    }
                    return true
                }
            }
        }

        return super.dispatchKeyEvent(event)
    }

    // Responsive two-stage Left Analog Stick & Hat D-Pad navigation with hysteresis (300ms hold -> 135ms glide)
    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        val src = ev.source
        val isGamepad = (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (src and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD ||
            (src and InputDevice.SOURCE_CLASS_JOYSTICK) != 0
        if (isGamepad && ev.action == MotionEvent.ACTION_MOVE) {
            val axisX = ev.getAxisValue(MotionEvent.AXIS_X)
            val axisY = ev.getAxisValue(MotionEvent.AXIS_Y)
            val hatX = ev.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hatY = ev.getAxisValue(MotionEvent.AXIS_HAT_Y)

            val x = if (kotlin.math.abs(hatX) > kotlin.math.abs(axisX)) hatX else axisX
            val y = if (kotlin.math.abs(hatY) > kotlin.math.abs(axisY)) hatY else axisY
            val maxAxis = maxOf(kotlin.math.abs(x), kotlin.math.abs(y))

            if (maxAxis < 0.25f) {
                lastStickNavDir = 0
                stickHoldRepeating = false
                return true
            }
            if (maxAxis < 0.55f && lastStickNavDir == 0) {
                return true
            }

            val keyCode = when {
                kotlin.math.abs(x) >= kotlin.math.abs(y) && x < -0.55f -> KeyEvent.KEYCODE_DPAD_LEFT
                kotlin.math.abs(x) >= kotlin.math.abs(y) && x > 0.55f -> KeyEvent.KEYCODE_DPAD_RIGHT
                y < -0.55f -> KeyEvent.KEYCODE_DPAD_UP
                y > 0.55f -> KeyEvent.KEYCODE_DPAD_DOWN
                else -> 0
            }

            if (keyCode != 0) {
                val now = SystemClock.uptimeMillis()
                val elapsed = now - lastStickNavMs
                val shouldFire = when {
                    keyCode != lastStickNavDir -> {
                        stickHoldRepeating = false
                        true
                    }
                    !stickHoldRepeating && elapsed >= 300L -> {
                        stickHoldRepeating = true
                        true
                    }
                    stickHoldRepeating && elapsed >= 135L -> true
                    else -> false
                }
                if (shouldFire) {
                    lastStickNavDir = keyCode
                    lastStickNavMs = now
                    if (isSleepScreenActiveState.value) {
                        isSleepScreenActiveState.value = false
                        return true
                    }
                    if (showUpdateDialogState.value && availableUpdateState.value != null) {
                        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) updatePromptButtonIndexState.intValue = 0
                        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) updatePromptButtonIndexState.intValue = 1
                        return true
                    }
                    if (crashedBuildAlertState.value != null) {
                        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) crashPromptButtonIndexState.intValue = 0
                        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) crashPromptButtonIndexState.intValue = 1
                        return true
                    }
                    when {
                        isDeterministicSetupActive() -> {
                            val cmd = when (keyCode) {
                                KeyEvent.KEYCODE_DPAD_UP -> SetupNavCommand.UP
                                KeyEvent.KEYCODE_DPAD_DOWN -> SetupNavCommand.DOWN
                                KeyEvent.KEYCODE_DPAD_LEFT -> SetupNavCommand.LEFT
                                else -> SetupNavCommand.RIGHT
                            }
                            emitSetupNavCommand(cmd)
                        }
                        isDeterministicGameMenuActive() -> {
                            val cmd = when (keyCode) {
                                KeyEvent.KEYCODE_DPAD_UP -> GameMenuNavCommand.UP
                                KeyEvent.KEYCODE_DPAD_DOWN -> GameMenuNavCommand.DOWN
                                KeyEvent.KEYCODE_DPAD_LEFT -> GameMenuNavCommand.LEFT
                                else -> GameMenuNavCommand.RIGHT
                            }
                            emitGameMenuNavCommand(cmd)
                        }
                        isDeterministicHomeActive() -> {
                            val cmd = when (keyCode) {
                                KeyEvent.KEYCODE_DPAD_UP -> HomeNavCommand.UP
                                KeyEvent.KEYCODE_DPAD_DOWN -> HomeNavCommand.DOWN
                                KeyEvent.KEYCODE_DPAD_LEFT -> HomeNavCommand.LEFT
                                else -> HomeNavCommand.RIGHT
                            }
                            handleHomeNavCommand(cmd)
                        }
                        else -> {
                            super.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
                            super.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
                        }
                    }
                }
            }
            return true
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun onInputDeviceAdded(deviceId: Int) = refreshControllerPresence()
    override fun onInputDeviceRemoved(deviceId: Int) = refreshControllerPresence()
    override fun onInputDeviceChanged(deviceId: Int) = refreshControllerPresence()

    private fun refreshControllerPresence() {
        val mgr = inputManager ?: return
        var foundName: String? = null
        for (id in mgr.inputDeviceIds) {
            val dev = mgr.getInputDevice(id) ?: continue
            if (dev.isVirtual) continue
            val src = dev.sources
            val isPad = (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
            if (isPad) {
                foundName = dev.name
                break
            }
        }
        controllerConnectedState.value = foundName != null
        controllerNameState.value = foundName
    }

    private fun refreshStorageAndDrivers() {
        volumesState.value = StorageManager.availableDataVolumes(this)
        driversState.value = GpuDriverManager.listInstalledDrivers(this)
        gameFoldersState.value = prefs.getStringSet("game_folder_uris", emptySet())?.sorted() ?: emptyList()
        val volId = settingsState.value.dataStorageVolumeId
        cacheBytesState.longValue = StorageManager.directorySizeBytes(StorageManager.cacheDir(this, volId)) +
            StorageManager.directorySizeBytes(StorageManager.shaderCacheDir(this, volId))
    }

    private fun queryDisplayName(uri: Uri): String {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx) ?: uri.lastPathSegment ?: "game.wua"
            }
        }
        return uri.lastPathSegment ?: "game.wua"
    }

    private fun libraryCacheDir(): File = File(cacheDir, "library_cache").apply { mkdirs() }

    private fun loadCachedLibrary() {
        try {
            val cacheFile = File(libraryCacheDir(), "games.json")
            if (!cacheFile.exists()) return
            val arr = JSONArray(cacheFile.readText())
            val iconsDir = File(libraryCacheDir(), "icons")
            val cached = mutableListOf<WuaGameEntry>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val titleId = o.optString("titleId")
                val filePath = o.optString("filePath")
                if (titleId.isBlank() || filePath.isBlank()) continue
                val iconFile = File(iconsDir, "$titleId.png")
                val iconBmp = if (iconFile.exists()) BitmapFactory.decodeFile(iconFile.absolutePath) else null
                cached.add(
                    WuaGameEntry(
                        filePath = filePath,
                        titleId = titleId,
                        titleName = o.optString("titleName", titleId),
                        shortName = o.optString("shortName", o.optString("titleName", titleId)),
                        publisher = o.optString("publisher", ""),
                        productCode = o.optString("productCode", ""),
                        version = o.optInt("version", 0),
                        hasUpdate = o.optBoolean("hasUpdate", false),
                        hasDlc = o.optBoolean("hasDlc", false),
                        mainRpx = o.optString("mainRpx", ""),
                        icon = iconBmp,
                        isBuilt = o.optBoolean("isBuilt", false)
                    )
                )
            }
            if (cached.isNotEmpty()) {
                gamesState.value = cached
                if (selectedGameState.value == null) {
                    selectedGameState.value = cached.first()
                }
            }
        } catch (_: Exception) {}
    }

    private fun saveCachedLibrary(games: List<WuaGameEntry>) {
        try {
            val dir = libraryCacheDir()
            val iconsDir = File(dir, "icons").apply { mkdirs() }
            val arr = JSONArray()
            for (g in games) {
                if (g.titleId.isBlank() || g.filePath.isBlank()) continue
                val o = JSONObject().apply {
                    put("filePath", g.filePath)
                    put("titleId", g.titleId)
                    put("titleName", g.titleName)
                    put("shortName", g.shortName)
                    put("publisher", g.publisher)
                    put("productCode", g.productCode)
                    put("version", g.version)
                    put("hasUpdate", g.hasUpdate)
                    put("hasDlc", g.hasDlc)
                    put("mainRpx", g.mainRpx)
                    put("isBuilt", g.isBuilt)
                }
                arr.put(o)
                val iconBmp = g.icon
                if (iconBmp != null) {
                    val iconFile = File(iconsDir, "${g.titleId}.png")
                    if (!iconFile.exists()) {
                        FileOutputStream(iconFile).use { fos ->
                            iconBmp.compress(Bitmap.CompressFormat.PNG, 90, fos)
                        }
                    }
                }
            }
            File(dir, "games.json").writeText(arr.toString())
        } catch (_: Exception) {}
    }

    private fun reloadSavedWuaLibrary() {
        val savedFiles = prefs.getStringSet("wua_uris", emptySet())?.toList() ?: emptyList()
        val savedFolders = prefs.getStringSet("game_folder_uris", emptySet())?.toList() ?: emptyList()
        val volId = settingsState.value.dataStorageVolumeId
        if (savedFolders.isNotEmpty() || savedFiles.isNotEmpty()) {
            isScanningLibraryState.value = true
        }

        lifecycleScope.launch(Dispatchers.IO) {
            val entriesByTitleId = linkedMapOf<String, WuaGameEntry>()
            val seenPaths = mutableSetOf<String>()

            suspend fun publishIncremental() {
                val snapshot = entriesByTitleId.values.toList()
                withContext(Dispatchers.Main) {
                    val customBuildsUri = customBuildsFolderUriState.value
                    val sameFolders = sameBuildsAndSavesState.value
                    val loaded = snapshot.map { g ->
                        val builtDir = StorageManager.gameBuildDir(this@MainActivity, volId, g.titleId, g.titleName)
                        val hasStandalone = File(builtDir, "unative_package.ok").exists()
                        g.copy(
                            isBuilt = g.isBuilt || hasStandalone || StorageManager.isGameBuilt(
                                context = this@MainActivity,
                                selectedVolumeId = volId,
                                titleId = g.titleId,
                                titleName = g.titleName,
                                customBuildsTreeUri = customBuildsUri,
                                sameBuildsAndSaves = sameFolders
                            )
                        )
                    }
                    gamesState.value = loaded
                    if (selectedGameState.value == null && loaded.isNotEmpty()) {
                        selectedGameState.value = loaded.first()
                    }
                }
            }

            if (gamesState.value.isEmpty() && (savedFolders.isNotEmpty() || savedFiles.isNotEmpty())) {
                withContext(Dispatchers.Main) {
                    if (statusBannerState.value.isNullOrBlank()) {
                        showToast("Scanning game folders...")
                    }
                }
            }

            // 1. Discover standalone built game folders first (so games stay playable even if the .wua is deleted!)
            val buildsRoot = StorageManager.buildsRootDir(this@MainActivity, volId)
            buildsRoot.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
                val hasPkg = File(dir, "unative_package.ok").exists() ||
                    File(dir, "code").listFiles()?.any { it.name.endsWith(".rpx", ignoreCase = true) } == true
                if (hasPkg) {
                    try {
                        UNativeBridge.inspectBuiltDirectory(dir.absolutePath)?.let { builtEntry ->
                            entriesByTitleId[builtEntry.titleId] = builtEntry.copy(isBuilt = true)
                            seenPaths.add(builtEntry.filePath)
                            publishIncremental()
                        }
                    } catch (_: Exception) {}
                }
            }

            // 2. Discover linked .wua files & folders (merge by titleId and publish incrementally so tiles appear right away)
            for (uriStr in savedFiles) {
                try {
                    val uri = Uri.parse(uriStr)
                    UNativeBridge.inspectWuaUri(contentResolver, uri, queryDisplayName(uri))?.let { wua ->
                        val existing = entriesByTitleId[wua.titleId]
                        if (existing == null) {
                            entriesByTitleId[wua.titleId] = wua
                        } else {
                            entriesByTitleId[wua.titleId] = wua.copy(isBuilt = true)
                        }
                        seenPaths.add(wua.filePath)
                        publishIncremental()
                    }
                } catch (_: Exception) {}
            }
            for (folderStr in savedFolders) {
                try {
                    val found = StorageManager.scanWuaFolder(this@MainActivity, Uri.parse(folderStr))
                    for (item in found) {
                        if (!seenPaths.contains(item.uri.toString())) {
                            UNativeBridge.inspectWuaUri(contentResolver, item.uri, item.displayName)?.let { wua ->
                                val existing = entriesByTitleId[wua.titleId]
                                if (existing == null) {
                                    entriesByTitleId[wua.titleId] = wua
                                } else {
                                    entriesByTitleId[wua.titleId] = wua.copy(isBuilt = true)
                                }
                                seenPaths.add(wua.filePath)
                                publishIncremental()
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
            publishIncremental()
            val finalSnapshot = gamesState.value
            saveCachedLibrary(finalSnapshot)
            withContext(Dispatchers.Main) {
                isScanningLibraryState.value = false
                val loaded = gamesState.value
                if (statusBannerState.value?.startsWith("Scanning") == true ||
                    statusBannerState.value?.startsWith("Rescanning") == true
                ) {
                    showToast(
                        if (loaded.isEmpty()) {
                            "No games found in the selected folder(s)"
                        } else {
                            "Library synced: ${loaded.size} game${if (loaded.size == 1) "" else "s"} ready"
                        }
                    )
                }
            }
        }
    }

    private fun addGameFolder(treeUri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {}

        val stored = prefs.getStringSet("game_folder_uris", emptySet())?.toMutableSet() ?: mutableSetOf()
        stored.add(treeUri.toString())
        prefs.edit().putStringSet("game_folder_uris", stored).apply()
        gameFoldersState.value = stored.sorted()
        showToast("Scanning folder for .wua games...")
        reloadSavedWuaLibrary()
    }

    private fun removeGameFolder(folderUri: String) {
        val stored = prefs.getStringSet("game_folder_uris", emptySet())?.toMutableSet() ?: mutableSetOf()
        stored.remove(folderUri)
        prefs.edit().putStringSet("game_folder_uris", stored).apply()
        gameFoldersState.value = stored.sorted()
        reloadSavedWuaLibrary()
    }

    private fun setCustomBuildsFolder(treeUri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (_: SecurityException) {}
        val uriStr = treeUri.toString()
        customBuildsFolderUriState.value = uriStr
        prefs.edit().putString("custom_builds_folder_uri", uriStr).apply()
        if (sameBuildsAndSavesState.value) {
            customSavesFolderUriState.value = uriStr
            prefs.edit().putString("custom_saves_folder_uri", uriStr).apply()
            showToast("Builds & Saves folder set to ${StorageManager.formatTreeUriDisplay(uriStr)}")
        } else {
            showToast("Builds folder set to ${StorageManager.formatTreeUriDisplay(uriStr)}")
        }
        reloadSavedWuaLibrary()
    }

    private fun setCustomSavesFolder(treeUri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (_: SecurityException) {}
        val uriStr = treeUri.toString()
        customSavesFolderUriState.value = uriStr
        sameBuildsAndSavesState.value = false
        prefs.edit()
            .putString("custom_saves_folder_uri", uriStr)
            .putBoolean("same_builds_and_saves", false)
            .apply()
        showToast("Saves folder set to ${StorageManager.formatTreeUriDisplay(uriStr)}")
    }

    private fun installTurnipDriverZip(uri: Uri) {
        val name = queryDisplayName(uri)
        showToast("Installing GPU driver $name...")
        lifecycleScope.launch(Dispatchers.IO) {
            val res = GpuDriverManager.installDriverZip(this@MainActivity, contentResolver, uri, name)
            withContext(Dispatchers.Main) {
                res.onSuccess { drv ->
                    val openGame = openGamePageState.value
                    if (openGame != null) {
                        val existing = PerGameProfileStore.getForTitle(this@MainActivity, openGame.titleId)
                        perGameProfilesState.value = PerGameProfileStore.save(
                            this@MainActivity,
                            existing.copy(enabled = true, driverOverride = drv.folderName)
                        )
                        refreshStorageAndDrivers()
                        showToast("Assigned ${drv.label} to ${openGame.titleName}")
                    } else {
                        val updated = settingsState.value.copy(selectedDriverFolder = drv.folderName)
                        settingsState.value = updated
                        saveSettings(updated)
                        refreshStorageAndDrivers()
                        showToast("Installed GPU driver: ${drv.label}")
                    }
                }.onFailure { err ->
                    showToast("Driver install failed: ${err.message}")
                }
            }
        }
    }

    private fun clearGameShaderCache(game: WuaGameEntry) {
        val volId = settingsState.value.dataStorageVolumeId
        val shadersDir = File(StorageManager.gameBuildDir(this, volId, game.titleId, game.titleName), "shaders")
        val freed = StorageManager.directorySizeBytes(shadersDir)
        shadersDir.deleteRecursively()
        shadersDir.mkdirs()
        refreshStorageAndDrivers()
        showToast(
            if (freed > 0L) {
                "Cleared ${StorageManager.formatBytes(freed)} of shader cache for ${game.titleName}"
            } else {
                "Shader cache for ${game.titleName} is already clear"
            }
        )
    }

    private fun importWuaZeroCopy(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {}

        val name = queryDisplayName(uri)
        showToast("Inspecting $name...")
        lifecycleScope.launch(Dispatchers.IO) {
            val inspected = try {
                UNativeBridge.inspectWuaUri(contentResolver, uri, name)
            } catch (_: Exception) {
                null
            }
            withContext(Dispatchers.Main) {
                if (inspected != null) {
                    val volId = settingsState.value.dataStorageVolumeId
                    val entry = inspected.copy(
                        isBuilt = StorageManager.isGameBuilt(
                            context = this@MainActivity,
                            selectedVolumeId = volId,
                            titleId = inspected.titleId,
                            titleName = inspected.titleName,
                            customBuildsTreeUri = customBuildsFolderUriState.value,
                            sameBuildsAndSaves = sameBuildsAndSavesState.value
                        )
                    )
                    val merged = (gamesState.value.filterNot { it.filePath == entry.filePath }) + entry
                    gamesState.value = merged
                    selectedGameState.value = entry
                    showToast("Loaded ${entry.titleName} — ready to build")
                    val stored = prefs.getStringSet("wua_uris", emptySet())?.toMutableSet() ?: mutableSetOf()
                    stored.add(uri.toString())
                    prefs.edit().putStringSet("wua_uris", stored).apply()
                } else {
                    showToast("Could not open $name as a valid .wua archive")
                }
            }
        }
    }

    private fun requestBuildWithLocationCheck(game: WuaGameEntry) {
        if (!prefs.getBoolean("build_location_confirmed", false)) {
            pendingBuildGameState.value = game
            refreshStorageAndDrivers()
            showBuildLocationDialogState.value = true
            return
        }
        openGamePageState.value = null
        selectedGameState.value = game
        currentTabState.intValue = 1
        triggerBuild(game)
    }

    private fun launchOrPrepareGame(game: WuaGameEntry) {
        if (buildSnapshotState.value.isBuilding || isLoadingLaunchState.value) return
        if (activeCompiledPath == game.filePath) {
            activeCompiledPath = null
            launchGameActivity(game)
            return
        }
        val volId = settingsState.value.dataStorageVolumeId
        val standaloneDir = StorageManager.gameBuildDir(this, volId, game.titleId, game.titleName)
        val hasStandalonePkg = File(standaloneDir, "unative_package.ok").exists() ||
            (!game.filePath.startsWith("content://") && File(game.filePath, "code").isDirectory)

        // Load clean session from standalone build folder OR stream directly from .wua (Direct Play)
        openGamePageState.value = null
        isLoadingLaunchState.value = true
        showToast(
            if (hasStandalonePkg) "Loading ${game.titleName}..."
            else "Launching ${game.titleName} directly from .wua..."
        )
        lifecycleScope.launch(Dispatchers.IO) {
            val res = try {
                if (hasStandalonePkg) {
                    val dirToLoad = if (!game.filePath.startsWith("content://") && File(game.filePath, "code").isDirectory) {
                        game.filePath
                    } else {
                        standaloneDir.absolutePath
                    }
                    UNativeBridge.loadBuiltDirectory(dirToLoad)
                } else {
                    UNativeBridge.buildGameUri(contentResolver, Uri.parse(game.filePath), game.titleName)
                }
            } catch (t: Throwable) {
                BuildResultInfo(
                    success = false,
                    titleName = game.titleName,
                    titleId = game.titleId,
                    errorMessage = "Could not load ${game.titleName}: ${t.message ?: t.javaClass.simpleName}"
                )
            }
            withContext(Dispatchers.Main) {
                isLoadingLaunchState.value = false
                if (res.success) {
                    activeCompiledPath = null // Force clean session on next relaunch after exiting GameActivity
                    statusBannerState.value = null
                    launchGameActivity(game)
                } else {
                    selectedGameState.value = game
                    crashedBuildAlertState.value = game.titleName to (res.errorMessage ?: "Failed to load native build")
                }
            }
        }
    }

    private fun triggerBuild(game: WuaGameEntry) {
        if (buildSnapshotState.value.isBuilding) return
        // Request notification permission once on Android 13+ so background screen-off progress shows cleanly
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { requestNotificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
        val volId = settingsState.value.dataStorageVolumeId
        val started = AotBuildCoordinator.startBuild(
            context = this,
            request = AotBuildRequest(
                game = game,
                buildsVolumeId = volId,
                savesVolumeId = volId,
                customBuildsTreeUri = customBuildsFolderUriState.value,
                customSavesTreeUri = customSavesFolderUriState.value,
                sameBuildsAndSaves = sameBuildsAndSavesState.value
            )
        )
        if (started) {
            showToast("Building ${game.titleName} (safe to turn screen off)")
        } else {
            showToast("Could not start background build service")
        }
    }

    private fun shareCurrentLogs(overrideGameName: String? = null) {
        val name = overrideGameName?.takeIf { it.isNotBlank() }
            ?: selectedGameState.value?.titleName?.takeIf { it.isNotBlank() }
            ?: selectedGameState.value?.titleId
            ?: "U_Native"
        LogShareHelper.shareDiagnosticsLog(this, titleTag = name)
    }

    private fun loadSavedSettings() {
        // Default new installations to Classic Pearl (Light) — users pick their preference in Setup!
        val themeId = prefs.getInt("theme_mode", AppThemeMode.LIGHT.id)
        val screenVal = prefs.getInt("screen_mode", ScreenMode.TV_ONLY.nativeValue)
        val overlayId = prefs.getInt("overlay_mode", OverlayVisibilityMode.AUTO_HIDE_ON_CONTROLLER.id)

        settingsState.value = UNativeSettings(
            themeMode = AppThemeMode.entries.firstOrNull { it.id == themeId } ?: AppThemeMode.LIGHT,
            resolutionScale = prefs.getFloat("res_scale", 1.0f),
            vsyncEnabled = prefs.getBoolean("vsync", true),
            screenMode = ScreenMode.entries.firstOrNull { it.nativeValue == screenVal } ?: ScreenMode.TV_ONLY,
            overlayMode = OverlayVisibilityMode.entries.firstOrNull { it.id == overlayId }
                ?: OverlayVisibilityMode.AUTO_HIDE_ON_CONTROLLER,
            overlayOpacity = prefs.getFloat("overlay_opacity", 0.65f),
            overlayScale = prefs.getFloat("overlay_scale", 1.0f),
            hapticFeedback = prefs.getBoolean("haptics", true),
            swapNintendoFaceButtons = prefs.getBoolean("swap_face", true),
            stickDeadzone = prefs.getFloat("deadzone", 0.12f),
            gyroEnabled = prefs.getBoolean("gyro", true),
            showPerfHud = prefs.getBoolean("show_perf_hud", false),
            selectedDriverFolder = prefs.getString("gpu_driver_folder", "") ?: "",
            patchBcnTextures = prefs.getBoolean("patch_bcn", true),
            dataStorageVolumeId = prefs.getString("data_volume_id", "") ?: ""
        )
    }

    private fun saveSettings(s: UNativeSettings) {
        prefs.edit()
            .putInt("theme_mode", s.themeMode.id)
            .putFloat("res_scale", s.resolutionScale)
            .putBoolean("vsync", s.vsyncEnabled)
            .putInt("screen_mode", s.screenMode.nativeValue)
            .putInt("overlay_mode", s.overlayMode.id)
            .putFloat("overlay_opacity", s.overlayOpacity)
            .putFloat("overlay_scale", s.overlayScale)
            .putBoolean("haptics", s.hapticFeedback)
            .putBoolean("swap_face", s.swapNintendoFaceButtons)
            .putFloat("deadzone", s.stickDeadzone)
            .putBoolean("gyro", s.gyroEnabled)
            .putBoolean("show_perf_hud", s.showPerfHud)
            .putString("gpu_driver_folder", s.selectedDriverFolder)
            .putBoolean("patch_bcn", s.patchBcnTextures)
            .putString("data_volume_id", s.dataStorageVolumeId)
            .apply()
    }

    private fun launchGameActivity(game: WuaGameEntry) {
        val s = settingsState.value
        val resolved = PerGameProfileStore.resolveLaunchConfig(this, s, game.titleId)
        val activeDriver = GpuDriverManager.findDriverByFolder(this, resolved.driverFolder)
        val cacheDir = StorageManager.shaderCacheDir(this, s.dataStorageVolumeId).absolutePath
        val gameSaveDir = StorageManager.gameSaveDir(this, s.dataStorageVolumeId, game.titleId, game.titleName).absolutePath
        val intent = Intent(this, GameActivity::class.java).apply {
            putExtra("wua_path", game.filePath)
            putExtra("title_name", game.titleName)
            putExtra("title_id", game.titleId)
            putExtra("theme_mode", s.themeMode.id)
            putExtra("show_controller_hints", showControllerHintsState.value)
            putExtra("res_scale", resolved.resolutionScale)
            putExtra("vsync", resolved.vsyncEnabled)
            putExtra("screen_mode", resolved.screenMode.nativeValue)
            putExtra("overlay_mode", resolved.overlayMode.id)
            putExtra("overlay_opacity", resolved.overlayOpacity)
            putExtra("overlay_scale", resolved.overlayScale)
            putExtra("haptics", resolved.hapticFeedback)
            putExtra("swap_face", resolved.swapNintendoFaceButtons)
            putExtra("deadzone", resolved.stickDeadzone)
            putExtra("gyro", resolved.gyroEnabled)
            putExtra("show_perf_hud", resolved.showPerfHud)
            putExtra("driver_dir", activeDriver?.dirPath ?: "")
            putExtra("driver_lib", activeDriver?.libraryName ?: "")
            putExtra("cache_dir", cacheDir)
            putExtra("game_save_dir", gameSaveDir)
            putExtra("patch_bcn", resolved.patchBcnTextures)
            putExtra("frame_gen_mode", resolved.frameGenMode.id)
            putExtra("frame_gen_target_fps", resolved.frameGenMode.targetFps)
            putExtra("fps_cap", resolved.fpsCap.value)
            putExtra("async_shaders", resolved.asyncShaderCompile)
            putExtra("using_custom_profile", resolved.usingCustomProfile)
        }
        startActivity(intent)
    }

    private fun checkForAppUpdates(userInitiated: Boolean) {
        if (isCheckingUpdateState.value) return
        isCheckingUpdateState.value = true
        lifecycleScope.launch {
            val res = AppUpdateChecker.checkForUpdate()
            isCheckingUpdateState.value = false
            res.onSuccess { info ->
                if (info != null) {
                    if (availableUpdateState.value?.tagName != info.tagName) {
                        updateDownloadState.value = AppUpdateDownloadState()
                        pendingInstallAfterPermissionPath = null
                    }
                    availableUpdateState.value = info
                    val shouldPop = userInitiated ||
                        (setupCompletedState.value && !AppUpdateChecker.isDismissed(this@MainActivity, info.tagName))
                    if (shouldPop) {
                        updatePromptButtonIndexState.intValue = 1
                        showUpdateDialogState.value = true
                    } else if (setupCompletedState.value) {
                        showToast("Update available: ${info.displayVersion}")
                    }
                } else if (userInitiated) {
                    showToast("U Native v${AppUpdateChecker.currentVersionName()} is up to date")
                }
            }.onFailure {
                if (userInitiated) {
                    showToast("Could not check GitHub for updates (offline?)")
                }
            }
        }
    }

    private fun stageAndInstallDownloadedApk(apkFile: File, displayName: String) {
        if (updateDownloadState.value.isStagingInstall) return
        updateDownloadState.value = updateDownloadState.value.copy(
            isStagingInstall = true,
            signatureMismatch = false,
            errorMessage = null
        )
        lifecycleScope.launch {
            when (val res = AppUpdateChecker.stageAndCommitApkInstall(this@MainActivity, apkFile, displayName)) {
                AppUpdateChecker.InstallLaunchResult.SessionCommitted -> {
                    // AppUpdateInstallReceiver will fire PendingUserAction shortly and clear isStagingInstall.
                }
                AppUpdateChecker.InstallLaunchResult.NeedsPermission -> {
                    pendingInstallAfterPermissionPath = apkFile.absolutePath
                    updateDownloadState.value = updateDownloadState.value.copy(isStagingInstall = false)
                    showToast("Enable 'Allow from this source', then press Back to install automatically")
                }
                is AppUpdateChecker.InstallLaunchResult.SignatureMismatch -> {
                    updateDownloadState.value = updateDownloadState.value.copy(
                        isStagingInstall = false,
                        signatureMismatch = true,
                        errorMessage = res.message
                    )
                }
                is AppUpdateChecker.InstallLaunchResult.Failed -> {
                    updateDownloadState.value = updateDownloadState.value.copy(
                        isStagingInstall = false,
                        downloadedApkPath = null,
                        errorMessage = res.reason
                    )
                }
            }
        }
    }

    private fun startUpdateDownloadAndInstall() {
        val upd = availableUpdateState.value ?: return
        val cur = updateDownloadState.value
        if (cur.isDownloading || cur.isStagingInstall) return

        // If a pre-v0.19 signature mismatch was detected, tapping the primary button opens Android's
        // clean uninstall dialog so the user can swap to the permanent keystore build (APK is already in Downloads!).
        if (cur.signatureMismatch) {
            runCatching {
                val uninstallIntent = Intent(
                    Intent.ACTION_DELETE,
                    Uri.parse("package:$packageName")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(uninstallIntent)
            }.onFailure {
                showToast("Open Android Settings → Apps → U Native → Uninstall, then install from Downloads")
            }
            return
        }

        val existingPath = cur.downloadedApkPath
        if (!existingPath.isNullOrBlank()) {
            val f = File(existingPath)
            if (f.exists() && f.length() >= 1_000_000L) {
                stageAndInstallDownloadedApk(f, upd.apkFileName)
                return
            }
        }
        updateDownloadState.value = AppUpdateDownloadState(
            isDownloading = true,
            downloadedBytes = 0L,
            totalBytes = upd.apkSizeBytes
        )
        lifecycleScope.launch {
            val res = AppUpdateChecker.downloadApk(this@MainActivity, upd) { done, total ->
                runOnUiThread {
                    updateDownloadState.value = updateDownloadState.value.copy(
                        isDownloading = true,
                        downloadedBytes = done,
                        totalBytes = total
                    )
                }
            }
            res.onSuccess { apkFile ->
                updateDownloadState.value = AppUpdateDownloadState(
                    isDownloading = false,
                    downloadedBytes = apkFile.length(),
                    totalBytes = apkFile.length(),
                    downloadedApkPath = apkFile.absolutePath
                )
                stageAndInstallDownloadedApk(apkFile, upd.apkFileName)
            }.onFailure { err ->
                updateDownloadState.value = AppUpdateDownloadState(
                    isDownloading = false,
                    errorMessage = err.message ?: "Download failed. Try again or open GitHub."
                )
            }
        }
    }

    private fun openAvailableUpdateInBrowser() {
        val url = availableUpdateState.value?.htmlUrl ?: return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            showToast("Could not open browser for release link")
        }
    }
}
