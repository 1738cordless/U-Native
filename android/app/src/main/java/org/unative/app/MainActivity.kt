package org.unative.app

import android.content.Context
import android.content.Intent
import android.hardware.input.InputManager
import android.net.Uri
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
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.unative.app.gpu.GpuDriverManager
import org.unative.app.gpu.InstalledGpuDriver
import org.unative.app.model.AppThemeMode
import org.unative.app.model.BuildResultInfo
import org.unative.app.model.OverlayVisibilityMode
import org.unative.app.model.ScreenMode
import org.unative.app.model.UNativeSettings
import org.unative.app.model.WuaGameEntry
import org.unative.app.nativebridge.UNativeBridge
import org.unative.app.storage.StorageManager
import org.unative.app.storage.StorageVolumeOption
import org.unative.app.ui.UNativeAppShell
import org.unative.app.ui.state.BuildHistoryEntry
import org.unative.app.ui.state.BuildHistoryStore
import org.unative.app.ui.state.PlaytimeStats
import org.unative.app.ui.state.PlaytimeStore
import org.unative.app.util.LogShareHelper

class MainActivity : ComponentActivity(), InputManager.InputDeviceListener {

    private var gamesState = mutableStateOf<List<WuaGameEntry>>(emptyList())
    private var selectedGameState = mutableStateOf<WuaGameEntry?>(null)
    private var activeBuildGameState = mutableStateOf<WuaGameEntry?>(null)
    private var currentTabState = mutableIntStateOf(0)
    private var isBuildingState = mutableStateOf(false)
    private var lastBuildResultState = mutableStateOf<BuildResultInfo?>(null)
    private var buildHistoryState = mutableStateOf<List<BuildHistoryEntry>>(emptyList())
    private var playtimeState = mutableStateOf<Map<String, PlaytimeStats>>(emptyMap())
    private var diagnosticsState = mutableStateOf("")
    private var statusBannerState = mutableStateOf<String?>(null)
    private var settingsState = mutableStateOf(UNativeSettings(themeMode = AppThemeMode.LIGHT))
    private var driversState = mutableStateOf<List<InstalledGpuDriver>>(emptyList())
    private var volumesState = mutableStateOf<List<StorageVolumeOption>>(emptyList())
    private var gameFoldersState = mutableStateOf<List<String>>(emptyList())
    private var cacheBytesState = mutableLongStateOf(0L)
    private var showBuildLocationDialogState = mutableStateOf(false)
    private var showLibraryFilterDialogState = mutableStateOf(false)
    private var showExitPromptState = mutableStateOf(false)
    private var exitPromptTickState = mutableIntStateOf(0)
    private var pendingBuildGameState = mutableStateOf<WuaGameEntry?>(null)
    private var setupCompletedState = mutableStateOf(false)
    private var showControllerHintsState = mutableStateOf(false)
    private var controllerConnectedState = mutableStateOf(false)
    private var controllerNameState = mutableStateOf<String?>(null)
    private var activeCompiledPath: String? = null
    private var exitPromptHideJob: Job? = null

    private val prefs by lazy { getSharedPreferences("unative_prefs", Context.MODE_PRIVATE) }
    private var inputManager: InputManager? = null
    private var lastStickNavDir = 0
    private var lastStickNavMs = 0L
    private var stickHoldRepeating = false
    private var lastDpadRepeatMs = 0L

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enterImmersiveFullscreen()
        LogShareHelper.installCrashHandler(applicationContext)

        loadSavedSettings()
        setupCompletedState.value = prefs.getBoolean("setup_completed", false)
        showControllerHintsState.value = prefs.getBoolean("show_controller_hints", false)
        buildHistoryState.value = BuildHistoryStore.getHistory(this)
        playtimeState.value = PlaytimeStore.getAll(this)

        inputManager = getSystemService(Context.INPUT_SERVICE) as? InputManager
        inputManager?.registerInputDeviceListener(this, Handler(Looper.getMainLooper()))
        refreshControllerPresence()

        refreshStorageAndDrivers()
        reloadSavedWuaLibrary()

