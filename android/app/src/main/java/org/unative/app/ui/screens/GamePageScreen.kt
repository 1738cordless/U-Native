package org.unative.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.unative.app.gpu.InstalledGpuDriver
import org.unative.app.model.OverlayVisibilityMode
import org.unative.app.model.ScreenMode
import org.unative.app.model.UNativeSettings
import org.unative.app.model.WuaGameEntry
import org.unative.app.storage.StorageManager
import org.unative.app.ui.components.ConsoleGlassCard
import org.unative.app.ui.components.ConsolePrimaryButton
import org.unative.app.ui.components.ConsoleSecondaryButton
import org.unative.app.ui.components.ConsoleStatusPill
import org.unative.app.ui.components.consoleFocusable
import org.unative.app.ui.state.BuildHistoryEntry
import org.unative.app.ui.state.FpsCapMode
import org.unative.app.ui.state.FrameGenMode
import org.unative.app.ui.state.PerGameProfile
import org.unative.app.ui.state.PerGameProfileStore
import org.unative.app.ui.state.PlaytimeStats
import org.unative.app.ui.state.PlaytimeStore
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeAccentGreen
import org.unative.app.ui.theme.UNativeAmber
import org.unative.app.ui.theme.UNativeCyan
import org.unative.app.ui.theme.UNativeViolet
import kotlin.math.abs

private enum class GamePageTab(
    val label: String,
    val icon: ImageVector
) {
    OVERVIEW("Overview", Icons.Rounded.Info),
    SETTINGS("Per-Game Settings", Icons.Rounded.Tune),
    DRIVERS("Drivers & Storage", Icons.Rounded.Memory)
}

