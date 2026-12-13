package org.unative.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.unative.app.BuildConfig
import org.unative.app.gpu.InstalledGpuDriver
import org.unative.app.model.AppThemeMode
import org.unative.app.model.OverlayVisibilityMode
import org.unative.app.model.ScreenMode
import org.unative.app.model.UNativeSettings
import org.unative.app.storage.StorageManager
import org.unative.app.storage.StorageVolumeOption
import org.unative.app.ui.components.ConsoleGlassCard
import org.unative.app.ui.components.ConsolePrimaryButton
import org.unative.app.ui.components.ConsoleSecondaryButton
import org.unative.app.ui.components.ConsoleStatusPill
import org.unative.app.ui.components.ConsoleToggleSwitch
import org.unative.app.ui.components.FloatingSheetHeader
import org.unative.app.ui.components.ThemePreviewCard
import org.unative.app.ui.components.consoleFocusable
import org.unative.app.ui.state.AppUpdateInfo
import org.unative.app.ui.state.FrameGenMode
import org.unative.app.ui.state.GpuDriverDownloader
import org.unative.app.ui.state.RemoteDriverRelease
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeAccentGreen
import org.unative.app.ui.theme.UNativeCyan
import org.unative.app.ui.theme.UNativeCyanGlow
import org.unative.app.ui.theme.UNativeViolet

private enum class SettingsCategory(
    val label: String,
    val icon: ImageVector,
    val accent: Color
) {
    STORAGE("Storage & Folders", Icons.Rounded.SdStorage, UNativeCyan),
    GRAPHICS("Graphics & Drivers", Icons.Rounded.Memory, UNativeAccentGreen),
    CONTROLS("Controls & Input", Icons.Rounded.SportsEsports, UNativeViolet),
    APPEARANCE("Appearance & Setup", Icons.Rounded.Palette, UNativeCyanGlow)
}