        // Smart Back / B handling: non-Home tabs return to Home first; Home requires double-press to exit
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackOrBNavigation()
            }
        })

        setContent {
            val settings = settingsState.value
            UNativeAppShell(
                settings = settings,
                setupCompleted = setupCompletedState.value,
                showControllerHints = showControllerHintsState.value,
                currentTab = currentTabState.intValue,
                games = gamesState.value,
                activeBuildGame = activeBuildGameState.value,
                isBuilding = isBuildingState.value,
                lastBuildResult = lastBuildResultState.value,
                buildHistory = buildHistoryState.value,
                playtimeByTitleId = playtimeState.value,
                diagnosticsText = diagnosticsState.value,
                statusBanner = statusBannerState.value,
                buildLocationPath = StorageManager.buildsRootDir(
                    this@MainActivity,
                    settings.dataStorageVolumeId
                ).absolutePath,
                installedDrivers = driversState.value,
                storageVolumes = volumesState.value,
                gameFolderUris = gameFoldersState.value,
                cacheSizeBytes = cacheBytesState.longValue,
                controllerConnected = controllerConnectedState.value,
                controllerName = controllerNameState.value,
                showBuildLocationDialog = showBuildLocationDialogState.value,
                hasPendingBuildGame = pendingBuildGameState.value != null,
                showLibraryFilterDialog = showLibraryFilterDialogState.value,
                showExitPrompt = showExitPromptState.value,
                exitPromptTick = exitPromptTickState.intValue,
                onSelectTab = { newTab ->
                    dismissExitPrompt()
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
                onCompleteSetup = {
                    prefs.edit().putBoolean("setup_completed", true).apply()
                    setupCompletedState.value = true
                    reloadSavedWuaLibrary()
                },
                onRerunSetup = {
                    setupCompletedState.value = false
                },
                onSelectGameFolderClick = { pickGameFolderLauncher.launch(null) },
                onImportWuaClick = { pickWuaLauncher.launch(arrayOf("*/*")) },
                onRescanFoldersClick = {
                    statusBannerState.value = "Rescanning linked game folders..."
                    reloadSavedWuaLibrary()
                },
                onRemoveGameFolderClick = { folderUri -> removeGameFolder(folderUri) },
                onOpenLibraryFilter = { showLibraryFilterDialogState.value = true },
                onDismissLibraryFilter = { showLibraryFilterDialogState.value = false },
                onShareLogsClick = { gameName -> shareCurrentLogs(gameName) },
                onDismissBanner = { statusBannerState.value = null },
                onBuildClick = { game -> requestBuildWithLocationCheck(game) },
                onPlayClick = { game -> launchOrPrepareGame(game) },
                onOpenBuildTabForGame = { game ->
                    selectedGameState.value = game
                    currentTabState.intValue = 1
                },
                onChangeBuildLocationClick = {
                    refreshStorageAndDrivers()
                    showBuildLocationDialogState.value = true
                },
                onRefreshDiagnostics = {
                    diagnosticsState.value = LogShareHelper.buildCompleteReport(this@MainActivity)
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
                onDriverDownloadedAndInstalled = { drv ->
                    val updated = settingsState.value.copy(selectedDriverFolder = drv.folderName)
                    settingsState.value = updated
                    saveSettings(updated)
                    refreshStorageAndDrivers()
                    statusBannerState.value = "Installed & activated GPU driver: ${drv.label}"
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
                    statusBannerState.value = "Cleared ${StorageManager.formatBytes(freed)} of build & shader cache."
                    refreshStorageAndDrivers()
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
                        selectedGameState.value = pending
                        currentTabState.intValue = 1
                        triggerBuild(pending)
                    }
                },
                onDismissBuildLocationDialog = {
                    showBuildLocationDialogState.value = false
                    pendingBuildGameState.value = null
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        enterImmersiveFullscreen()
        // Refresh recorded playtime immediately when returning from GameActivity
        playtimeState.value = PlaytimeStore.getAll(this)
        refreshControllerPresence()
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
        inputManager?.unregisterInputDeviceListener(this)
    }

    private fun dismissExitPrompt() {
        exitPromptHideJob?.cancel()
        exitPromptHideJob = null
        showExitPromptState.value = false
    }

    private fun handleBackOrBNavigation() {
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
            // In Setup Wizard, let Back/B be gentle and never abruptly kill the app on accidental press
            if (showExitPromptState.value) {
                finish()
            } else {
                triggerExitPrompt()
            }
            return
        }
        // If on Builds or Settings, return to Home (Library) first!
        if (currentTabState.intValue != 0) {
            dismissExitPrompt()
            currentTabState.intValue = 0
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

    // Calm, console-grade D-Pad repeat pacing + Controller B back routing
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BUTTON_B) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                handleBackOrBNavigation()
            }
            return true
        }
        val isDpad = event.keyCode == KeyEvent.KEYCODE_DPAD_UP ||
            event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
            event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
            event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
        if (isDpad && event.action == KeyEvent.ACTION_DOWN && event.repeatCount > 0) {
            val now = SystemClock.uptimeMillis()
            if (now - lastDpadRepeatMs < 155L) return true
            lastDpadRepeatMs = now
        }
        return super.dispatchKeyEvent(event)
    }

    // Two-stage Left Analog Stick & Hat D-Pad navigation with hysteresis (360ms hold delay -> 160ms steady glide)
    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        val isGamepad = (ev.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (ev.source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
        if (isGamepad && ev.action == MotionEvent.ACTION_MOVE) {
            val axisX = ev.getAxisValue(MotionEvent.AXIS_X)
            val axisY = ev.getAxisValue(MotionEvent.AXIS_Y)
            val hatX = ev.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hatY = ev.getAxisValue(MotionEvent.AXIS_HAT_Y)

            val x = if (kotlin.math.abs(hatX) > kotlin.math.abs(axisX)) hatX else axisX
            val y = if (kotlin.math.abs(hatY) > kotlin.math.abs(axisY)) hatY else axisY
            val maxAxis = maxOf(kotlin.math.abs(x), kotlin.math.abs(y))

            // Hysteresis: release cleanly below 0.30f; require deliberate 0.65f push to activate
            if (maxAxis < 0.30f) {
                lastStickNavDir = 0
                stickHoldRepeating = false
                return true
            }
            if (maxAxis < 0.65f && lastStickNavDir == 0) {
                return true
            }

            val keyCode = when {
                kotlin.math.abs(x) >= kotlin.math.abs(y) && x < -0.65f -> KeyEvent.KEYCODE_DPAD_LEFT
                kotlin.math.abs(x) >= kotlin.math.abs(y) && x > 0.65f -> KeyEvent.KEYCODE_DPAD_RIGHT
                y < -0.65f -> KeyEvent.KEYCODE_DPAD_UP
                y > 0.65f -> KeyEvent.KEYCODE_DPAD_DOWN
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
                    !stickHoldRepeating && elapsed >= 360L -> {
                        stickHoldRepeating = true
                        true
                    }
                    stickHoldRepeating && elapsed >= 160L -> true
                    else -> false
                }
                if (shouldFire) {
                    lastStickNavDir = keyCode
                    lastStickNavMs = now
                    super.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
                    super.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
                }
            }
            // Always consume gamepad joystick motion so Android does not double-fire focus moves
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

    private fun reloadSavedWuaLibrary() {
        val savedFiles = prefs.getStringSet("wua_uris", emptySet())?.toList() ?: emptyList()
        val savedFolders = prefs.getStringSet("game_folder_uris", emptySet())?.toList() ?: emptyList()
        if (savedFiles.isEmpty() && savedFolders.isEmpty()) {
            gamesState.value = emptyList()
            return
        }

        lifecycleScope.launch(Dispatchers.IO) {
            val entries = linkedMapOf<String, WuaGameEntry>()
            for (uriStr in savedFiles) {
                try {
                    val uri = Uri.parse(uriStr)
                    UNativeBridge.inspectWuaUri(contentResolver, uri, queryDisplayName(uri))?.let {
                        entries[it.filePath] = it
                    }
                } catch (_: Exception) {}
            }
            for (folderStr in savedFolders) {
                try {
                    val found = StorageManager.scanWuaFolder(this@MainActivity, Uri.parse(folderStr))
                    for (item in found) {
                        if (!entries.containsKey(item.uri.toString())) {
                            UNativeBridge.inspectWuaUri(contentResolver, item.uri, item.displayName)?.let {
                                entries[it.filePath] = it
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
            withContext(Dispatchers.Main) {
                val volId = settingsState.value.dataStorageVolumeId
                val loaded = entries.values.map { g ->
                    g.copy(isBuilt = StorageManager.isGameBuilt(this@MainActivity, volId, g.titleId))
                }
                gamesState.value = loaded
                if (selectedGameState.value == null && loaded.isNotEmpty()) {
                    selectedGameState.value = loaded.first()
                }
                if (statusBannerState.value?.startsWith("Scanning") == true ||
                    statusBannerState.value?.startsWith("Rescanning") == true
                ) {
                    statusBannerState.value = if (loaded.isEmpty()) {
                        "No .wua archives found in the selected folder(s)."
                    } else {
                        "Library synced: ${loaded.size} .wua game${if (loaded.size == 1) "" else "s"} ready."
                    }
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
        statusBannerState.value = "Scanning folder for .wua games..."
        reloadSavedWuaLibrary()
    }

    private fun removeGameFolder(folderUri: String) {
        val stored = prefs.getStringSet("game_folder_uris", emptySet())?.toMutableSet() ?: mutableSetOf()
        stored.remove(folderUri)
        prefs.edit().putStringSet("game_folder_uris", stored).apply()
        gameFoldersState.value = stored.sorted()
        reloadSavedWuaLibrary()
    }

    private fun installTurnipDriverZip(uri: Uri) {
        val name = queryDisplayName(uri)
        statusBannerState.value = "Installing GPU driver $name..."
        lifecycleScope.launch(Dispatchers.IO) {
            val res = GpuDriverManager.installDriverZip(this@MainActivity, contentResolver, uri, name)
            withContext(Dispatchers.Main) {
                res.onSuccess { drv ->
                    val updated = settingsState.value.copy(selectedDriverFolder = drv.folderName)
                    settingsState.value = updated
                    saveSettings(updated)
                    refreshStorageAndDrivers()
                    statusBannerState.value = "Installed & activated GPU driver: ${drv.label}"
                }.onFailure { err ->
                    statusBannerState.value = "Driver install failed: ${err.message}"
                }
            }
        }
    }

    private fun importWuaZeroCopy(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {}

        val name = queryDisplayName(uri)
        statusBannerState.value = "Inspecting $name..."
        lifecycleScope.launch(Dispatchers.IO) {
            val inspected = try {
                UNativeBridge.inspectWuaUri(contentResolver, uri, name)
            } catch (_: Exception) {
                null
            }
            val diag = LogShareHelper.buildCompleteReport(this@MainActivity, "Imported URI: $name")
            withContext(Dispatchers.Main) {
                diagnosticsState.value = diag
                if (inspected != null) {
                    val volId = settingsState.value.dataStorageVolumeId
                    val entry = inspected.copy(
                        isBuilt = StorageManager.isGameBuilt(this@MainActivity, volId, inspected.titleId)
                    )
                    val merged = (gamesState.value.filterNot { it.filePath == entry.filePath }) + entry
                    gamesState.value = merged
                    selectedGameState.value = entry
                    statusBannerState.value = "Loaded ${entry.titleName} (${entry.titleId}) — ready to build!"
                    val stored = prefs.getStringSet("wua_uris", emptySet())?.toMutableSet() ?: mutableSetOf()
                    stored.add(uri.toString())
                    prefs.edit().putStringSet("wua_uris", stored).apply()
                } else {
                    statusBannerState.value = "Could not open $name as a valid .wua archive. Tap Logs to share details."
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
        selectedGameState.value = game
        currentTabState.intValue = 1
        triggerBuild(game)
    }

    private fun launchOrPrepareGame(game: WuaGameEntry) {
        if (activeCompiledPath == game.filePath) {
            launchGameActivity(game)
            return
        }
        // Warm-load the AOT session into memory from the .wua before entering GameActivity
        if (isBuildingState.value) return
        isBuildingState.value = true
        statusBannerState.value = "Loading native build for ${game.titleName}..."
        lifecycleScope.launch(Dispatchers.IO) {
            val res = UNativeBridge.buildGameUri(contentResolver, Uri.parse(game.filePath), game.titleName)
            withContext(Dispatchers.Main) {
                isBuildingState.value = false
                if (res.success) {
                    activeCompiledPath = game.filePath
                    statusBannerState.value = null
                    launchGameActivity(game)
                } else {
                    lastBuildResultState.value = res
                    selectedGameState.value = game
                    currentTabState.intValue = 1
                    statusBannerState.value = "Failed to load build: ${res.errorMessage}"
                }
            }
        }
    }

    private fun triggerBuild(game: WuaGameEntry) {
        if (isBuildingState.value) return
        activeBuildGameState.value = game
        isBuildingState.value = true
        lifecycleScope.launch(Dispatchers.IO) {
            val uri = Uri.parse(game.filePath)
            val result = UNativeBridge.buildGameUri(contentResolver, uri, game.titleName)
            val diag = LogShareHelper.buildCompleteReport(this@MainActivity)
            var savedPackDir: String? = null
            if (result.success) {
                val manifest = JSONObject().apply {
                    put("appVersion", BuildConfig.VERSION_NAME)
                    put("titleId", result.titleId)
                    put("titleName", result.titleName)
                    put("functions", result.functions)
                    put("instructions", result.instructions)
                    put("decodedInstructions", result.decodedInstructions)
                    put("nativeArm64Blocks", result.nativeArm64Blocks)
                    put("imports", result.imports)
                    put("compileTimeMs", result.compileTimeMs)
                    put("builtAtEpochMs", System.currentTimeMillis())
                }.toString(2)
                savedPackDir = StorageManager.saveBuildPack(
                    this@MainActivity,
                    settingsState.value.dataStorageVolumeId,
                    result.titleId,
                    manifest,
                    diag
                ).absolutePath
            }
            val updatedHistory = BuildHistoryStore.recordBuild(
                context = this@MainActivity,
                result = result,
                fallbackTitleName = game.titleName,
                fallbackTitleId = game.titleId,
                outputPath = savedPackDir ?: ""
            )
            withContext(Dispatchers.Main) {
                isBuildingState.value = false
                activeBuildGameState.value = null
                lastBuildResultState.value = result
                buildHistoryState.value = updatedHistory
                diagnosticsState.value = diag
                if (result.success) {
                    activeCompiledPath = game.filePath
                    statusBannerState.value = "Built ${game.titleName} to ${savedPackDir ?: "build folder"}"
                    gamesState.value = gamesState.value.map {
                        if (it.filePath == game.filePath) it.copy(isBuilt = true) else it
                    }
                    selectedGameState.value = selectedGameState.value?.let {
                        if (it.filePath == game.filePath) it.copy(isBuilt = true) else it
                    }
                    refreshStorageAndDrivers()
                }
            }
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
        val activeDriver = GpuDriverManager.findDriverByFolder(this, s.selectedDriverFolder)
        val cacheDir = StorageManager.shaderCacheDir(this, s.dataStorageVolumeId).absolutePath
        val intent = Intent(this, GameActivity::class.java).apply {
            putExtra("wua_path", game.filePath)
            putExtra("title_name", game.titleName)
            putExtra("title_id", game.titleId)
            putExtra("theme_mode", s.themeMode.id)
            putExtra("show_controller_hints", showControllerHintsState.value)
            putExtra("res_scale", s.resolutionScale)
            putExtra("vsync", s.vsyncEnabled)
            putExtra("screen_mode", s.screenMode.nativeValue)
            putExtra("overlay_mode", s.overlayMode.id)
            putExtra("overlay_opacity", s.overlayOpacity)
            putExtra("overlay_scale", s.overlayScale)
            putExtra("haptics", s.hapticFeedback)
            putExtra("swap_face", s.swapNintendoFaceButtons)
            putExtra("deadzone", s.stickDeadzone)
            putExtra("gyro", s.gyroEnabled)
            putExtra("show_perf_hud", s.showPerfHud)
            putExtra("driver_dir", activeDriver?.dirPath ?: "")
            putExtra("driver_lib", activeDriver?.libraryName ?: "")
            putExtra("cache_dir", cacheDir)
            putExtra("patch_bcn", s.patchBcnTextures)
        }
        startActivity(intent)
    }
}