@Composable
fun GamePageScreen(
    game: WuaGameEntry,
    initialTabIndex: Int = 0,
    globalSettings: UNativeSettings,
    globalFrameGen: FrameGenMode,
    globalAsyncShaders: Boolean,
    profile: PerGameProfile,
    playtimeStats: PlaytimeStats?,
    latestBuildEntry: BuildHistoryEntry?,
    installedDrivers: List<InstalledGpuDriver>,
    buildLocationPath: String,
    savesLocationPath: String = "",
    isBuilding: Boolean,
    onBackClick: () -> Unit,
    onPlayClick: () -> Unit,
    onBuildClick: () -> Unit,
    onProfileChanged: (PerGameProfile) -> Unit,
    onResetProfile: () -> Unit,
    onInstallDriverZipClick: () -> Unit,
    onDriverDownloadedForGame: (InstalledGpuDriver) -> Unit,
    onChangeBuildLocationClick: () -> Unit,
    onClearGameShaderCacheClick: () -> Unit,
    onShareLogsClick: () -> Unit
) {
    val palette = LocalUNativeColors.current
    val config = LocalConfiguration.current
    val isLandscape = config.screenWidthDp >= 640

    var activeTab by remember(game.titleId, initialTabIndex) {
        mutableStateOf(
            if (game.isBuilt) {
                GamePageTab.entries.getOrElse(initialTabIndex) { GamePageTab.OVERVIEW }
            } else {
                GamePageTab.OVERVIEW
            }
        )
    }
    var showDriverDownloader by remember { mutableStateOf(false) }

    val primaryCtaFocus = remember { FocusRequester() }
    LaunchedEffect(game.titleId, game.isBuilt) {
        withFrameNanos {}
        runCatching { primaryCtaFocus.requestFocus() }
    }

    val (bannerStart, bannerEnd) = remember(game.titleId, game.icon, palette.isDark) {
        PerGameProfileStore.extractBannerAccent(game.icon, game.titleName, palette.isDark)
    }

    // Helper: modifying any per-game override automatically turns on the custom profile
    fun updateProfile(transform: (PerGameProfile) -> PerGameProfile) {
        val next = transform(profile).copy(enabled = true)
        onProfileChanged(next)
    }

    val globalDriverLabel = remember(globalSettings.selectedDriverFolder, installedDrivers) {
        if (globalSettings.selectedDriverFolder.isBlank()) {
            "System Vulkan"
        } else {
            installedDrivers.firstOrNull { it.folderName == globalSettings.selectedDriverFolder }?.label
                ?: globalSettings.selectedDriverFolder
        }
    }

    val effectiveDriverLabel = remember(profile, globalDriverLabel, installedDrivers) {
        if (!profile.enabled || profile.driverOverride == null) {
            "$globalDriverLabel (Global)"
        } else if (profile.driverOverride.isBlank()) {
            "System Vulkan"
        } else {
            installedDrivers.firstOrNull { it.folderName == profile.driverOverride }?.label
                ?: profile.driverOverride
        }
    }

    val effectiveRes = if (profile.enabled) (profile.resolutionScale ?: globalSettings.resolutionScale) else globalSettings.resolutionScale
    val effectiveFrameGen = if (profile.enabled) profile.frameGenMode else globalFrameGen
    val effectiveFpsCap = if (profile.enabled) profile.fpsCap else FpsCapMode.NATIVE
    val effectiveScreenMode = if (profile.enabled) (profile.screenMode ?: globalSettings.screenMode) else globalSettings.screenMode
    val effectiveAsyncShaders = if (profile.enabled) profile.asyncShaderCompile else globalAsyncShaders

    Column(
        modifier = Modifier
            .fillMaxSize()
            .displayCutoutPadding()
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown) {
                    when (ev.key) {
                        Key.ButtonB, Key.Escape, Key.Back -> {
                            if (showDriverDownloader) {
                                showDriverDownloader = false
                            } else {
                                onBackClick()
                            }
                            true
                        }
                        Key.ButtonL1 -> {
                            if (!game.isBuilt || showDriverDownloader) return@onPreviewKeyEvent false
                            val tabs = GamePageTab.entries
                            activeTab = tabs[(activeTab.ordinal - 1 + tabs.size) % tabs.size]
                            true
                        }
                        Key.ButtonR1 -> {
                            if (!game.isBuilt || showDriverDownloader) return@onPreviewKeyEvent false
                            val tabs = GamePageTab.entries
                            activeTab = tabs[(activeTab.ordinal + 1) % tabs.size]
                            true
                        }
                        else -> false
                    }
                } else false
            }
    ) {
        // 1. Bespoke Wii / Wii U Channel-Sheet Hero Header
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(bannerStart, bannerEnd.copy(alpha = 0.85f))
                    )
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (isLandscape) 24.dp else 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Top Bar: Back to Library + Status Badges
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ConsoleSecondaryButton(
                        text = "Library",
                        onClick = onBackClick,
                        leadingIcon = {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ConsoleStatusPill(
                            text = if (game.isBuilt) "Built" else "Needs Build",
                            accentColor = if (game.isBuilt) UNativeAccentGreen else UNativeAmber
                        )
                        if (game.isBuilt && profile.enabled) {
                            ConsoleStatusPill("Custom Profile", palette.accentPrimary)
                        }
                        if (game.hasUpdate) ConsoleStatusPill("Update", UNativeCyan)
                        if (game.hasDlc) ConsoleStatusPill("DLC", UNativeViolet)
                    }
                }

                // Hero Game Identity + Primary CTA
                if (isLandscape) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        GameHeroArtwork(game = game, sizeDp = 88)

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = game.titleName,
                                fontSize = 21.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = listOf(
                                    game.publisher.takeIf { it.isNotBlank() },
                                    game.titleId.takeIf { it.isNotBlank() },
                                    "v${game.version}"
                                ).filterNotNull().joinToString("  •  "),
                                fontSize = 12.sp,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(2.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.Schedule, null, tint = palette.accentPrimary, modifier = Modifier.size(13.dp))
                                val pt = PlaytimeStore.formatPlaytime(playtimeStats?.totalSeconds ?: 0L)
                                val last = PlaytimeStore.formatRelativeLastPlayed(playtimeStats?.lastPlayedEpochMs ?: 0L)
                                Text(
                                    text = "$pt  •  $last",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = palette.textSecondary
                                )
                            }
                        }

                        // Primary Action Cluster
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (game.isBuilt) {
                                ConsolePrimaryButton(
                                    text = if (isBuilding) "Loading..." else "Play Game",
                                    enabled = !isBuilding,
                                    accentStart = UNativeAccentGreen,
                                    accentEnd = UNativeAccentGreen,
                                    onClick = onPlayClick,
                                    modifier = Modifier.focusRequester(primaryCtaFocus),
                                    leadingIcon = { Icon(Icons.Rounded.PlayArrow, null, Modifier.size(19.dp)) }
                                )
                                ConsoleSecondaryButton(
                                    text = "Rebuild",
                                    enabled = !isBuilding,
                                    onClick = onBuildClick,
                                    leadingIcon = { Icon(Icons.Rounded.Build, null, Modifier.size(15.dp)) }
                                )
                            } else {
                                ConsolePrimaryButton(
                                    text = if (isBuilding) "Building..." else "Build",
                                    enabled = !isBuilding,
                                    onClick = onBuildClick,
                                    modifier = Modifier.focusRequester(primaryCtaFocus),
                                    leadingIcon = { Icon(Icons.Rounded.Build, null, Modifier.size(17.dp)) }
                                )
                                ConsoleSecondaryButton(
                                    text = "Share Log",
                                    onClick = onShareLogsClick,
                                    leadingIcon = { Icon(Icons.Rounded.Share, null, Modifier.size(15.dp)) }
                                )
                            }
                        }
                    }
                } else {
                    // Portrait Hero Block
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            GameHeroArtwork(game = game, sizeDp = 72)
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = game.titleName,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.textPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = listOf(
                                        game.publisher.takeIf { it.isNotBlank() },
                                        game.titleId.takeIf { it.isNotBlank() },
                                        "v${game.version}"
                                    ).filterNotNull().joinToString(" • "),
                                    fontSize = 11.5.sp,
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (game.isBuilt) {
                                ConsolePrimaryButton(
                                    text = if (isBuilding) "Loading..." else "Play Game",
                                    enabled = !isBuilding,
                                    accentStart = UNativeAccentGreen,
                                    accentEnd = UNativeAccentGreen,
                                    onClick = onPlayClick,
                                    modifier = Modifier.weight(1f).focusRequester(primaryCtaFocus),
                                    leadingIcon = { Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp)) }
                                )
                                ConsoleSecondaryButton(
                                    text = "Rebuild",
                                    enabled = !isBuilding,
                                    onClick = onBuildClick,
                                    leadingIcon = { Icon(Icons.Rounded.Build, null, Modifier.size(15.dp)) }
                                )
                            } else {
                                ConsolePrimaryButton(
                                    text = if (isBuilding) "Building..." else "Build",
                                    enabled = !isBuilding,
                                    onClick = onBuildClick,
                                    modifier = Modifier.weight(1f).focusRequester(primaryCtaFocus),
                                    leadingIcon = { Icon(Icons.Rounded.Build, null, Modifier.size(17.dp)) }
                                )
                            }
                        }
                    }
                }

                // Built-Game Sub-Tabs Strip
                if (game.isBuilt) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GamePageTab.entries.forEach { tab ->
                            ConsoleSecondaryButton(
                                text = tab.label,
                                selected = activeTab == tab,
                                onClick = { activeTab = tab },
                                leadingIcon = { Icon(tab.icon, contentDescription = null, modifier = Modifier.size(15.dp)) }
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = palette.divider)

        // 2. Scrollable Page Body
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (isLandscape) 24.dp else 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!game.isBuilt) {
                // Dedicated Pre-Build Overview & Readiness View
                UnbuiltGameBody(
                    game = game,
                    buildLocationPath = buildLocationPath,
                    savesLocationPath = savesLocationPath,
                    latestBuildEntry = latestBuildEntry,
                    onChangeBuildLocationClick = onChangeBuildLocationClick
                )
            } else {
                AnimatedContent(
                    targetState = activeTab,
                    transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(100)) },
                    label = "gamePageTabFade"
                ) { tab ->
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        when (tab) {
                            GamePageTab.OVERVIEW -> BuiltOverviewBody(
                                game = game,
                                playtimeStats = playtimeStats,
                                latestBuildEntry = latestBuildEntry,
                                usingCustomProfile = profile.enabled,
                                effectiveDriverLabel = effectiveDriverLabel,
                                effectiveRes = effectiveRes,
                                effectiveFrameGen = effectiveFrameGen,
                                effectiveFpsCap = effectiveFpsCap,
                                effectiveScreenMode = effectiveScreenMode,
                                effectiveAsyncShaders = effectiveAsyncShaders,
                                onOpenSettingsTab = { activeTab = GamePageTab.SETTINGS },
                                onOpenDriversTab = { activeTab = GamePageTab.DRIVERS },
                                onShareLogsClick = onShareLogsClick
                            )

                            GamePageTab.SETTINGS -> PerGameSettingsBody(
                                profile = profile,
                                globalSettings = globalSettings,
                                globalFrameGen = globalFrameGen,
                                globalAsyncShaders = globalAsyncShaders,
                                onToggleCustomProfile = { enabled ->
                                    onProfileChanged(profile.copy(enabled = enabled))
                                },
                                onResetProfile = onResetProfile,
                                onUpdateProfile = { transform -> updateProfile(transform) }
                            )

                            GamePageTab.DRIVERS -> PerGameDriversStorageBody(
                                game = game,
                                profile = profile,
                                globalDriverLabel = globalDriverLabel,
                                installedDrivers = installedDrivers,
                                buildLocationPath = buildLocationPath,
                                savesLocationPath = savesLocationPath,
                                onSelectDriverOverride = { folderOrNull ->
                                    updateProfile { it.copy(driverOverride = folderOrNull) }
                                },
                                onOpenDownloader = { showDriverDownloader = true },
                                onInstallZip = onInstallDriverZipClick,
                                onChangeBuildLocation = onChangeBuildLocationClick,
                                onClearGameShaderCache = onClearGameShaderCacheClick,
                                onRebuildGame = onBuildClick,
                                onShareLogs = onShareLogsClick
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
        }
    }

    if (showDriverDownloader) {
        DriverDownloaderDialog(
            onDriverInstalled = { drv ->
                showDriverDownloader = false
                onDriverDownloadedForGame(drv)
                updateProfile { it.copy(driverOverride = drv.folderName) }
            },
            onDismiss = { showDriverDownloader = false }
        )
    }
}

