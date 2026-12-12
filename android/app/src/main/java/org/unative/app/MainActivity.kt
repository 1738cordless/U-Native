package org.unative.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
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
import org.unative.app.storage.StorageManager
import org.unative.app.storage.StorageVolumeOption
import org.unative.app.ui.screens.BuildScreen
import org.unative.app.ui.screens.LibraryScreen
import org.unative.app.ui.screens.SettingsScreen
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeTheme
import org.unative.app.util.LogShareHelper

class MainActivity : ComponentActivity() {

    private var gamesState = mutableStateOf<List<WuaGameEntry>>(emptyList())
    private var selectedGameState = mutableStateOf<WuaGameEntry?>(null)
    private var currentTabState = mutableIntStateOf(0)
    private var isBuildingState = mutableStateOf(false)
    private var lastBuildResultState = mutableStateOf<BuildResultInfo?>(null)
    private var diagnosticsState = mutableStateOf("")
    private var statusBannerState = mutableStateOf<String?>(null)
    private var settingsState = mutableStateOf(UNativeSettings())
    private var driversState = mutableStateOf<List<InstalledGpuDriver>>(emptyList())
    private var volumesState = mutableStateOf<List<StorageVolumeOption>>(emptyList())
    private var gameFoldersState = mutableStateOf<List<String>>(emptyList())
    private var cacheBytesState = mutableLongStateOf(0L)

    private val prefs by lazy { getSharedPreferences("unative_prefs", Context.MODE_PRIVATE) }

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
        LogShareHelper.installCrashHandler(applicationContext)
        loadSavedSettings()
        refreshStorageAndDrivers()
        reloadSavedWuaLibrary()

        setContent {
            val settings by settingsState
            UNativeTheme(themeMode = settings.themeMode) {
                val palette = LocalUNativeColors.current
                val tab by currentTabState

                Box(modifier = Modifier.fillMaxSize()) {
                    Image(
                        painter = painterResource(
                            if (palette.isDark) R.drawable.u_native_bg_dark else R.drawable.u_native_bg_light
                        ),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )

                    Scaffold(
                        containerColor = Color.Transparent,
                        bottomBar = {
                            NavigationBar(containerColor = palette.glassNavBar) {
                                NavigationBarItem(
                                    selected = tab == 0,
                                    onClick = { currentTabState.intValue = 0 },
                                    icon = { Icon(Icons.Default.SportsEsports, contentDescription = null) },
                                    label = { Text("Library") }
                                )
                                NavigationBarItem(
                                    selected = tab == 1,
                                    onClick = { currentTabState.intValue = 1 },
                                    icon = { Icon(Icons.Default.Build, contentDescription = null) },
                                    label = { Text("Builder") }
                                )
                                NavigationBarItem(
                                    selected = tab == 2,
                                    onClick = {
                                        currentTabState.intValue = 2
                                        refreshStorageAndDrivers()
                                    },
                                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                                    label = { Text("Settings") }
                                )
                            }
                        }
                    ) { padding ->
                        Box(modifier = Modifier.padding(padding)) {
                            when (tab) {
                                0 -> LibraryScreen(
                                    games = gamesState.value,
                                    statusBanner = statusBannerState.value,
                                    onImportWuaClick = { pickWuaLauncher.launch(arrayOf("*/*")) },
                                    onShareLogsClick = { shareCurrentLogs() },
                                    onBuildClick = { game ->
                                        selectedGameState.value = game
                                        currentTabState.intValue = 1
                                        triggerBuild(game)
                                    },
                                    onPlayClick = { game -> launchGameActivity(game) }
                                )
                                1 -> BuildScreen(
                                    selectedGame = selectedGameState.value,
                                    isBuilding = isBuildingState.value,
                                    lastResult = lastBuildResultState.value,
                                    diagnosticsText = diagnosticsState.value,
                                    onRunBuild = { triggerBuild(it) },
                                    onLaunchGame = { launchGameActivity(it) },
                                    onRefreshDiagnostics = {
                                        diagnosticsState.value = LogShareHelper.buildCompleteReport(this@MainActivity)
                                    },
                                    onShareLogsClick = { shareCurrentLogs() }
                                )
                                2 -> SettingsScreen(
                                    settings = settings,
                                    installedDrivers = driversState.value,
                                    storageVolumes = volumesState.value,
                                    gameFolderUris = gameFoldersState.value,
                                    cacheSizeBytes = cacheBytesState.longValue,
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
                                    onAddGameFolderClick = { pickGameFolderLauncher.launch(null) },
                                    onRemoveGameFolderClick = { folderUri -> removeGameFolder(folderUri) },
                                    onClearCacheClick = {
                                        val freed = StorageManager.clearCaches(this@MainActivity, settingsState.value.dataStorageVolumeId)
                                        statusBannerState.value = "Cleared ${StorageManager.formatBytes(freed)} of build & shader cache."
                                        refreshStorageAndDrivers()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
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
        if (savedFiles.isEmpty() && savedFolders.isEmpty()) return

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
                gamesState.value = entries.values.toList()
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
                    val merged = (gamesState.value.filterNot { it.filePath == inspected.filePath }) + inspected
                    gamesState.value = merged
                    selectedGameState.value = inspected
                    statusBannerState.value = "Loaded ${inspected.titleName} (${inspected.titleId}) — ready to build!"
                    val stored = prefs.getStringSet("wua_uris", emptySet())?.toMutableSet() ?: mutableSetOf()
                    stored.add(uri.toString())
                    prefs.edit().putStringSet("wua_uris", stored).apply()
                } else {
                    statusBannerState.value = "Could not open $name as a valid .wua archive. Tap Logs to share details."
                }
            }
        }
    }

    private fun triggerBuild(game: WuaGameEntry) {
        if (isBuildingState.value) return
        isBuildingState.value = true
        lifecycleScope.launch(Dispatchers.IO) {
            val uri = Uri.parse(game.filePath)
            val result = UNativeBridge.buildGameUri(contentResolver, uri, game.titleName)
            val diag = LogShareHelper.buildCompleteReport(this@MainActivity)
            withContext(Dispatchers.Main) {
                isBuildingState.value = false
                lastBuildResultState.value = result
                diagnosticsState.value = diag
                if (result.success) {
                    gamesState.value = gamesState.value.map {
                        if (it.filePath == game.filePath) it.copy(isBuilt = true) else it
                    }
                }
            }
        }
    }

    private fun shareCurrentLogs() {
        val tag = selectedGameState.value?.titleId ?: "session"
        LogShareHelper.shareDiagnosticsLog(this, titleTag = tag)
    }

    private fun loadSavedSettings() {
        val themeId = prefs.getInt("theme_mode", AppThemeMode.DARK.id)
        val screenVal = prefs.getInt("screen_mode", ScreenMode.TV_ONLY.nativeValue)
        val overlayId = prefs.getInt("overlay_mode", OverlayVisibilityMode.AUTO_HIDE_ON_CONTROLLER.id)

        settingsState.value = UNativeSettings(
            themeMode = AppThemeMode.entries.firstOrNull { it.id == themeId } ?: AppThemeMode.DARK,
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