@Composable
fun SettingsScreen(
    settings: UNativeSettings,
    installedDrivers: List<InstalledGpuDriver>,
    storageVolumes: List<StorageVolumeOption>,
    sameBuildsAndSaves: Boolean = true,
    buildsLocationDisplay: String = "",
    savesLocationDisplay: String = "",
    hasCustomStorageFolders: Boolean = false,
    gameFolderUris: List<String>,
    cacheSizeBytes: Long,
    controllerConnected: Boolean = false,
    controllerName: String? = null,
    showControllerHints: Boolean = false,
    globalFrameGen: FrameGenMode = FrameGenMode.OFF,
    globalAsyncShaders: Boolean = true,
    onShowControllerHintsChanged: (Boolean) -> Unit = {},
    onGlobalFrameGenChanged: (FrameGenMode) -> Unit = {},
    onGlobalAsyncShadersChanged: (Boolean) -> Unit = {},
    onSameBuildsAndSavesChanged: (Boolean) -> Unit = {},
    onPickBuildsFolderClick: () -> Unit = {},
    onPickSavesFolderClick: () -> Unit = {},
    onResetCustomStorageFoldersClick: () -> Unit = {},
    onOpenDriverDownloaderClick: () -> Unit = {},
    onSettingsChanged: (UNativeSettings) -> Unit,
    onInstallDriverZipClick: () -> Unit,
    onDeleteDriverClick: (InstalledGpuDriver) -> Unit,
    onAddGameFolderClick: () -> Unit,
    onRemoveGameFolderClick: (String) -> Unit,
    onClearCacheClick: () -> Unit,
    onRescanFoldersClick: () -> Unit = {},
    onRerunSetupClick: () -> Unit = {},
    onShareLogsClick: () -> Unit = {},
    availableUpdate: AppUpdateInfo? = null,
    isCheckingUpdate: Boolean = false,
    onCheckForUpdateClick: () -> Unit = {},
    onOpenUpdateSheetClick: () -> Unit = {}
) {
    val palette = LocalUNativeColors.current
    val config = LocalConfiguration.current
    val isWide = config.screenWidthDp >= 640
    var activeCategory by remember { mutableStateOf(SettingsCategory.STORAGE) }
    val initialCategoryFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        withFrameNanos {}
        runCatching { initialCategoryFocus.requestFocus() }
    }

    if (isWide) {
        // Full-Tab Landscape 2-Pane Console Settings Layout
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Left Ceramic Category Rail
            ConsoleGlassCard(
                modifier = Modifier
                    .width(214.dp)
                    .fillMaxHeight(),
                cornerRadius = 16.dp,
                contentPadding = PaddingValues(12.dp)
            ) {
                Text(
                    text = "System Settings",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                )
                Spacer(Modifier.height(4.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SettingsCategory.entries.forEachIndexed { idx, cat ->
                        val selected = activeCategory == cat
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (idx == 0) Modifier.focusRequester(initialCategoryFocus) else Modifier)
                                .consoleFocusable(
                                    cornerRadius = 12.dp,
                                    scaleOnFocus = 1.02f,
                                    isSelected = selected,
                                    onClick = { activeCategory = cat }
                                )
                                .background(
                                    if (selected) cat.accent.copy(alpha = if (palette.isDark) 0.20f else 0.12f)
                                    else Color.Transparent,
                                    RoundedCornerShape(12.dp)
                                )
                                .border(
                                    width = if (selected) 1.dp else 0.dp,
                                    color = if (selected) cat.accent.copy(alpha = 0.55f) else Color.Transparent,
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = cat.icon,
                                contentDescription = null,
                                tint = if (selected) cat.accent else palette.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = cat.label,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) palette.textPrimary else palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                HorizontalDivider(color = palette.divider)
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "U Native v${BuildConfig.VERSION_NAME}",
                    fontSize = 11.sp,
                    color = palette.textMuted,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }

            // Right Category Detail Content
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SettingsCategoryBody(
                    category = activeCategory,
                    settings = settings,
                    installedDrivers = installedDrivers,
                    storageVolumes = storageVolumes,
                    sameBuildsAndSaves = sameBuildsAndSaves,
                    buildsLocationDisplay = buildsLocationDisplay,
                    savesLocationDisplay = savesLocationDisplay,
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
                    onSettingsChanged = onSettingsChanged,
                    onInstallDriverZipClick = onInstallDriverZipClick,
                    onOpenDriverDownloaderClick = onOpenDriverDownloaderClick,
                    onDeleteDriverClick = onDeleteDriverClick,
                    onAddGameFolderClick = onAddGameFolderClick,
                    onRemoveGameFolderClick = onRemoveGameFolderClick,
                    onClearCacheClick = onClearCacheClick,
                    onRescanFoldersClick = onRescanFoldersClick,
                    onRerunSetupClick = onRerunSetupClick,
                    onShareLogsClick = onShareLogsClick,
                    availableUpdate = availableUpdate,
                    isCheckingUpdate = isCheckingUpdate,
                    onCheckForUpdateClick = onCheckForUpdateClick,
                    onOpenUpdateSheetClick = onOpenUpdateSheetClick
                )
                Spacer(Modifier.height(12.dp))
            }
        }
    } else {
        // Portrait Full-Tab Layout: Category Strip + Scrollable Cards
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SettingsCategory.entries.forEachIndexed { idx, cat ->
                    ConsoleSecondaryButton(
                        text = cat.label,
                        selected = activeCategory == cat,
                        onClick = { activeCategory = cat },
                        modifier = if (idx == 0) Modifier.focusRequester(initialCategoryFocus) else Modifier,
                        leadingIcon = {
                            Icon(cat.icon, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SettingsCategoryBody(
                    category = activeCategory,
                    settings = settings,
                    installedDrivers = installedDrivers,
                    storageVolumes = storageVolumes,
                    sameBuildsAndSaves = sameBuildsAndSaves,
                    buildsLocationDisplay = buildsLocationDisplay,
                    savesLocationDisplay = savesLocationDisplay,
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
                    onSettingsChanged = onSettingsChanged,
                    onInstallDriverZipClick = onInstallDriverZipClick,
                    onOpenDriverDownloaderClick = onOpenDriverDownloaderClick,
                    onDeleteDriverClick = onDeleteDriverClick,
                    onAddGameFolderClick = onAddGameFolderClick,
                    onRemoveGameFolderClick = onRemoveGameFolderClick,
                    onClearCacheClick = onClearCacheClick,
                    onRescanFoldersClick = onRescanFoldersClick,
                    onRerunSetupClick = onRerunSetupClick,
                    onShareLogsClick = onShareLogsClick,
                    availableUpdate = availableUpdate,
                    isCheckingUpdate = isCheckingUpdate,
                    onCheckForUpdateClick = onCheckForUpdateClick,
                    onOpenUpdateSheetClick = onOpenUpdateSheetClick
                )
                Spacer(Modifier.height(14.dp))
            }
        }
    }
}

@Composable
internal fun DriverDownloaderSheetContent(
    onDriverInstalled: (InstalledGpuDriver) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalUNativeColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val sources = remember { GpuDriverDownloader.defaultSources }
    var selectedSourceIdx by remember { mutableIntStateOf(0) }
    var releases by remember { mutableStateOf<List<RemoteDriverRelease>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var downloadingAsset by remember { mutableStateOf<String?>(null) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    val firstSourceFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        withFrameNanos {}
        runCatching { firstSourceFocus.requestFocus() }
    }

    fun loadSource(idx: Int) {
        selectedSourceIdx = idx
        isLoading = true
        errorMessage = null
        scope.launch {
            val res = GpuDriverDownloader.fetchReleases(sources[idx])
            isLoading = false
            res.onSuccess { list ->
                releases = list
                if (list.isEmpty()) errorMessage = "No .zip driver packages found in this repository."
            }.onFailure { err ->
                releases = emptyList()
                errorMessage = err.message ?: "Unable to fetch releases. Check internet connection."
            }
        }
    }

    LaunchedEffect(Unit) {
        loadSource(0)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        FloatingSheetHeader(
            title = "Download GPU Drivers",
            subtitle = "Open-source Adreno Mesa Turnip releases",
            onClose = { if (downloadingAsset == null) onDismiss() }
        )
        HorizontalDivider(color = palette.divider)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 12.dp)
        ) {
            // Source repository tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                sources.forEachIndexed { idx, src ->
                    ConsoleSecondaryButton(
                        text = src.label,
                        selected = selectedSourceIdx == idx,
                        enabled = downloadingAsset == null,
                        onClick = { loadSource(idx) },
                        modifier = if (idx == 0) Modifier.focusRequester(firstSourceFocus) else Modifier
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = palette.divider)
            Spacer(Modifier.height(10.dp))

            if (downloadingAsset != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Downloading ${downloadingAsset.orEmpty()}",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    LinearProgressIndicator(
                        progress = { downloadProgress },
                        color = palette.accentPrimary,
                        trackColor = palette.glassCardSubtle,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp))
                    )
                    Text(
                        text = "${(downloadProgress * 100).toInt()}%",
                        fontSize = 12.sp,
                        color = palette.textSecondary
                    )
                }
            } else if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            color = palette.accentPrimary,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(28.dp)
                        )
                        Text("Loading releases from GitHub...", fontSize = 12.5.sp, color = palette.textSecondary)
                    }
                }
            } else if (errorMessage != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = errorMessage.orEmpty(),
                        fontSize = 12.5.sp,
                        color = palette.accentDanger
                    )
                    ConsoleSecondaryButton(
                        text = "Retry",
                        onClick = { loadSource(selectedSourceIdx) },
                        leadingIcon = { Icon(Icons.Rounded.Refresh, null, Modifier.size(15.dp)) }
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    releases.forEach { rel ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.glassCardSubtle)
                                .border(1.dp, palette.glassBorder, RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                Text(
                                    text = rel.releaseName,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = listOf(
                                        rel.assetName,
                                        rel.publishedDate,
                                        if (rel.sizeBytes > 0L) StorageManager.formatBytes(rel.sizeBytes) else ""
                                    ).filter { it.isNotBlank() }.joinToString(" • "),
                                    fontSize = 11.sp,
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            ConsolePrimaryButton(
                                text = "Get",
                                onClick = {
                                    downloadingAsset = rel.assetName
                                    downloadProgress = 0.02f
                                    errorMessage = null
                                    scope.launch {
                                        val res = GpuDriverDownloader.downloadAndInstall(
                                            context = context,
                                            release = rel,
                                            onProgress = { p -> downloadProgress = p }
                                        )
                                        downloadingAsset = null
                                        res.onSuccess { installed ->
                                            onDriverInstalled(installed)
                                        }.onFailure { err ->
                                            errorMessage = err.message ?: "Failed to install downloaded driver."
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCategoryBody(
    category: SettingsCategory,
    settings: UNativeSettings,
    installedDrivers: List<InstalledGpuDriver>,
    storageVolumes: List<StorageVolumeOption>,
    sameBuildsAndSaves: Boolean,
    buildsLocationDisplay: String,
    savesLocationDisplay: String,
    hasCustomStorageFolders: Boolean,
    gameFolderUris: List<String>,
    cacheSizeBytes: Long,
    controllerConnected: Boolean,
    controllerName: String?,
    showControllerHints: Boolean,
    globalFrameGen: FrameGenMode,
    globalAsyncShaders: Boolean,
    onShowControllerHintsChanged: (Boolean) -> Unit,
    onGlobalFrameGenChanged: (FrameGenMode) -> Unit,
    onGlobalAsyncShadersChanged: (Boolean) -> Unit,
    onSameBuildsAndSavesChanged: (Boolean) -> Unit,
    onPickBuildsFolderClick: () -> Unit,
    onPickSavesFolderClick: () -> Unit,
    onResetCustomStorageFoldersClick: () -> Unit,
    onSettingsChanged: (UNativeSettings) -> Unit,
    onInstallDriverZipClick: () -> Unit,
    onOpenDriverDownloaderClick: () -> Unit,
    onDeleteDriverClick: (InstalledGpuDriver) -> Unit,
    onAddGameFolderClick: () -> Unit,
    onRemoveGameFolderClick: (String) -> Unit,
    onClearCacheClick: () -> Unit,
    onRescanFoldersClick: () -> Unit,
    onRerunSetupClick: () -> Unit,
    onShareLogsClick: () -> Unit,
    availableUpdate: AppUpdateInfo?,
    isCheckingUpdate: Boolean,
    onCheckForUpdateClick: () -> Unit,
    onOpenUpdateSheetClick: () -> Unit
) {
    val palette = LocalUNativeColors.current

    when (category) {
        SettingsCategory.STORAGE -> {
            // Game Folders Card
            ConsoleGlassCard(cornerRadius = 22.dp, contentPadding = PaddingValues(18.dp)) {
                Text("Game Folders (.wua)", fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                Spacer(Modifier.height(3.dp))
                Text(
                    "Zero-copy folders scanned for your Wii U archives.",
                    fontSize = 12.sp,
                    color = palette.textSecondary
                )
                Spacer(Modifier.height(11.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ConsolePrimaryButton(
                        text = "Select Folder",
                        onClick = onAddGameFolderClick,
                        leadingIcon = { Icon(Icons.Rounded.FolderOpen, null, Modifier.size(16.dp)) }
                    )
                    ConsoleSecondaryButton(
                        text = "Rescan",
                        onClick = onRescanFoldersClick,
                        leadingIcon = { Icon(Icons.Rounded.Refresh, null, Modifier.size(15.dp)) }
                    )
                }

                Spacer(Modifier.height(12.dp))

                if (gameFolderUris.isEmpty()) {
                    Text(
                        "No folders linked yet. Tap \"Select Folder\" to point U Native at your .wua directory on SD card or internal storage.",
                        fontSize = 12.5.sp,
                        color = palette.textSecondary
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        gameFolderUris.forEach { uri ->
                            val clean = uri.substringAfterLast("%3A").replace("%2F", "/").ifBlank { uri }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(palette.glassCardSubtle)
                                    .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.FolderOpen, null, tint = palette.accentPrimary, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = clean,
                                    fontSize = 12.5.sp,
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Box(
                                    modifier = Modifier
                                        .consoleFocusable(cornerRadius = 10.dp, onClick = { onRemoveGameFolderClick(uri) })
                                        .padding(6.dp)
                                ) {
                                    Icon(Icons.Rounded.Delete, "Remove Folder", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }

            // Build & Data Storage Location Card
            ConsoleGlassCard(cornerRadius = 16.dp, contentPadding = PaddingValues(18.dp)) {
                Text("Builds & Saves Folders", fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Choose one shared folder or separate folders for Builds and Saves. Every game is saved in a subfolder named after the game.",
                    fontSize = 12.sp,
                    color = palette.textSecondary
                )
                Spacer(Modifier.height(10.dp))

                ConsoleToggleRow(
                    title = "Use Same Folder for Builds & Saves",
                    subtitle = if (sameBuildsAndSaves) "Creates Builds/<Game Name> and Saves/<Game Name> together" else "Choose independent Builds and Saves folders below",
                    checked = sameBuildsAndSaves,
                    onCheckedChange = onSameBuildsAndSavesChanged
                )

                Spacer(Modifier.height(8.dp))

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
                        text = if (sameBuildsAndSaves) {
                            "Folder: ${buildsLocationDisplay.ifBlank { "Default App Storage" }}"
                        } else {
                            "Builds: ${buildsLocationDisplay.ifBlank { "Default App Storage" }}\nSaves: ${savesLocationDisplay.ifBlank { "Default App Storage" }}"
                        },
                        fontSize = 11.5.sp,
                        color = palette.textPrimary,
                        lineHeight = 17.sp
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (sameBuildsAndSaves) {
                            ConsolePrimaryButton(
                                text = "Choose Folder",
                                onClick = onPickBuildsFolderClick,
                                leadingIcon = { Icon(Icons.Rounded.FolderOpen, null, Modifier.size(16.dp)) }
                            )
                        } else {
                            ConsolePrimaryButton(
                                text = "Choose Builds Folder",
                                onClick = onPickBuildsFolderClick,
                                leadingIcon = { Icon(Icons.Rounded.FolderOpen, null, Modifier.size(15.dp)) }
                            )
                            ConsoleSecondaryButton(
                                text = "Choose Saves Folder",
                                onClick = onPickSavesFolderClick,
                                leadingIcon = { Icon(Icons.Rounded.FolderOpen, null, Modifier.size(15.dp)) }
                            )
                        }
                        if (hasCustomStorageFolders) {
                            ConsoleSecondaryButton(
                                text = "Use Default",
                                onClick = onResetCustomStorageFoldersClick
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    storageVolumes.forEach { vol ->
                        val isSelected = settings.dataStorageVolumeId == vol.id ||
                            (settings.dataStorageVolumeId.isBlank() && vol.isRemovableSdCard) ||
                            (settings.dataStorageVolumeId.isBlank() && storageVolumes.size == 1)
                        SelectableOptionRow(
                            title = vol.label,
                            subtitle = "${StorageManager.formatBytes(vol.freeBytes)} free • ${vol.rootPath}",
                            selected = isSelected,
                            onClick = { onSettingsChanged(settings.copy(dataStorageVolumeId = vol.id)) }
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = palette.divider)
                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Build & Shader Cache", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                        Text("Currently using ${StorageManager.formatBytes(cacheSizeBytes)}", fontSize = 11.5.sp, color = palette.textSecondary)
                    }
                    ConsoleSecondaryButton(
                        text = "Clear Cache",
                        onClick = onClearCacheClick,
                        leadingIcon = { Icon(Icons.Rounded.DeleteSweep, null, Modifier.size(16.dp)) }
                    )
                }
            }
        }

        SettingsCategory.GRAPHICS -> {
            // Vulkan GX2 Renderer & Display Mode
            ConsoleGlassCard(cornerRadius = 22.dp, contentPadding = PaddingValues(18.dp)) {
                Text("Vulkan GX2 Renderer", fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                Spacer(Modifier.height(10.dp))

                ConsoleSliderRow(
                    label = "Internal Resolution Scale",
                    valueText = "${"%.2f".format(settings.resolutionScale)}x",
                    value = settings.resolutionScale,
                    valueRange = 0.75f..2.5f,
                    step = 0.25f,
                    steps = 6,
                    onValueChange = { onSettingsChanged(settings.copy(resolutionScale = it)) }
                )

                Spacer(Modifier.height(8.dp))
                ConsoleToggleRow(
                    title = "V-Sync Frame Pacing",
                    subtitle = "Synchronizes Vulkan swapchain to eliminate tearing",
                    checked = settings.vsyncEnabled,
                    onCheckedChange = { onSettingsChanged(settings.copy(vsyncEnabled = it)) }
                )
                ConsoleToggleRow(
                    title = "Async Shader Compilation",
                    subtitle = "Compiles Vulkan pipelines asynchronously to reduce gameplay stutter",
                    checked = globalAsyncShaders,
                    onCheckedChange = onGlobalAsyncShadersChanged
                )
                ConsoleToggleRow(
                    title = "In-Game Performance HUD",
                    subtitle = "Displays a compact Vulkan status & session timer badge",
                    checked = settings.showPerfHud,
                    onCheckedChange = { onSettingsChanged(settings.copy(showPerfHud = it)) }
                )

                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = palette.divider)
                Spacer(Modifier.height(12.dp))

                Text("Frame Generation (Global Default)", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "${globalFrameGen.description} (overridable per game)",
                    fontSize = 11.5.sp,
                    color = palette.textSecondary
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FrameGenMode.entries.forEach { mode ->
                        ConsoleSecondaryButton(
                            text = mode.shortLabel,
                            selected = globalFrameGen == mode,
                            onClick = { onGlobalFrameGenChanged(mode) }
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = palette.divider)
                Spacer(Modifier.height(12.dp))

                Text("Display & Dual-Screen Mode", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ScreenMode.entries.forEach { mode ->
                        SelectableOptionRow(
                            title = mode.label,
                            subtitle = when (mode) {
                                ScreenMode.TV_ONLY -> "Primary 16:9 TV output on main display"
                                ScreenMode.GAMEPAD_ONLY -> "Dedicated DRC GamePad viewport"
                                ScreenMode.PIP -> "TV display with GamePad overlay inset"
                                ScreenMode.DUAL_SCREEN -> "Outputs GamePad display to attached secondary screen"
                            },
                            selected = settings.screenMode == mode,
                            onClick = { onSettingsChanged(settings.copy(screenMode = mode)) }
                        )
                    }
                }
            }

            // Custom GPU Drivers Card
            ConsoleGlassCard(cornerRadius = 22.dp, contentPadding = PaddingValues(18.dp)) {
                Text("Custom GPU Driver (Mesa Turnip)", fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                Spacer(Modifier.height(3.dp))
                Text(
                    "Download Turnip drivers directly or install a local .zip package.",
                    fontSize = 12.sp,
                    color = palette.textSecondary
                )
                Spacer(Modifier.height(11.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ConsolePrimaryButton(
                        text = "Download Drivers",
                        onClick = onOpenDriverDownloaderClick,
                        leadingIcon = { Icon(Icons.Rounded.CloudDownload, null, Modifier.size(16.dp)) }
                    )
                    ConsoleSecondaryButton(
                        text = "Install .zip",
                        onClick = onInstallDriverZipClick,
                        leadingIcon = { Icon(Icons.Rounded.Add, null, Modifier.size(15.dp)) }
                    )
                }

                Spacer(Modifier.height(12.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SelectableOptionRow(
                        title = "System Vulkan Driver (Default)",
                        subtitle = "Built-in device GPU driver — reliable fallback",
                        selected = settings.selectedDriverFolder.isBlank(),
                        onClick = { onSettingsChanged(settings.copy(selectedDriverFolder = "")) }
                    )

                    installedDrivers.forEach { drv ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SelectableOptionRow(
                                title = drv.label,
                                subtitle = listOf(drv.vendor, drv.libraryName, drv.description)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" • "),
                                selected = settings.selectedDriverFolder == drv.folderName,
                                onClick = { onSettingsChanged(settings.copy(selectedDriverFolder = drv.folderName)) },
                                modifier = Modifier.weight(1f)
                            )
                            Box(
                                modifier = Modifier
                                    .consoleFocusable(cornerRadius = 12.dp, onClick = { onDeleteDriverClick(drv) })
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(palette.glassCardSubtle)
                                    .border(1.dp, palette.glassBorder, RoundedCornerShape(12.dp))
                                    .padding(10.dp)
                            ) {
                                Icon(Icons.Rounded.Delete, "Delete Driver", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                ConsoleToggleRow(
                    title = "Adreno BCn Texture Patch",
                    subtitle = "Hardware BC1–BC7 texture decode acceleration on Adreno GPUs",
                    checked = settings.patchBcnTextures,
                    onCheckedChange = { onSettingsChanged(settings.copy(patchBcnTextures = it)) }
                )
            }
        }

        SettingsCategory.CONTROLS -> {
            // Live Controller Status Card (clean console row, zero AI tinted icon box)
            ConsoleGlassCard(cornerRadius = 16.dp, contentPadding = PaddingValues(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f).padding(end = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Rounded.SportsEsports,
                            contentDescription = null,
                            tint = if (controllerConnected) UNativeAccentGreen else palette.textSecondary,
                            modifier = Modifier.size(21.dp)
                        )
                        Column {
                            Text(
                                text = if (controllerConnected) (controllerName ?: "Controller Connected") else "No Hardware Controller Detected",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary
                            )
                            Text(
                                text = if (controllerConnected) {
                                    "D-Pad, Sticks, A/B, and L1/R1 navigate all menus automatically"
                                } else {
                                    "Connect Bluetooth, USB-C, or built-in handheld controls anytime"
                                },
                                fontSize = 11.5.sp,
                                color = palette.textSecondary
                            )
                        }
                    }
                    ConsoleStatusPill(
                        text = if (controllerConnected) "Active" else "Touch",
                        accentColor = if (controllerConnected) UNativeAccentGreen else palette.textSecondary
                    )
                }
            }

            // On-Screen Touch & Gamepad Configuration
            ConsoleGlassCard(cornerRadius = 22.dp, contentPadding = PaddingValues(18.dp)) {
                Text("On-Screen Touch Overlay", fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OverlayVisibilityMode.entries.forEach { om ->
                        SelectableOptionRow(
                            title = om.label,
                            subtitle = when (om) {
                                OverlayVisibilityMode.AUTO_HIDE_ON_CONTROLLER -> "Hides touch buttons whenever a physical controller is active"
                                OverlayVisibilityMode.ALWAYS_SHOW -> "Keeps touch controls visible even with a gamepad"
                                OverlayVisibilityMode.ALWAYS_HIDE -> "Clean unobstructed screen at all times"
                            },
                            selected = settings.overlayMode == om,
                            onClick = { onSettingsChanged(settings.copy(overlayMode = om)) }
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                ConsoleSliderRow(
                    label = "Touch Overlay Opacity",
                    valueText = "${(settings.overlayOpacity * 100).toInt()}%",
                    value = settings.overlayOpacity,
                    valueRange = 0.25f..1.0f,
                    step = 0.05f,
                    onValueChange = { onSettingsChanged(settings.copy(overlayOpacity = it)) }
                )
                ConsoleSliderRow(
                    label = "Touch Overlay Scale",
                    valueText = "${(settings.overlayScale * 100).toInt()}%",
                    value = settings.overlayScale,
                    valueRange = 0.75f..1.35f,
                    step = 0.05f,
                    onValueChange = { onSettingsChanged(settings.copy(overlayScale = it)) }
                )
                ConsoleSliderRow(
                    label = "Analog Stick Deadzone",
                    valueText = "${(settings.stickDeadzone * 100).toInt()}%",
                    value = settings.stickDeadzone,
                    valueRange = 0.0f..0.35f,
                    step = 0.02f,
                    onValueChange = { onSettingsChanged(settings.copy(stickDeadzone = it)) }
                )

                Spacer(Modifier.height(8.dp))
                ConsoleToggleRow(
                    title = "Nintendo Face Button Layout (A/B & X/Y)",
                    subtitle = "Matches Wii U physical positions on Xbox & Android gamepads",
                    checked = settings.swapNintendoFaceButtons,
                    onCheckedChange = { onSettingsChanged(settings.copy(swapNintendoFaceButtons = it)) }
                )
                ConsoleToggleRow(
                    title = "Touch Control Haptic Feedback",
                    subtitle = "Tactile vibration when tapping on-screen buttons",
                    checked = settings.hapticFeedback,
                    onCheckedChange = { onSettingsChanged(settings.copy(hapticFeedback = it)) }
                )
                ConsoleToggleRow(
                    title = "Device Gyroscope Motion",
                    subtitle = "Forwards phone/handheld IMU directly to GamePad motion",
                    checked = settings.gyroEnabled,
                    onCheckedChange = { onSettingsChanged(settings.copy(gyroEnabled = it)) }
                )
            }
        }

        SettingsCategory.APPEARANCE -> {
            // Theme Preview Card Picker
            ConsoleGlassCard(cornerRadius = 22.dp, contentPadding = PaddingValues(18.dp)) {
                Text("Theme & Visual Atmosphere", fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Choose between bright pearlescent glass or sleek midnight horizon.",
                    fontSize = 12.sp,
                    color = palette.textSecondary
                )
                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ThemePreviewCard(
                        mode = AppThemeMode.LIGHT,
                        title = "Light",
                        subtitle = "Classic Pearl",
                        selected = settings.themeMode == AppThemeMode.LIGHT,
                        onClick = { onSettingsChanged(settings.copy(themeMode = AppThemeMode.LIGHT)) },
                        modifier = Modifier.weight(1f)
                    )
                    ThemePreviewCard(
                        mode = AppThemeMode.DARK,
                        title = "Dark",
                        subtitle = "Midnight Slate",
                        selected = settings.themeMode == AppThemeMode.DARK,
                        onClick = { onSettingsChanged(settings.copy(themeMode = AppThemeMode.DARK)) },
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(Modifier.height(10.dp))

                ConsoleSecondaryButton(
                    text = "Match System Theme",
                    selected = settings.themeMode == AppThemeMode.SYSTEM,
                    onClick = { onSettingsChanged(settings.copy(themeMode = AppThemeMode.SYSTEM)) }
                )

                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = palette.divider)
                Spacer(Modifier.height(8.dp))

                ConsoleToggleRow(
                    title = "Show Controller Hints",
                    subtitle = "Display on-screen button prompt strips when a gamepad is connected",
                    checked = showControllerHints,
                    onCheckedChange = onShowControllerHintsChanged
                )
            }

            // Setup Assistant & Diagnostics Card
            ConsoleGlassCard(cornerRadius = 22.dp, contentPadding = PaddingValues(18.dp)) {
                Text("Setup Assistant & Diagnostics", fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Re-open the guided onboarding flow anytime or export full runtime diagnostics.",
                    fontSize = 12.sp,
                    color = palette.textSecondary
                )
                Spacer(Modifier.height(12.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ConsolePrimaryButton(
                        text = "Run Setup Assistant",
                        onClick = onRerunSetupClick,
                        leadingIcon = { Icon(Icons.Rounded.Replay, null, Modifier.size(16.dp)) }
                    )
                    ConsoleSecondaryButton(
                        text = "Share Diagnostics",
                        onClick = onShareLogsClick,
                        leadingIcon = { Icon(Icons.Rounded.Share, null, Modifier.size(16.dp)) }
                    )
                }

                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = palette.divider)
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Rounded.SystemUpdateAlt, null, tint = if (availableUpdate != null) UNativeAccentGreen else palette.accentPrimary, modifier = Modifier.size(16.dp))
                            Text(
                                text = if (availableUpdate != null) "Update Available: ${availableUpdate.displayVersion}" else "Software Update",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = when {
                                isCheckingUpdate -> "Checking GitHub Releases..."
                                availableUpdate != null -> "Installed: v${BuildConfig.VERSION_NAME} • Tap View Update to install"
                                else -> "Installed: v${BuildConfig.VERSION_NAME} • Up to date"
                            },
                            fontSize = 11.5.sp,
                            color = palette.textSecondary
                        )
                    }
                    if (availableUpdate != null) {
                        ConsolePrimaryButton(
                            text = "View Update",
                            onClick = onOpenUpdateSheetClick,
                            leadingIcon = { Icon(Icons.Rounded.SystemUpdateAlt, null, Modifier.size(15.dp)) }
                        )
                    } else {
                        ConsoleSecondaryButton(
                            text = if (isCheckingUpdate) "Checking..." else "Check for Updates",
                            onClick = onCheckForUpdateClick,
                            enabled = !isCheckingUpdate,
                            leadingIcon = { Icon(Icons.Rounded.Refresh, null, Modifier.size(15.dp)) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectableOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(15.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .consoleFocusable(
                cornerRadius = 15.dp,
                scaleOnFocus = 1.02f,
                isSelected = selected,
                onClick = onClick
            )
            .background(
                if (selected) palette.accentPrimary.copy(alpha = if (palette.isDark) 0.18f else 0.11f)
                else palette.glassCardSubtle,
                shape
            )
            .border(
                width = if (selected) 1.4.dp else 1.dp,
                color = if (selected) palette.accentPrimary.copy(alpha = 0.7f) else palette.glassBorder,
                shape = shape
            )
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .border(
                    width = 2.dp,
                    color = if (selected) palette.accentPrimary else palette.textMuted,
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Icon(
                    Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = palette.accentPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 11.sp,
                    color = palette.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ConsoleToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(15.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .consoleFocusable(
                cornerRadius = 15.dp,
                scaleOnFocus = 1.02f,
                onClick = { onCheckedChange(!checked) }
            )
            .background(palette.glassCardSubtle, shape)
            .border(1.dp, palette.glassBorder, shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
            Text(subtitle, fontSize = 11.sp, color = palette.textSecondary)
        }
        ConsoleToggleSwitch(checked = checked)
    }
}

@Composable
private fun ConsoleSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    step: Float,
    steps: Int = 0,
    onValueChange: (Float) -> Unit
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(15.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown) {
                    when (ev.key) {
                        Key.DirectionLeft -> {
                            onValueChange((value - step).coerceIn(valueRange.start, valueRange.endInclusive))
                            true
                        }
                        Key.DirectionRight -> {
                            onValueChange((value + step).coerceIn(valueRange.start, valueRange.endInclusive))
                            true
                        }
                        else -> false
                    }
                } else false
            }
            .consoleFocusable(cornerRadius = 15.dp, scaleOnFocus = 1.015f)
            .background(palette.glassCardSubtle, shape)
            .border(1.dp, palette.glassBorder, shape)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
            ConsoleStatusPill(valueText, palette.accentPrimary)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = palette.accentPrimary,
                activeTrackColor = palette.accentPrimary
            )
        )
    }
}