@Composable
private fun GameHeroArtwork(
    game: WuaGameEntry,
    sizeDp: Int
) {
    val palette = LocalUNativeColors.current
    val outerShape = RoundedCornerShape(14.dp)
    val innerShape = RoundedCornerShape(10.dp)
    val cachedBitmap = remember(game.titleId, game.icon) { game.icon?.asImageBitmap() }

    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(outerShape)
            .background(palette.tileFrame)
            .border(1.dp, palette.glassBorder, outerShape)
            .padding(5.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(innerShape)
                .background(palette.tileSurface)
        ) {
            if (cachedBitmap != null) {
                Image(
                    bitmap = cachedBitmap,
                    contentDescription = game.titleName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                FallbackHeroArtwork(titleName = game.titleName)
            }
        }
    }
}

@Composable
private fun FallbackHeroArtwork(titleName: String) {
    val palettes = listOf(
        listOf(Color(0xFF0091D5), Color(0xFF005B99)),
        listOf(Color(0xFF18A974), Color(0xFF0C6E4B)),
        listOf(Color(0xFF5D66E8), Color(0xFF393E9F)),
        listOf(Color(0xFFE08B15), Color(0xFFA85408)),
        listOf(Color(0xFFD94B5C), Color(0xFF8C2133))
    )
    val pair = palettes[abs(titleName.hashCode()) % palettes.size]
    val initials = titleName
        .split(" ")
        .filter { it.isNotBlank() }
        .take(2)
        .joinToString("") { it.first().uppercase() }
        .ifBlank { "U" }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.linearGradient(pair)),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = Color.White.copy(alpha = 0.10f),
                radius = size.minDimension * 0.55f,
                center = Offset(size.width * 0.85f, size.height * 0.15f)
            )
        }
        Text(
            text = initials,
            color = Color.White,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun UnbuiltGameBody(
    game: WuaGameEntry,
    buildLocationPath: String,
    savesLocationPath: String,
    latestBuildEntry: BuildHistoryEntry?,
    onChangeBuildLocationClick: () -> Unit
) {
    val palette = LocalUNativeColors.current
    val folderName = remember(game.titleName, game.titleId) {
        StorageManager.sanitizeGameFolderName(game.titleName, game.titleId)
    }

    // Standalone Build Readiness Card
    ConsoleGlassCard(cornerRadius = 20.dp, elevated = true, contentPadding = PaddingValues(18.dp)) {
        Text(
            text = "Ready to Build",
            fontSize = 15.5.sp,
            fontWeight = FontWeight.Bold,
            color = palette.textPrimary
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "U Native unpacks and builds this .wua archive into a self-contained game folder in your Builds directory so it launches faster and stays playable even if you remove the original .wua file. After building, this page unlocks Play, Per-Game Settings, Frame Generation, and custom GPU drivers.",
            fontSize = 12.5.sp,
            color = palette.textSecondary,
            lineHeight = 18.5.sp
        )

        Spacer(Modifier.height(14.dp))

        val packageContents = buildList {
            add("Base Game")
            if (game.hasUpdate) add("Update")
            if (game.hasDlc) add("DLC")
        }.joinToString(" + ")

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            GameSpecBox("Archive Package", packageContents, Modifier.weight(1f))
            GameSpecBox("Main Executable", game.mainRpx.ifBlank { "Auto-detected RPX" }, Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            GameSpecBox("Title ID", game.titleId.ifBlank { "Unknown" }, Modifier.weight(1f))
            GameSpecBox("Product Code", game.productCode.ifBlank { "WUP" }, Modifier.weight(1f))
        }

        if (latestBuildEntry != null && !latestBuildEntry.success && !latestBuildEntry.errorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.accentDanger.copy(alpha = 0.10f))
                    .border(1.dp, palette.accentDanger.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                    .padding(12.dp)
            ) {
                Text(
                    text = "Previous build note: ${latestBuildEntry.errorMessage}",
                    fontSize = 12.sp,
                    color = palette.accentDanger
                )
            }
        }
    }

    // Build & Save Folder Output Card (clean console row, zero AI icon box)
    ConsoleGlassCard(cornerRadius = 14.dp, contentPadding = PaddingValues(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f).padding(end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Rounded.SdStorage, null, tint = palette.accentPrimary, modifier = Modifier.size(20.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Builds & Saves Output", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                    Text(
                        text = "Build: $buildLocationPath/$folderName",
                        fontSize = 11.sp,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (savesLocationPath.isNotBlank()) {
                        Text(
                            text = "Saves: $savesLocationPath/$folderName",
                            fontSize = 11.sp,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            ConsoleSecondaryButton(text = "Change", onClick = onChangeBuildLocationClick)
        }
    }
}

@Composable
private fun BuiltOverviewBody(
    game: WuaGameEntry,
    playtimeStats: PlaytimeStats?,
    latestBuildEntry: BuildHistoryEntry?,
    usingCustomProfile: Boolean,
    effectiveDriverLabel: String,
    effectiveRes: Float,
    effectiveFrameGen: FrameGenMode,
    effectiveFpsCap: FpsCapMode,
    effectiveScreenMode: ScreenMode,
    effectiveAsyncShaders: Boolean,
    onOpenSettingsTab: () -> Unit,
    onOpenDriversTab: () -> Unit,
    onShareLogsClick: () -> Unit
) {
    val palette = LocalUNativeColors.current
    val totalPlaytime = PlaytimeStore.formatPlaytime(playtimeStats?.totalSeconds ?: 0L)
    val sessions = playtimeStats?.sessionCount ?: 0
    val lastPlayed = PlaytimeStore.formatRelativeLastPlayed(playtimeStats?.lastPlayedEpochMs ?: 0L)

    // Activity Summary Row
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        GameSpecBox("Total Playtime", totalPlaytime, Modifier.weight(1f), centered = true)
        GameSpecBox("Sessions", "$sessions", Modifier.weight(1f), centered = true)
        GameSpecBox("Last Played", lastPlayed, Modifier.weight(1f), centered = true)
    }

    // Active Launch Profile Summary Card
    ConsoleGlassCard(cornerRadius = 20.dp, elevated = true, contentPadding = PaddingValues(18.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (usingCustomProfile) "Active Custom Profile" else "Launch Configuration",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary
                )
                Text(
                    text = if (usingCustomProfile) {
                        "This title launches with its own dedicated settings & driver."
                    } else {
                        "Following global defaults. Customize anytime in Per-Game Settings."
                    },
                    fontSize = 11.5.sp,
                    color = palette.textSecondary
                )
            }
            ConsoleStatusPill(
                text = if (usingCustomProfile) "Per-Game" else "Global",
                accentColor = if (usingCustomProfile) palette.accentPrimary else palette.textSecondary
            )
        }

        Spacer(Modifier.height(12.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GameSpecBox("GPU Driver", effectiveDriverLabel, Modifier.weight(1f))
            GameSpecBox("Resolution", "${"%.2f".format(effectiveRes)}x", Modifier.weight(1f))
            GameSpecBox("Frame Gen", effectiveFrameGen.shortLabel, Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GameSpecBox("FPS Cap", effectiveFpsCap.shortLabel, Modifier.weight(1f))
            GameSpecBox("Display", effectiveScreenMode.shortLabel, Modifier.weight(1f))
            GameSpecBox("Async Shaders", if (effectiveAsyncShaders) "Enabled" else "Off", Modifier.weight(1f))
        }

        Spacer(Modifier.height(12.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ConsoleSecondaryButton(
                text = "Customize Profile",
                onClick = onOpenSettingsTab,
                leadingIcon = { Icon(Icons.Rounded.Tune, null, Modifier.size(15.dp)) }
            )
            ConsoleSecondaryButton(
                text = "Choose Driver",
                onClick = onOpenDriversTab,
                leadingIcon = { Icon(Icons.Rounded.Memory, null, Modifier.size(15.dp)) }
            )
            ConsoleSecondaryButton(
                text = "Share Log",
                onClick = onShareLogsClick,
                leadingIcon = { Icon(Icons.Rounded.Share, null, Modifier.size(15.dp)) }
            )
        }
    }

    // Build & Archive Details Card
    ConsoleGlassCard(cornerRadius = 18.dp, contentPadding = PaddingValues(16.dp)) {
        Text("Archive & Compilation Info", fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
        Spacer(Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GameSpecBox("Title ID", game.titleId.ifBlank { "Unknown" }, Modifier.weight(1f))
            GameSpecBox("Executable", game.mainRpx.ifBlank { "Auto RPX" }, Modifier.weight(1f))
        }
        if (latestBuildEntry != null && latestBuildEntry.success) {
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GameSpecBox("PPC Decode", "${"%.1f".format(latestBuildEntry.decodeCoveragePercent)}%", Modifier.weight(1f))
                GameSpecBox("ARM64 Blocks", "${latestBuildEntry.nativeArm64Blocks}", Modifier.weight(1f))
                GameSpecBox("Functions", "${latestBuildEntry.functions}", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun PerGameSettingsBody(
    profile: PerGameProfile,
    globalSettings: UNativeSettings,
    globalFrameGen: FrameGenMode,
    globalAsyncShaders: Boolean,
    onToggleCustomProfile: (Boolean) -> Unit,
    onResetProfile: () -> Unit,
    onUpdateProfile: ((PerGameProfile) -> PerGameProfile) -> Unit
) {
    val palette = LocalUNativeColors.current

    // Master Custom Profile Switch Card
    ConsoleGlassCard(cornerRadius = 20.dp, elevated = true, contentPadding = PaddingValues(16.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .consoleFocusable(
                    cornerRadius = 12.dp,
                    scaleOnFocus = 1.015f,
                    onClick = { onToggleCustomProfile(!profile.enabled) }
                )
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Use Custom Profile for This Game",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary
                )
                Text(
                    text = if (profile.enabled) {
                        "Overrides below apply exclusively when launching this title."
                    } else {
                        "Currently using global settings. Adjust any option below to create a profile."
                    },
                    fontSize = 11.5.sp,
                    color = palette.textSecondary
                )
            }
            Switch(
                checked = profile.enabled,
                onCheckedChange = onToggleCustomProfile,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = palette.accentPrimary
                )
            )
        }

        if (profile.enabled) {
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = palette.divider)
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                ConsoleSecondaryButton(
                    text = "Reset Profile to Global",
                    onClick = onResetProfile,
                    leadingIcon = { Icon(Icons.Rounded.RestartAlt, null, Modifier.size(16.dp)) }
                )
            }
        }
    }

    // Performance, Resolution & Frame Generation Card
    ConsoleGlassCard(cornerRadius = 20.dp, contentPadding = PaddingValues(18.dp)) {
        Text("Performance & Frame Generation", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
        Spacer(Modifier.height(12.dp))

        // Frame Generation Selector
        val displayedFg = if (profile.enabled) profile.frameGenMode else globalFrameGen
        GameOptionChipGroup(
            title = "Frame Generation",
            subtitle = displayedFg.description,
            options = FrameGenMode.entries.map { it.shortLabel },
            selectedIndex = displayedFg.ordinal,
            onSelect = { idx ->
                onUpdateProfile { it.copy(frameGenMode = FrameGenMode.entries[idx]) }
            }
        )

        Spacer(Modifier.height(12.dp))

        // FPS Cap Selector
        val displayedCap = if (profile.enabled) profile.fpsCap else FpsCapMode.NATIVE
        GameOptionChipGroup(
            title = "Frame Rate Limit",
            subtitle = displayedCap.label,
            options = FpsCapMode.entries.map { it.shortLabel },
            selectedIndex = displayedCap.ordinal,
            onSelect = { idx ->
                onUpdateProfile { it.copy(fpsCap = FpsCapMode.entries[idx]) }
            }
        )

        Spacer(Modifier.height(12.dp))

        // Resolution Scale Selector
        val resValues = listOf(null, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 2.5f)
        val resLabels = listOf("Global", "0.75x", "1.0x", "1.25x", "1.5x", "2.0x", "2.5x")
        val selectedResIdx = if (!profile.enabled || profile.resolutionScale == null) {
            0
        } else {
            resValues.indexOfFirst { it != null && abs(it - profile.resolutionScale) < 0.05f }.coerceAtLeast(0)
        }
        GameOptionChipGroup(
            title = "Internal Resolution Scale",
            subtitle = "Global default: ${"%.2f".format(globalSettings.resolutionScale)}x",
            options = resLabels,
            selectedIndex = selectedResIdx,
            onSelect = { idx ->
                onUpdateProfile { it.copy(resolutionScale = resValues[idx]) }
            }
        )

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = palette.divider)
        Spacer(Modifier.height(12.dp))

        // V-Sync Override
        TriStateOverrideRow(
            title = "V-Sync Frame Pacing",
            globalLabel = if (globalSettings.vsyncEnabled) "On" else "Off",
            value = if (profile.enabled) profile.vsyncEnabled else null,
            onSelect = { v -> onUpdateProfile { it.copy(vsyncEnabled = v) } }
        )

        Spacer(Modifier.height(8.dp))

        // Async Shader Compilation
        val asyncChecked = if (profile.enabled) profile.asyncShaderCompile else globalAsyncShaders
        GameSwitchRow(
            title = "Async Shader Compilation",
            subtitle = "Compiles Vulkan pipelines asynchronously to reduce hitching",
            checked = asyncChecked,
            onCheckedChange = { enabled -> onUpdateProfile { it.copy(asyncShaderCompile = enabled) } }
        )

        Spacer(Modifier.height(8.dp))

        // Adreno BCn Texture Patch
        TriStateOverrideRow(
            title = "Adreno BCn Texture Patch",
            globalLabel = if (globalSettings.patchBcnTextures) "On" else "Off",
            value = if (profile.enabled) profile.patchBcnTextures else null,
            onSelect = { v -> onUpdateProfile { it.copy(patchBcnTextures = v) } }
        )

        Spacer(Modifier.height(8.dp))

        // Performance HUD Override
        TriStateOverrideRow(
            title = "In-Game Performance HUD",
            globalLabel = if (globalSettings.showPerfHud) "On" else "Off",
            value = if (profile.enabled) profile.showPerfHud else null,
            onSelect = { v -> onUpdateProfile { it.copy(showPerfHud = v) } }
        )
    }

    // Display & Controls Overrides Card
    ConsoleGlassCard(cornerRadius = 20.dp, contentPadding = PaddingValues(18.dp)) {
        Text("Display & Controls Overrides", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
        Spacer(Modifier.height(12.dp))

        // Screen Mode
        val screenLabels = listOf("Global") + ScreenMode.entries.map { it.shortLabel }
        val selectedScreenIdx = if (!profile.enabled || profile.screenMode == null) {
            0
        } else {
            profile.screenMode.ordinal + 1
        }
        GameOptionChipGroup(
            title = "Display Mode",
            subtitle = "Global default: ${globalSettings.screenMode.label}",
            options = screenLabels,
            selectedIndex = selectedScreenIdx,
            onSelect = { idx ->
                val mode = if (idx == 0) null else ScreenMode.entries[idx - 1]
                onUpdateProfile { it.copy(screenMode = mode) }
            }
        )

        Spacer(Modifier.height(12.dp))

        // On-Screen Touch Controls
        val overlayLabels = listOf("Global") + OverlayVisibilityMode.entries.map { it.shortLabel }
        val selectedOverlayIdx = if (!profile.enabled || profile.overlayMode == null) {
            0
        } else {
            profile.overlayMode.ordinal + 1
        }
        GameOptionChipGroup(
            title = "On-Screen Touch Controls",
            subtitle = "Global default: ${globalSettings.overlayMode.shortLabel}",
            options = overlayLabels,
            selectedIndex = selectedOverlayIdx,
            onSelect = { idx ->
                val mode = if (idx == 0) null else OverlayVisibilityMode.entries[idx - 1]
                onUpdateProfile { it.copy(overlayMode = mode) }
            }
        )

        Spacer(Modifier.height(12.dp))

        // Stick Deadzone
        val dzValues = listOf(null, 0.06f, 0.12f, 0.18f, 0.25f)
        val dzLabels = listOf("Global", "6%", "12%", "18%", "25%")
        val selectedDzIdx = if (!profile.enabled || profile.stickDeadzone == null) {
            0
        } else {
            dzValues.indexOfFirst { it != null && abs(it - profile.stickDeadzone) < 0.02f }.coerceAtLeast(0)
        }
        GameOptionChipGroup(
            title = "Analog Stick Deadzone",
            subtitle = "Global default: ${(globalSettings.stickDeadzone * 100).toInt()}%",
            options = dzLabels,
            selectedIndex = selectedDzIdx,
            onSelect = { idx ->
                onUpdateProfile { it.copy(stickDeadzone = dzValues[idx]) }
            }
        )

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = palette.divider)
        Spacer(Modifier.height(12.dp))

        TriStateOverrideRow(
            title = "Device Gyroscope Motion",
            globalLabel = if (globalSettings.gyroEnabled) "On" else "Off",
            value = if (profile.enabled) profile.gyroEnabled else null,
            onSelect = { v -> onUpdateProfile { it.copy(gyroEnabled = v) } }
        )

        Spacer(Modifier.height(8.dp))

        TriStateOverrideRow(
            title = "Nintendo Face Button Layout (A/B & X/Y)",
            globalLabel = if (globalSettings.swapNintendoFaceButtons) "On" else "Off",
            value = if (profile.enabled) profile.swapNintendoFaceButtons else null,
            onSelect = { v -> onUpdateProfile { it.copy(swapNintendoFaceButtons = v) } }
        )
    }
}

@Composable
private fun PerGameDriversStorageBody(
    game: WuaGameEntry,
    profile: PerGameProfile,
    globalDriverLabel: String,
    installedDrivers: List<InstalledGpuDriver>,
    buildLocationPath: String,
    savesLocationPath: String,
    onSelectDriverOverride: (String?) -> Unit,
    onOpenDownloader: () -> Unit,
    onInstallZip: () -> Unit,
    onChangeBuildLocation: () -> Unit,
    onClearGameShaderCache: () -> Unit,
    onRebuildGame: () -> Unit,
    onShareLogs: () -> Unit
) {
    val palette = LocalUNativeColors.current
    val effectiveOverride = if (profile.enabled) profile.driverOverride else null

    // Per-Game GPU Driver Card
    ConsoleGlassCard(cornerRadius = 20.dp, elevated = true, contentPadding = PaddingValues(18.dp)) {
        Text("Per-Game GPU Driver (Mesa Turnip)", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
        Spacer(Modifier.height(3.dp))
        Text(
            text = "Assign a specific Adreno Turnip driver or System Vulkan just for this title.",
            fontSize = 12.sp,
            color = palette.textSecondary
        )
        Spacer(Modifier.height(12.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ConsolePrimaryButton(
                text = "Download Drivers",
                onClick = onOpenDownloader,
                leadingIcon = { Icon(Icons.Rounded.CloudDownload, null, Modifier.size(16.dp)) }
            )
            ConsoleSecondaryButton(
                text = "Install .zip",
                onClick = onInstallZip,
                leadingIcon = { Icon(Icons.Rounded.Add, null, Modifier.size(15.dp)) }
            )
        }

        Spacer(Modifier.height(12.dp))

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GameDriverChoiceRow(
                title = "Follow Global Driver",
                subtitle = "Currently: $globalDriverLabel",
                selected = effectiveOverride == null,
                onClick = { onSelectDriverOverride(null) }
            )
            GameDriverChoiceRow(
                title = "System Vulkan Driver (Default)",
                subtitle = "Built-in device GPU driver — reliable fallback",
                selected = effectiveOverride == "",
                onClick = { onSelectDriverOverride("") }
            )
            installedDrivers.forEach { drv ->
                GameDriverChoiceRow(
                    title = drv.label,
                    subtitle = listOf(drv.vendor, drv.libraryName, drv.description)
                        .filter { it.isNotBlank() }
                        .joinToString(" • "),
                    selected = effectiveOverride == drv.folderName,
                    onClick = { onSelectDriverOverride(drv.folderName) }
                )
            }
        }
    }

    // Per-Game Storage & Maintenance Card
    val folderName = remember(game.titleName, game.titleId) {
        StorageManager.sanitizeGameFolderName(game.titleName, game.titleId)
    }
    ConsoleGlassCard(cornerRadius = 16.dp, contentPadding = PaddingValues(18.dp)) {
        Text("Storage & Maintenance", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Build folder: $buildLocationPath/$folderName",
            fontSize = 11.5.sp,
            color = palette.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (savesLocationPath.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = "Saves folder: $savesLocationPath/$folderName",
                fontSize = 11.5.sp,
                color = palette.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ConsoleSecondaryButton(
                text = "Clear Game Shaders",
                onClick = onClearGameShaderCache,
                leadingIcon = { Icon(Icons.Rounded.DeleteSweep, null, Modifier.size(16.dp)) }
            )
            ConsoleSecondaryButton(
                text = "Rebuild Native",
                onClick = onRebuildGame,
                leadingIcon = { Icon(Icons.Rounded.Build, null, Modifier.size(15.dp)) }
            )
            ConsoleSecondaryButton(
                text = "Change Storage",
                onClick = onChangeBuildLocation,
                leadingIcon = { Icon(Icons.Rounded.SdStorage, null, Modifier.size(15.dp)) }
            )
            ConsoleSecondaryButton(
                text = "Share Log",
                onClick = onShareLogs,
                leadingIcon = { Icon(Icons.Rounded.Share, null, Modifier.size(15.dp)) }
            )
        }
    }
}

@Composable
private fun GameSpecBox(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    centered: Boolean = false
) {
    val palette = LocalUNativeColors.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(palette.glassCardSubtle)
            .border(1.dp, palette.glassBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start
    ) {
        Text(label, fontSize = 10.5.sp, color = palette.textSecondary, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start
        )
    }
}

@Composable
private fun GameOptionChipGroup(
    title: String,
    subtitle: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    val palette = LocalUNativeColors.current
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Column {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
            if (subtitle.isNotBlank()) {
                Text(subtitle, fontSize = 11.sp, color = palette.textSecondary)
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            options.forEachIndexed { idx, label ->
                ConsoleSecondaryButton(
                    text = label,
                    selected = idx == selectedIndex,
                    onClick = { onSelect(idx) }
                )
            }
        }
    }
}

@Composable
private fun TriStateOverrideRow(
    title: String,
    globalLabel: String,
    value: Boolean?,
    onSelect: (Boolean?) -> Unit
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.glassCardSubtle)
            .border(1.dp, palette.glassBorder, shape)
            .padding(horizontal = 13.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
            Text("Global: $globalLabel", fontSize = 11.sp, color = palette.textSecondary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ConsoleSecondaryButton(
                text = "Global",
                selected = value == null,
                onClick = { onSelect(null) }
            )
            ConsoleSecondaryButton(
                text = "On",
                selected = value == true,
                onClick = { onSelect(true) }
            )
            ConsoleSecondaryButton(
                text = "Off",
                selected = value == false,
                onClick = { onSelect(false) }
            )
        }
    }
}

@Composable
private fun GameSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .consoleFocusable(
                cornerRadius = 14.dp,
                scaleOnFocus = 1.015f,
                onClick = { onCheckedChange(!checked) }
            )
            .background(palette.glassCardSubtle, shape)
            .border(1.dp, palette.glassBorder, shape)
            .padding(horizontal = 13.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
            Text(subtitle, fontSize = 11.sp, color = palette.textSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = palette.accentPrimary
            )
        )
    }
}

@Composable
private fun GameDriverChoiceRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(14.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .consoleFocusable(
                cornerRadius = 14.dp,
                scaleOnFocus = 1.018f,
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
            .padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .border(2.dp, if (selected) palette.accentPrimary else palette.textMuted, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Icon(Icons.Rounded.CheckCircle, null, tint = palette.accentPrimary, modifier = Modifier.size(18.dp))
            }
        }
        Spacer(Modifier.width(11.dp))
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
