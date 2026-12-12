package org.unative.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.unative.app.model.BuildResultInfo
import org.unative.app.model.UNativeSettings
import org.unative.app.model.WuaGameEntry
import org.unative.app.nativebridge.UNativeBridge
import org.unative.app.ui.screens.BuildScreen
import org.unative.app.ui.screens.LibraryScreen
import org.unative.app.ui.screens.SettingsScreen
import org.unative.app.ui.theme.UNativeBg
import org.unative.app.ui.theme.UNativeTheme
import java.io.File
import java.io.FileOutputStream

class MainActivity : ComponentActivity() {

    private var gamesState = mutableStateOf<List<WuaGameEntry>>(emptyList())
    private var selectedGameState = mutableStateOf<WuaGameEntry?>(null)
    private var currentTabState = mutableIntStateOf(0)
    private var isBuildingState = mutableStateOf(false)
    private var lastBuildResultState = mutableStateOf<BuildResultInfo?>(null)
    private var diagnosticsState = mutableStateOf("")
    private var settingsState = mutableStateOf(UNativeSettings())

    private val pickWuaLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            importWuaFromUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        scanLocalGamesDir()

        setContent {
            UNativeTheme {
                val tab by currentTabState
                Scaffold(
                    containerColor = UNativeBg,
                    bottomBar = {
                        NavigationBar {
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
                                onClick = { currentTabState.intValue = 2 },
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
                                onImportWuaClick = { pickWuaLauncher.launch(arrayOf("*/*")) },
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
                                    diagnosticsState.value = UNativeBridge.nativeGetDiagnosticsReport()
                                }
                            )
                            2 -> SettingsScreen(
                                settings = settingsState.value,
                                onSettingsChanged = { settingsState.value = it }
                            )
                        }
                    }
                }
            }
        }
    }

    private fun localGamesDir(): File = File(filesDir, "wua_games").apply { mkdirs() }

    private fun scanLocalGamesDir() {
        lifecycleScope.launch(Dispatchers.IO) {
            val files = localGamesDir().listFiles { f -> f.extension.equals("wua", ignoreCase = true) }
                ?: emptyArray()
            val inspected = files.mapNotNull { UNativeBridge.inspectWua(it.absolutePath) }
            withContext(Dispatchers.Main) {
                gamesState.value = inspected
            }
        }
    }

    private fun importWuaFromUri(uri: Uri) {
        lifecycleScope.launch(Dispatchers.IO) {
            val fileName = "game_${System.currentTimeMillis()}.wua"
            val dst = File(localGamesDir(), fileName)
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dst).use { output ->
                    input.copyTo(output)
                }
            }
            val inspected = UNativeBridge.inspectWua(dst.absolutePath)
            withContext(Dispatchers.Main) {
                if (inspected != null) {
                    gamesState.value = gamesState.value + inspected
                    selectedGameState.value = inspected
                } else {
                    dst.delete()
                }
            }
        }
    }

    private fun triggerBuild(game: WuaGameEntry) {
        if (isBuildingState.value) return
        isBuildingState.value = true
        lifecycleScope.launch(Dispatchers.IO) {
            val result = UNativeBridge.buildGame(game.filePath)
            val diag = UNativeBridge.nativeGetDiagnosticsReport()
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

    private fun launchGameActivity(game: WuaGameEntry) {
        val s = settingsState.value
        val intent = Intent(this, GameActivity::class.java).apply {
            putExtra("wua_path", game.filePath)
            putExtra("title_name", game.titleName)
            putExtra("res_scale", s.resolutionScale)
            putExtra("vsync", s.vsyncEnabled)
            putExtra("screen_mode", s.screenMode.nativeValue)
            putExtra("show_touch", s.showTouchOverlay)
            putExtra("gyro", s.gyroEnabled)
            putExtra("custom_driver", s.customDriverPath)
        }
        startActivity(intent)
    }
}
