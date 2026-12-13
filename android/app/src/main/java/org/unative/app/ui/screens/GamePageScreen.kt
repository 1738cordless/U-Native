package org.unative.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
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
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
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
import org.unative.app.ui.components.ConsoleStatusPill
import org.unative.app.ui.components.ConsoleToggleSwitch
import org.unative.app.ui.components.explicitBreathingCursor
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
import org.unative.app.util.CapturedLaunchLog
import org.unative.app.util.LogShareHelper
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Deterministic controller commands routed directly from MainActivity whenever the floating Game Menu is open.
 * Guarantees 100% immediate frame-1 D-Pad / Stick / A / L1 / R1 navigation even in Android Touch Mode!
 */
enum class GameMenuNavCommand {
    UP, DOWN, LEFT, RIGHT, CONFIRM, TAB_PREV, TAB_NEXT
}

data class GameMenuNavEvent(
    val command: GameMenuNavCommand,
    val seq: Long
)

private enum class GamePageTab(
    val label: String,
    val icon: ImageVector
) {
    OVERVIEW("Overview", Icons.Rounded.Info),
    SETTINGS("Settings", Icons.Rounded.Tune),
    DRIVERS("Drivers & Storage", Icons.Rounded.Memory)
}

private val RES_VALUES = listOf(null, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 2.5f)
private val RES_LABELS = listOf("Global", "0.75x", "1.0x", "1.25x", "1.5x", "2.0x", "2.5x")
private val DZ_VALUES = listOf(null, 0.06f, 0.12f, 0.18f, 0.25f)
private val DZ_LABELS = listOf("Global", "6%", "12%", "18%", "25%")

@Composable
fun GamePageScreen(
    game: WuaGameEntry,
    initialTabIndex: Int = 0,
    navEvent: GameMenuNavEvent? = null,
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
    onOpenDriverDownloaderClick: () -> Unit,
    onInstallDriverZipClick: () -> Unit,
    onChangeBuildLocationClick: () -> Unit,
    onClearGameShaderCacheClick: () -> Unit,
    logRefreshTick: Int = 0
) {
    val palette = LocalUNativeColors.current
    val config = LocalConfiguration.current
    val context = LocalContext.current
    val isLandscape = config.screenWidthDp >= 640

    val capturedLogs = remember(game.titleId, game.titleName, logRefreshTick) {
        LogShareHelper.listCapturedLaunchLogs(context, game.titleId, game.titleName)
    }
    var showLogPicker by remember(game.titleId) { mutableStateOf(false) }
    var logPickerIndex by remember(game.titleId) { mutableIntStateOf(0) }

    var activeTab by remember(game.titleId, initialTabIndex) {
        mutableStateOf(
            if (game.isBuilt) GamePageTab.entries.getOrElse(initialTabIndex) { GamePageTab.OVERVIEW }
            else GamePageTab.OVERVIEW
        )
    }

    // Deterministic cursor state — ALWAYS active on row 0 (Build Native AOT or Play Game) from frame 1!
    var focusedRow by remember(game.titleId, game.isBuilt) { mutableIntStateOf(0) }
    var focusedCol by remember(game.titleId, game.isBuilt) { mutableIntStateOf(0) }
    var lastHandledSeq by remember(game.titleId) { mutableLongStateOf(navEvent?.seq ?: 0L) }

    val scrollState = rememberScrollState()
    val rowYMap = remember { mutableStateMapOf<Int, Int>() }

    // Reset scroll cleanly when changing sub-tab
    LaunchedEffect(activeTab) {
        rowYMap.clear()
        scrollState.scrollTo(0)
    }

    // Smoothly scroll focused body row into view
    LaunchedEffect(focusedRow, activeTab) {
        val y = rowYMap[focusedRow] ?: return@LaunchedEffect
        val target = (y - 90).coerceIn(0, scrollState.maxValue)
        scrollState.animateScrollTo(target, tween(160, easing = FastOutSlowInEasing))
    }

    val (bannerStart, bannerEnd) = remember(game.titleId, game.icon, palette.isDark) {
        PerGameProfileStore.extractBannerAccent(game.icon, game.titleName, palette.isDark)
    }

    fun updateProfile(transform: (PerGameProfile) -> PerGameProfile) {
        onProfileChanged(transform(profile).copy(enabled = true))
    }

    fun cycleTriState(cur: Boolean?, delta: Int): Boolean? {
        val list = listOf(null, true, false)
        val idx = list.indexOf(cur).coerceAtLeast(0)
        return list[(idx + delta + list.size) % list.size]
    }

    val curProfile by rememberUpdatedState(profile)
    val curDrivers by rememberUpdatedState(installedDrivers)
    val curGame by rememberUpdatedState(game)
    val curIsBuilding by rememberUpdatedState(isBuilding)

    fun maxRowForTab(tab: GamePageTab): Int {
        if (!curGame.isBuilt) return 4 // 0: Play Direct / Build, 1: Play Direct Toggle, 2: Storage, 3: Share Launch Log, 4: Close
        return when (tab) {
            GamePageTab.OVERVIEW -> 4 // 0: Play/Rebuild, 1: Sub-tabs, 2: Per-Game Settings, 3: Drivers & Storage, 4: Share Launch Log
            GamePageTab.SETTINGS -> if (curProfile.enabled) 15 else 14
            GamePageTab.DRIVERS -> 5 + curDrivers.size // 2: Download/Zip, 3: Global, 4: System, 5..: drivers, last: Clear/Storage
        }
    }

    val curCapturedLogs by rememberUpdatedState(capturedLogs)

    // Handle deterministic controller commands directly from MainActivity
    LaunchedEffect(navEvent?.seq) {
        val ev = navEvent ?: return@LaunchedEffect
        if (ev.seq <= lastHandledSeq) return@LaunchedEffect
        lastHandledSeq = ev.seq

        val g = curGame
        val p = curProfile

        // Route controller navigation inside the Launch Log Picker sheet when open
        if (showLogPicker) {
            val totalItems = curCapturedLogs.size + 1 // +1 for "Current Live Session Log"
            when (ev.command) {
                GameMenuNavCommand.UP -> {
                    if (logPickerIndex > 0) logPickerIndex -= 1
                }
                GameMenuNavCommand.DOWN -> {
                    if (logPickerIndex < totalItems) logPickerIndex += 1 // last index = Cancel
                }
                GameMenuNavCommand.CONFIRM -> {
                    if (logPickerIndex < curCapturedLogs.size) {
                        val chosen = curCapturedLogs[logPickerIndex]
                        showLogPicker = false
                        LogShareHelper.shareCapturedLogFile(context, chosen.file, g.titleName)
                    } else if (logPickerIndex == curCapturedLogs.size) {
                        showLogPicker = false
                        LogShareHelper.shareDiagnosticsLog(context, titleTag = g.titleName)
                    } else {
                        showLogPicker = false
                    }
                }
                else -> {}
            }
            return@LaunchedEffect
        }

        val maxRow = maxRowForTab(activeTab)

        when (ev.command) {
            GameMenuNavCommand.TAB_PREV -> {
                if (g.isBuilt) {
                    val tabs = GamePageTab.entries
                    activeTab = tabs[(activeTab.ordinal - 1 + tabs.size) % tabs.size]
                    focusedRow = 1
                    focusedCol = 0
                }
            }
            GameMenuNavCommand.TAB_NEXT -> {
                if (g.isBuilt) {
                    val tabs = GamePageTab.entries
                    activeTab = tabs[(activeTab.ordinal + 1) % tabs.size]
                    focusedRow = 1
                    focusedCol = 0
                }
            }
            GameMenuNavCommand.UP -> {
                if (focusedRow > 0) {
                    focusedRow -= 1
                    focusedCol = 0
                }
            }
            GameMenuNavCommand.DOWN -> {
                if (focusedRow < maxRow) {
                    focusedRow += 1
                    focusedCol = 0
                }
            }
            GameMenuNavCommand.LEFT, GameMenuNavCommand.RIGHT -> {
                val delta = if (ev.command == GameMenuNavCommand.RIGHT) 1 else -1
                if (!g.isBuilt) {
                    if (focusedRow == 0) {
                        focusedCol = if (focusedCol == 0) 1 else 0
                    } else if (focusedRow == 1) {
                        onProfileChanged(p.copy(playDirect = !p.playDirect))
                    }
                    return@LaunchedEffect
                }

                if (focusedRow == 0) {
                    focusedCol = if (focusedCol == 0) 1 else 0
                } else if (focusedRow == 1) {
                    val tabs = GamePageTab.entries
                    activeTab = tabs[(activeTab.ordinal + delta + tabs.size) % tabs.size]
                } else if (activeTab == GamePageTab.SETTINGS) {
                    when (focusedRow) {
                        2 -> onProfileChanged(p.copy(enabled = !p.enabled))
                        3 -> {
                            val cur = if (p.enabled) p.frameGenMode else globalFrameGen
                            val all = FrameGenMode.entries
                            updateProfile { it.copy(frameGenMode = all[(cur.ordinal + delta + all.size) % all.size]) }
                        }
                        4 -> {
                            val cur = if (p.enabled) p.fpsCap else FpsCapMode.NATIVE
                            val all = FpsCapMode.entries
                            updateProfile { it.copy(fpsCap = all[(cur.ordinal + delta + all.size) % all.size]) }
                        }
                        5 -> {
                            val idx = if (!p.enabled || p.resolutionScale == null) 0
                            else RES_VALUES.indexOfFirst { it != null && abs(it - p.resolutionScale) < 0.05f }.coerceAtLeast(0)
                            val next = (idx + delta + RES_VALUES.size) % RES_VALUES.size
                            updateProfile { it.copy(resolutionScale = RES_VALUES[next]) }
                        }
                        6 -> updateProfile { it.copy(vsyncEnabled = cycleTriState(if (p.enabled) p.vsyncEnabled else null, delta)) }
                        7 -> {
                            val cur = if (p.enabled) p.asyncShaderCompile else globalAsyncShaders
                            updateProfile { it.copy(asyncShaderCompile = !cur) }
                        }
                        8 -> updateProfile { it.copy(patchBcnTextures = cycleTriState(if (p.enabled) p.patchBcnTextures else null, delta)) }
                        9 -> updateProfile { it.copy(showPerfHud = cycleTriState(if (p.enabled) p.showPerfHud else null, delta)) }
                        10 -> {
                            val total = ScreenMode.entries.size + 1
                            val idx = if (!p.enabled || p.screenMode == null) 0 else p.screenMode.ordinal + 1
                            val next = (idx + delta + total) % total
                            updateProfile { it.copy(screenMode = if (next == 0) null else ScreenMode.entries[next - 1]) }
                        }
                        11 -> {
                            val total = OverlayVisibilityMode.entries.size + 1
                            val idx = if (!p.enabled || p.overlayMode == null) 0 else p.overlayMode.ordinal + 1
                            val next = (idx + delta + total) % total
                            updateProfile { it.copy(overlayMode = if (next == 0) null else OverlayVisibilityMode.entries[next - 1]) }
                        }
                        12 -> {
                            val idx = if (!p.enabled || p.stickDeadzone == null) 0
                            else DZ_VALUES.indexOfFirst { it != null && abs(it - p.stickDeadzone) < 0.02f }.coerceAtLeast(0)
                            val next = (idx + delta + DZ_VALUES.size) % DZ_VALUES.size
                            updateProfile { it.copy(stickDeadzone = DZ_VALUES[next]) }
                        }
                        13 -> updateProfile { it.copy(gyroEnabled = cycleTriState(if (p.enabled) p.gyroEnabled else null, delta)) }
                        14 -> updateProfile { it.copy(swapNintendoFaceButtons = cycleTriState(if (p.enabled) p.swapNintendoFaceButtons else null, delta)) }
                    }
                } else if (activeTab == GamePageTab.DRIVERS) {
                    val maintRow = 5 + curDrivers.size
                    if (focusedRow == 2 || focusedRow == maintRow) {
                        focusedCol = if (focusedCol == 0) 1 else 0
                    }
                }
            }
            GameMenuNavCommand.CONFIRM -> {
                if (!g.isBuilt) {
                    when (focusedRow) {
                        0 -> if (!curIsBuilding) {
                            if (focusedCol == 0) onPlayClick() else onBuildClick()
                        }
                        1 -> onProfileChanged(p.copy(playDirect = !p.playDirect))
                        2 -> onChangeBuildLocationClick()
                        3 -> {
                            logPickerIndex = 0
                            showLogPicker = true
                        }
                        4 -> onBackClick()
                    }
                    return@LaunchedEffect
                }

                when (focusedRow) {
                    0 -> {
                        if (!curIsBuilding) {
                            if (focusedCol == 0) onPlayClick() else onBuildClick()
                        }
                    }
                    1 -> {
                        val tabs = GamePageTab.entries
                        activeTab = tabs[(activeTab.ordinal + 1) % tabs.size]
                    }
                    else -> when (activeTab) {
                        GamePageTab.OVERVIEW -> {
                            if (focusedRow == 2) {
                                activeTab = GamePageTab.SETTINGS
                                focusedRow = 2
                            } else if (focusedRow == 3) {
                                activeTab = GamePageTab.DRIVERS
                                focusedRow = 2
                            } else if (focusedRow == 4) {
                                logPickerIndex = 0
                                showLogPicker = true
                            }
                        }
                        GamePageTab.SETTINGS -> {
                            when (focusedRow) {
                                2 -> onProfileChanged(p.copy(enabled = !p.enabled))
                                3 -> {
                                    val cur = if (p.enabled) p.frameGenMode else globalFrameGen
                                    val all = FrameGenMode.entries
                                    updateProfile { it.copy(frameGenMode = all[(cur.ordinal + 1) % all.size]) }
                                }
                                4 -> {
                                    val cur = if (p.enabled) p.fpsCap else FpsCapMode.NATIVE
                                    val all = FpsCapMode.entries
                                    updateProfile { it.copy(fpsCap = all[(cur.ordinal + 1) % all.size]) }
                                }
                                5 -> {
                                    val idx = if (!p.enabled || p.resolutionScale == null) 0
                                    else RES_VALUES.indexOfFirst { it != null && abs(it - p.resolutionScale) < 0.05f }.coerceAtLeast(0)
                                    updateProfile { it.copy(resolutionScale = RES_VALUES[(idx + 1) % RES_VALUES.size]) }
                                }
                                6 -> updateProfile { it.copy(vsyncEnabled = cycleTriState(if (p.enabled) p.vsyncEnabled else null, 1)) }
                                7 -> {
                                    val cur = if (p.enabled) p.asyncShaderCompile else globalAsyncShaders
                                    updateProfile { it.copy(asyncShaderCompile = !cur) }
                                }
                                8 -> updateProfile { it.copy(patchBcnTextures = cycleTriState(if (p.enabled) p.patchBcnTextures else null, 1)) }
                                9 -> updateProfile { it.copy(showPerfHud = cycleTriState(if (p.enabled) p.showPerfHud else null, 1)) }
                                10 -> {
                                    val total = ScreenMode.entries.size + 1
                                    val idx = if (!p.enabled || p.screenMode == null) 0 else p.screenMode.ordinal + 1
                                    val next = (idx + 1) % total
                                    updateProfile { it.copy(screenMode = if (next == 0) null else ScreenMode.entries[next - 1]) }
                                }
                                11 -> {
                                    val total = OverlayVisibilityMode.entries.size + 1
                                    val idx = if (!p.enabled || p.overlayMode == null) 0 else p.overlayMode.ordinal + 1
                                    val next = (idx + 1) % total
                                    updateProfile { it.copy(overlayMode = if (next == 0) null else OverlayVisibilityMode.entries[next - 1]) }
                                }
                                12 -> {
                                    val idx = if (!p.enabled || p.stickDeadzone == null) 0
                                    else DZ_VALUES.indexOfFirst { it != null && abs(it - p.stickDeadzone) < 0.02f }.coerceAtLeast(0)
                                    updateProfile { it.copy(stickDeadzone = DZ_VALUES[(idx + 1) % DZ_VALUES.size]) }
                                }
                                13 -> updateProfile { it.copy(gyroEnabled = cycleTriState(if (p.enabled) p.gyroEnabled else null, 1)) }
                                14 -> updateProfile { it.copy(swapNintendoFaceButtons = cycleTriState(if (p.enabled) p.swapNintendoFaceButtons else null, 1)) }
                                15 -> {
                                    onResetProfile()
                                    focusedRow = 2
                                }
                            }
                        }
                        GamePageTab.DRIVERS -> {
                            val maintRow = 5 + curDrivers.size
                            when {
                                focusedRow == 2 -> if (focusedCol == 0) onOpenDriverDownloaderClick() else onInstallDriverZipClick()
                                focusedRow == 3 -> updateProfile { it.copy(driverOverride = null) }
                                focusedRow == 4 -> updateProfile { it.copy(driverOverride = "") }
                                focusedRow in 5 until maintRow -> {
                                    curDrivers.getOrNull(focusedRow - 5)?.let { drv ->
                                        updateProfile { it.copy(driverOverride = drv.folderName) }
                                    }
                                }
                                focusedRow == maintRow -> if (focusedCol == 0) onClearGameShaderCacheClick() else onChangeBuildLocationClick()
                            }
                        }
                    }
                }
            }
        }
    }

    val globalDriverLabel = remember(globalSettings.selectedDriverFolder, installedDrivers) {
        if (globalSettings.selectedDriverFolder.isBlank()) "System Vulkan"
        else installedDrivers.firstOrNull { it.folderName == globalSettings.selectedDriverFolder }?.label
            ?: globalSettings.selectedDriverFolder
    }
    val effectiveDriverLabel = remember(profile, globalDriverLabel, installedDrivers) {
        if (!profile.enabled || profile.driverOverride == null) "$globalDriverLabel (Global)"
        else if (profile.driverOverride.isBlank()) "System Vulkan"
        else installedDrivers.firstOrNull { it.folderName == profile.driverOverride }?.label ?: profile.driverOverride
    }
    val effectiveRes = if (profile.enabled) (profile.resolutionScale ?: globalSettings.resolutionScale) else globalSettings.resolutionScale
    val effectiveFrameGen = if (profile.enabled) profile.frameGenMode else globalFrameGen
    val effectiveFpsCap = if (profile.enabled) profile.fpsCap else FpsCapMode.NATIVE
    val effectiveScreenMode = if (profile.enabled) (profile.screenMode ?: globalSettings.screenMode) else globalSettings.screenMode
    val effectiveAsyncShaders = if (profile.enabled) profile.asyncShaderCompile else globalAsyncShaders

    val latestLogSubtitle = remember(capturedLogs) {
        val newest = capturedLogs.firstOrNull()
        if (newest != null) {
            "Newest Launch • ${newest.displayTime} (${capturedLogs.size} captured)"
        } else {
            "No saved launches yet — tap to share live diagnostic log"
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {
        // 1. Bespoke Wii / Wii U Floating Sheet Hero Header
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(bannerStart, bannerEnd.copy(alpha = 0.88f))))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (isLandscape) 20.dp else 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                // Status Badges + Guaranteed Close (x) Button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        ConsoleStatusPill(
                            text = if (game.isBuilt) "Built" else "Needs Build",
                            accentColor = if (game.isBuilt) UNativeAccentGreen else UNativeAmber
                        )
                        if (game.isBuilt && profile.enabled) ConsoleStatusPill("Custom Profile", palette.accentPrimary)
                        if (game.hasUpdate) ConsoleStatusPill("Update", UNativeCyan)
                        if (game.hasDlc) ConsoleStatusPill("DLC", UNativeViolet)
                    }

                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .explicitBreathingCursor(
                                active = !game.isBuilt && focusedRow == 4,
                                cornerRadius = 10.dp,
                                scaleWhenActive = 1.05f
                            )
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.glassCard.copy(alpha = 0.90f))
                            .border(1.dp, palette.glassBorder, RoundedCornerShape(10.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onBackClick
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = palette.textPrimary, modifier = Modifier.size(18.dp))
                    }
                }

                // Hero Game Identity + Primary CTAs
                if (isLandscape) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(15.dp)
                    ) {
                        GameHeroArtwork(game = game, sizeDp = 78)

                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = game.titleName,
                                fontSize = 19.sp,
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
                                fontSize = 11.5.sp,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Rounded.Schedule, null, tint = palette.accentPrimary, modifier = Modifier.size(13.dp))
                                Text(
                                    text = "${PlaytimeStore.formatPlaytime(playtimeStats?.totalSeconds ?: 0L)}  •  ${PlaytimeStore.formatRelativeLastPlayed(playtimeStats?.lastPlayedEpochMs ?: 0L)}",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = palette.textSecondary
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (game.isBuilt) {
                                GameMenuButton(
                                    text = if (isBuilding) "Loading..." else "Play Game",
                                    isPrimary = true,
                                    accentColor = UNativeAccentGreen,
                                    focused = focusedRow == 0 && focusedCol == 0,
                                    enabled = !isBuilding,
                                    onClick = {
                                        focusedRow = 0; focusedCol = 0
                                        onPlayClick()
                                    },
                                    icon = Icons.Rounded.PlayArrow
                                )
                                GameMenuButton(
                                    text = "Rebuild",
                                    isPrimary = false,
                                    focused = focusedRow == 0 && focusedCol == 1,
                                    enabled = !isBuilding,
                                    onClick = {
                                        focusedRow = 0; focusedCol = 1
                                        onBuildClick()
                                    },
                                    icon = Icons.Rounded.Build
                                )
                            } else {
                                GameMenuButton(
                                    text = if (isBuilding) "Loading..." else "Play Direct",
                                    isPrimary = true,
                                    accentColor = UNativeAccentGreen,
                                    focused = focusedRow == 0 && focusedCol == 0,
                                    enabled = !isBuilding,
                                    onClick = {
                                        focusedRow = 0; focusedCol = 0
                                        onPlayClick()
                                    },
                                    icon = Icons.Rounded.PlayArrow
                                )
                                GameMenuButton(
                                    text = if (isBuilding) "Building..." else "Build",
                                    isPrimary = false,
                                    accentColor = palette.accentPrimary,
                                    focused = focusedRow == 0 && focusedCol == 1,
                                    enabled = !isBuilding,
                                    onClick = {
                                        focusedRow = 0; focusedCol = 1
                                        onBuildClick()
                                    },
                                    icon = Icons.Rounded.Build
                                )
                            }
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(13.dp)
                        ) {
                            GameHeroArtwork(game = game, sizeDp = 66)
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = game.titleName,
                                    fontSize = 17.sp,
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
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (game.isBuilt) {
                                GameMenuButton(
                                    text = if (isBuilding) "Loading..." else "Play Game",
                                    isPrimary = true,
                                    accentColor = UNativeAccentGreen,
                                    focused = focusedRow == 0 && focusedCol == 0,
                                    enabled = !isBuilding,
                                    onClick = { focusedRow = 0; focusedCol = 0; onPlayClick() },
                                    icon = Icons.Rounded.PlayArrow,
                                    modifier = Modifier.weight(1f)
                                )
                                GameMenuButton(
                                    text = "Rebuild",
                                    isPrimary = false,
                                    focused = focusedRow == 0 && focusedCol == 1,
                                    enabled = !isBuilding,
                                    onClick = { focusedRow = 0; focusedCol = 1; onBuildClick() },
                                    icon = Icons.Rounded.Build
                                )
                            } else {
                                GameMenuButton(
                                    text = if (isBuilding) "Loading..." else "Play Direct",
                                    isPrimary = true,
                                    accentColor = UNativeAccentGreen,
                                    focused = focusedRow == 0 && focusedCol == 0,
                                    enabled = !isBuilding,
                                    onClick = { focusedRow = 0; focusedCol = 0; onPlayClick() },
                                    icon = Icons.Rounded.PlayArrow,
                                    modifier = Modifier.weight(1f)
                                )
                                GameMenuButton(
                                    text = if (isBuilding) "Building..." else "Build",
                                    isPrimary = false,
                                    accentColor = palette.accentPrimary,
                                    focused = focusedRow == 0 && focusedCol == 1,
                                    enabled = !isBuilding,
                                    onClick = { focusedRow = 0; focusedCol = 1; onBuildClick() },
                                    icon = Icons.Rounded.Build
                                )
                            }
                        }
                    }
                }

                // Built-Game Sub-Tabs Segmented Bar (Row 1 — Left/Right or L1/R1 switches!)
                if (game.isBuilt) {
                    val tabTrackShape = RoundedCornerShape(12.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .explicitBreathingCursor(
                                active = focusedRow == 1,
                                cornerRadius = 12.dp,
                                scaleWhenActive = 1.012f
                            )
                            .clip(tabTrackShape)
                            .background(palette.glassCardSubtle.copy(alpha = 0.85f))
                            .border(1.dp, palette.glassBorder, tabTrackShape)
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        GamePageTab.entries.forEach { tab ->
                            val selected = activeTab == tab
                            val pillShape = RoundedCornerShape(9.dp)
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(pillShape)
                                    .background(if (selected) palette.glassCardElevated else Color.Transparent)
                                    .then(if (selected) Modifier.border(1.dp, palette.accentPrimary.copy(alpha = 0.55f), pillShape) else Modifier)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = {
                                            activeTab = tab
                                            focusedRow = 1
                                        }
                                    )
                                    .padding(vertical = 8.dp, horizontal = 8.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = null,
                                    tint = if (selected) palette.accentPrimary else palette.textSecondary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = tab.label,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) palette.textPrimary else palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = palette.divider)

        // 2. Scrollable Controller-Driven Content Stage
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(horizontal = if (isLandscape) 20.dp else 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!game.isBuilt) {
                val folderName = remember(game.titleName, game.titleId) {
                    StorageManager.sanitizeGameFolderName(game.titleName, game.titleId)
                }
                val packageContents = buildList {
                    add("Base Game")
                    if (game.hasUpdate) add("Update")
                    if (game.hasDlc) add("DLC")
                }.joinToString(" + ")

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.glassCardSubtle)
                        .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Ready to Build or Play Direct", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                    Text(
                        text = "Launch directly from the .wua archive with Play Direct, or Build once into a standalone folder to unlock full Per-Game Profiles, Frame Generation, and GPU Drivers.",
                        fontSize = 12.5.sp,
                        color = palette.textSecondary,
                        lineHeight = 18.sp
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GameSpecBox("Package", packageContents, Modifier.weight(1f))
                        GameSpecBox("Executable", game.mainRpx.ifBlank { "Auto RPX" }, Modifier.weight(1f))
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GameSpecBox("Title ID", game.titleId.ifBlank { "Unknown" }, Modifier.weight(1f))
                        GameSpecBox("Product Code", game.productCode.ifBlank { "WUP" }, Modifier.weight(1f))
                    }
                }

                // Row 1: Play Direct (Skip Game Menu on A / Tap)
                GameMenuToggleRow(
                    title = "Play Direct from Library",
                    subtitle = if (profile.playDirect) {
                        "Pressing A on this game launches directly from .wua (press Y for this menu)"
                    } else {
                        "When enabled, pressing A launches directly without opening this menu"
                    },
                    checked = profile.playDirect,
                    focused = focusedRow == 1,
                    onToggle = {
                        focusedRow = 1
                        onProfileChanged(profile.copy(playDirect = !profile.playDirect))
                    },
                    modifier = Modifier.onGloballyPositioned { rowYMap[1] = it.positionInParent().y.roundToInt() }
                )

                // Row 2: Change Builds & Saves Output Folder
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { rowYMap[2] = it.positionInParent().y.roundToInt() }
                        .explicitBreathingCursor(active = focusedRow == 2, cornerRadius = 14.dp, scaleWhenActive = 1.015f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.glassCardSubtle)
                        .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { focusedRow = 2; onChangeBuildLocationClick() }
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f).padding(end = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Rounded.SdStorage, null, tint = palette.accentPrimary, modifier = Modifier.size(19.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Builds & Saves Folders", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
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
                    Text("Change", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = palette.accentPrimary)
                }

                // Row 3: Share Latest Launch Log (Peanuts-Native style per-game launch log picker!)
                GameMenuActionRow(
                    title = "Share Launch Log",
                    subtitle = latestLogSubtitle,
                    icon = Icons.Rounded.Share,
                    focused = focusedRow == 3,
                    onClick = {
                        focusedRow = 3
                        logPickerIndex = 0
                        showLogPicker = true
                    },
                    modifier = Modifier.onGloballyPositioned { rowYMap[3] = it.positionInParent().y.roundToInt() }
                )
            } else {
                AnimatedContent(
                    targetState = activeTab,
                    transitionSpec = { fadeIn(tween(130)) togetherWith fadeOut(tween(90)) },
                    label = "gameMenuTabContent"
                ) { tab ->
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        when (tab) {
                            GamePageTab.OVERVIEW -> {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    GameSpecBox("Playtime", PlaytimeStore.formatPlaytime(playtimeStats?.totalSeconds ?: 0L), Modifier.weight(1f), centered = true)
                                    GameSpecBox("Sessions", "${playtimeStats?.sessionCount ?: 0}", Modifier.weight(1f), centered = true)
                                    GameSpecBox("Last Played", PlaytimeStore.formatRelativeLastPlayed(playtimeStats?.lastPlayedEpochMs ?: 0L), Modifier.weight(1f), centered = true)
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    GameSpecBox("GPU Driver", effectiveDriverLabel, Modifier.weight(1f))
                                    GameSpecBox("Resolution", "${"%.2f".format(effectiveRes)}x", Modifier.weight(1f))
                                    GameSpecBox("Frame Gen", effectiveFrameGen.shortLabel, Modifier.weight(1f))
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    GameSpecBox("FPS Cap", effectiveFpsCap.shortLabel, Modifier.weight(1f))
                                    GameSpecBox("Display", effectiveScreenMode.shortLabel, Modifier.weight(1f))
                                    GameSpecBox("Async Shaders", if (effectiveAsyncShaders) "On" else "Off", Modifier.weight(1f))
                                }
                                if (latestBuildEntry != null && latestBuildEntry.success) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        GameSpecBox("PPC Decode", "${"%.1f".format(latestBuildEntry.decodeCoveragePercent)}%", Modifier.weight(1f))
                                        GameSpecBox("ARM64 Blocks", "${latestBuildEntry.nativeArm64Blocks}", Modifier.weight(1f))
                                        GameSpecBox("Functions", "${latestBuildEntry.functions}", Modifier.weight(1f))
                                    }
                                }

                                // Row 2: Customize Per-Game Settings shortcut
                                GameMenuActionRow(
                                    title = "Per-Game Settings & Frame Gen",
                                    subtitle = if (profile.enabled) "Custom profile active for this title" else "Using global defaults — customize anytime",
                                    icon = Icons.Rounded.Tune,
                                    focused = focusedRow == 2,
                                    onClick = { activeTab = GamePageTab.SETTINGS; focusedRow = 2 },
                                    modifier = Modifier.onGloballyPositioned { rowYMap[2] = it.positionInParent().y.roundToInt() }
                                )
                                // Row 3: Drivers & Storage shortcut
                                GameMenuActionRow(
                                    title = "GPU Drivers & Storage",
                                    subtitle = "Driver: $effectiveDriverLabel",
                                    icon = Icons.Rounded.Memory,
                                    focused = focusedRow == 3,
                                    onClick = { activeTab = GamePageTab.DRIVERS; focusedRow = 2 },
                                    modifier = Modifier.onGloballyPositioned { rowYMap[3] = it.positionInParent().y.roundToInt() }
                                )
                                // Row 4: Share Latest Launch Log picker
                                GameMenuActionRow(
                                    title = "Share Launch Log",
                                    subtitle = latestLogSubtitle,
                                    icon = Icons.Rounded.Share,
                                    focused = focusedRow == 4,
                                    onClick = {
                                        focusedRow = 4
                                        logPickerIndex = 0
                                        showLogPicker = true
                                    },
                                    modifier = Modifier.onGloballyPositioned { rowYMap[4] = it.positionInParent().y.roundToInt() }
                                )
                            }

                            GamePageTab.SETTINGS -> {
                                // Row 2: Master Custom Profile Switch
                                GameMenuToggleRow(
                                    title = "Use Custom Profile for This Game",
                                    subtitle = if (profile.enabled) "Overrides below apply only to this game" else "Adjust any setting below to enable custom profile",
                                    checked = profile.enabled,
                                    focused = focusedRow == 2,
                                    onToggle = { focusedRow = 2; onProfileChanged(profile.copy(enabled = !profile.enabled)) },
                                    modifier = Modifier.onGloballyPositioned { rowYMap[2] = it.positionInParent().y.roundToInt() }
                                )

                                // Row 3: Frame Generation
                                val dispFg = if (profile.enabled) profile.frameGenMode else globalFrameGen
                                GameMenuCycleRow(
                                    title = "Frame Generation",
                                    subtitle = dispFg.description,
                                    valueText = dispFg.shortLabel,
                                    focused = focusedRow == 3,
                                    onPrev = {
                                        focusedRow = 3
                                        val all = FrameGenMode.entries
                                        updateProfile { it.copy(frameGenMode = all[(dispFg.ordinal - 1 + all.size) % all.size]) }
                                    },
                                    onNext = {
                                        focusedRow = 3
                                        val all = FrameGenMode.entries
                                        updateProfile { it.copy(frameGenMode = all[(dispFg.ordinal + 1) % all.size]) }
                                    },
                                    modifier = Modifier.onGloballyPositioned { rowYMap[3] = it.positionInParent().y.roundToInt() }
                                )

                                // Row 4: FPS Cap
                                val dispCap = if (profile.enabled) profile.fpsCap else FpsCapMode.NATIVE
                                GameMenuCycleRow(
                                    title = "Frame Rate Limit",
                                    subtitle = dispCap.label,
                                    valueText = dispCap.shortLabel,
                                    focused = focusedRow == 4,
                                    onPrev = {
                                        focusedRow = 4
                                        val all = FpsCapMode.entries
                                        updateProfile { it.copy(fpsCap = all[(dispCap.ordinal - 1 + all.size) % all.size]) }
                                    },
                                    onNext = {
                                        focusedRow = 4
                                        val all = FpsCapMode.entries
                                        updateProfile { it.copy(fpsCap = all[(dispCap.ordinal + 1) % all.size]) }
                                    },
                                    modifier = Modifier.onGloballyPositioned { rowYMap[4] = it.positionInParent().y.roundToInt() }
                                )

                                // Row 5: Resolution Scale
                                val resIdx = if (!profile.enabled || profile.resolutionScale == null) 0
                                else RES_VALUES.indexOfFirst { it != null && abs(it - profile.resolutionScale) < 0.05f }.coerceAtLeast(0)
                                GameMenuCycleRow(
                                    title = "Internal Resolution Scale",
                                    subtitle = "Global default: ${"%.2f".format(globalSettings.resolutionScale)}x",
                                    valueText = RES_LABELS[resIdx],
                                    focused = focusedRow == 5,
                                    onPrev = {
                                        focusedRow = 5
                                        updateProfile { it.copy(resolutionScale = RES_VALUES[(resIdx - 1 + RES_VALUES.size) % RES_VALUES.size]) }
                                    },
                                    onNext = {
                                        focusedRow = 5
                                        updateProfile { it.copy(resolutionScale = RES_VALUES[(resIdx + 1) % RES_VALUES.size]) }
                                    },
                                    modifier = Modifier.onGloballyPositioned { rowYMap[5] = it.positionInParent().y.roundToInt() }
                                )

                                // Row 6: V-Sync
                                val vsyncVal = if (profile.enabled) profile.vsyncEnabled else null
                                GameMenuCycleRow(
                                    title = "V-Sync Frame Pacing",
                                    subtitle = "Global: ${if (globalSettings.vsyncEnabled) "On" else "Off"}",
                                    valueText = triStateLabel(vsyncVal),
                                    focused = focusedRow == 6,
                                    onPrev = { focusedRow = 6; updateProfile { it.copy(vsyncEnabled = cycleTriState(vsyncVal, -1)) } },
                                    onNext = { focusedRow = 6; updateProfile { it.copy(vsyncEnabled = cycleTriState(vsyncVal, 1)) } },
                                    modifier = Modifier.onGloballyPositioned { rowYMap[6] = it.positionInParent().y.roundToInt() }
                                )

                                // Row 7: Async Shader Compilation
                                val asyncVal = if (profile.enabled) profile.asyncShaderCompile else globalAsyncShaders
                                GameMenuToggleRow(
                                    title = "Async Shader Compilation",
                                    subtitle = "Compiles Vulkan pipelines asynchronously to reduce hitching",
                                    checked = asyncVal,
                                    focused = focusedRow == 7,
                                    onToggle = { focusedRow = 7; updateProfile { it.copy(asyncShaderCompile = !asyncVal) } },
                                    modifier = Modifier.onGloballyPositioned { rowYMap[7] = it.positionInParent().y.roundToInt() }
                                )

                                // Row 8: Adreno BCn Patch
                                val bcnVal = if (profile.enabled) profile.patchBcnTextures else null
                                GameMenuCycleRow(
                                    title = "Adreno BCn Texture Patch",
                                    subtitle = "Global: ${if (globalSettings.patchBcnTextures) "On" else "Off"}",
                                    valueText = triStateLabel(bcnVal),
                                    focused = focusedRow == 8,
                                    onPrev = { focusedRow = 8; updateProfile { it.copy(patchBcnTextures = cycleTriState(bcnVal, -1)) } },
                                    onNext = { focusedRow = 8; updateProfile { it.copy(patchBcnTextures = cycleTriState(bcnVal, 1)) } },
                                    modifier = Modifier.onGloballyPositioned { rowYMap[8] = it.positionInParent().y.roundToInt() }
                                )

                                // Row 9: Performance HUD
                                val hudVal = if (profile.enabled) profile.showPerfHud else null
                                GameMenuCycleRow(
                                    title = "In-Game Performance HUD",
                                    subtitle = "Global: ${if (globalSettings.showPerfHud) "On" else "Off"}",
                                    valueText = triStateLabel(hudVal),
                                    focused = focusedRow == 9,
                                    onPrev = { focusedRow = 9; updateProfile { it.copy(showPerfHud = cycleTriState(hudVal, -1)) } },
                                    onNext = { focusedRow = 9; updateProfile { it.copy(showPerfHud = cycleTriState(hudVal, 1)) } },
                                    modifier = Modifier.onGloballyPositioned { rowYMap[9] = it.positionInParent().y.roundToInt() }
                                )

                                // Row 10: Display Mode
                                val scrIdx = if (!profile.enabled || profile.screenMode == null) 0 else profile.screenMode.ordinal + 1
                                val scrLabels = listOf("Global") + ScreenMode.entries.map { it.shortLabel }
                                GameMenuCycleRow(
                                    title = "Display Mode",
                                    subtitle = "Global: ${globalSettings.screenMode.label}",
                                    valueText = scrLabels[scrIdx],
                                    focused = focusedRow == 10,
                                    onPrev = {
                                        focusedRow = 10
                                        val next = (scrIdx - 1 + scrLabels.size) % scrLabels.size
                                        updateProfile { it.copy(screenMode = if (next == 0) null else ScreenMode.entries[next - 1]) }
                                    },
                                    onNext = {
                                        focusedRow = 10
                                        val next = (scrIdx + 1) % scrLabels.size
                                        updateProfile { it.copy(screenMode = if (next == 0) null else ScreenMode.entries[next - 1]) }
                                    },
                                    modifier = Modifier.onGloballyPositioned { rowYMap[10] = it.positionInParent().y.roundToInt() }
                                )

                                // Row 11: On-Screen Touch Controls
                                val ovIdx = if (!profile.enabled || profile.overlayMode == null) 0 else profile.overlayMode.ordinal + 1
                                val ovLabels = listOf("Global") + OverlayVisibilityMode.entries.map { it.shortLabel }
                                GameMenuCycleRow(
                                    title = "On-Screen Touch Controls",
                                    subtitle = "Global: ${globalSettings.overlayMode.shortLabel}",
                                    valueText = ovLabels[ovIdx],
                                    focused = focusedRow == 11,
                                    onPrev = {
                                        focusedRow = 11
                                        val next = (ovIdx - 1 + ovLabels.size) % ovLabels.size
                                        updateProfile { it.copy(overlayMode = if (next == 0) null else OverlayVisibilityMode.entries[next - 1]) }
                                    },
                                    onNext = {
                                        focusedRow = 11
                                        val next = (ovIdx + 1) % ovLabels.size
                                        updateProfile { it.copy(overlayMode = if (next == 0) null else OverlayVisibilityMode.entries[next - 1]) }
                                    },
                                    modifier = Modifier.onGloballyPositioned { rowYMap[11] = it.positionInParent().y.roundToInt() }
                                )

                                // Row 12: Stick Deadzone
                                val dzIdx = if (!profile.enabled || profile.stickDeadzone == null) 0
                                else DZ_VALUES.indexOfFirst { it != null && abs(it - profile.stickDeadzone) < 0.02f }.coerceAtLeast(0)
                                GameMenuCycleRow(
                                    title = "Analog Stick Deadzone",
                                    subtitle = "Global: ${(globalSettings.stickDeadzone * 100).toInt()}%",
                                    valueText = DZ_LABELS[dzIdx],
                                    focused = focusedRow == 12,
                                    onPrev = {
                                        focusedRow = 12
                                        updateProfile { it.copy(stickDeadzone = DZ_VALUES[(dzIdx - 1 + DZ_VALUES.size) % DZ_VALUES.size]) }
                                    },
                                    onNext = {
                                        focusedRow = 12
                                        updateProfile { it.copy(stickDeadzone = DZ_VALUES[(dzIdx + 1) % DZ_VALUES.size]) }
                                    },
                                    modifier = Modifier.onGloballyPositioned { rowYMap[12] = it.positionInParent().y.roundToInt() }
                                )

                                // Row 13: Gyroscope
                                val gyroVal = if (profile.enabled) profile.gyroEnabled else null
                                GameMenuCycleRow(
                                    title = "Device Gyroscope Motion",
                                    subtitle = "Global: ${if (globalSettings.gyroEnabled) "On" else "Off"}",
                                    valueText = triStateLabel(gyroVal),
                                    focused = focusedRow == 13,
                                    onPrev = { focusedRow = 13; updateProfile { it.copy(gyroEnabled = cycleTriState(gyroVal, -1)) } },
                                    onNext = { focusedRow = 13; updateProfile { it.copy(gyroEnabled = cycleTriState(gyroVal, 1)) } },
                                    modifier = Modifier.onGloballyPositioned { rowYMap[13] = it.positionInParent().y.roundToInt() }
                                )

                                // Row 14: Nintendo Face Buttons
                                val faceVal = if (profile.enabled) profile.swapNintendoFaceButtons else null
                                GameMenuCycleRow(
                                    title = "Nintendo Face Button Layout",
                                    subtitle = "Global: ${if (globalSettings.swapNintendoFaceButtons) "On" else "Off"}",
                                    valueText = triStateLabel(faceVal),
                                    focused = focusedRow == 14,
                                    onPrev = { focusedRow = 14; updateProfile { it.copy(swapNintendoFaceButtons = cycleTriState(faceVal, -1)) } },
                                    onNext = { focusedRow = 14; updateProfile { it.copy(swapNintendoFaceButtons = cycleTriState(faceVal, 1)) } },
                                    modifier = Modifier.onGloballyPositioned { rowYMap[14] = it.positionInParent().y.roundToInt() }
                                )

                                // Row 15: Reset Profile
                                if (profile.enabled) {
                                    GameMenuActionRow(
                                        title = "Reset Profile to Global Defaults",
                                        subtitle = "Clears all custom overrides for this game",
                                        icon = Icons.Rounded.RestartAlt,
                                        focused = focusedRow == 15,
                                        onClick = { onResetProfile(); focusedRow = 2 },
                                        modifier = Modifier.onGloballyPositioned { rowYMap[15] = it.positionInParent().y.roundToInt() }
                                    )
                                }
                            }

                            GamePageTab.DRIVERS -> {
                                val effectiveOverride = if (profile.enabled) profile.driverOverride else null
                                val folderName = remember(game.titleName, game.titleId) {
                                    StorageManager.sanitizeGameFolderName(game.titleName, game.titleId)
                                }

                                // Row 2: Download Drivers | Install .zip
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onGloballyPositioned { rowYMap[2] = it.positionInParent().y.roundToInt() },
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    GameMenuButton(
                                        text = "Download Drivers",
                                        isPrimary = true,
                                        accentColor = palette.accentPrimary,
                                        focused = focusedRow == 2 && focusedCol == 0,
                                        onClick = { focusedRow = 2; focusedCol = 0; onOpenDriverDownloaderClick() },
                                        icon = Icons.Rounded.CloudDownload,
                                        modifier = Modifier.weight(1f)
                                    )
                                    GameMenuButton(
                                        text = "Install .zip",
                                        isPrimary = false,
                                        focused = focusedRow == 2 && focusedCol == 1,
                                        onClick = { focusedRow = 2; focusedCol = 1; onInstallDriverZipClick() },
                                        icon = Icons.Rounded.Add,
                                        modifier = Modifier.weight(1f)
                                    )
                                }

                                // Row 3: Follow Global Driver
                                GameMenuRadioRow(
                                    title = "Follow Global Driver",
                                    subtitle = "Currently: $globalDriverLabel",
                                    selected = effectiveOverride == null,
                                    focused = focusedRow == 3,
                                    onClick = { focusedRow = 3; updateProfile { it.copy(driverOverride = null) } },
                                    modifier = Modifier.onGloballyPositioned { rowYMap[3] = it.positionInParent().y.roundToInt() }
                                )

                                // Row 4: System Vulkan
                                GameMenuRadioRow(
                                    title = "System Vulkan Driver (Default)",
                                    subtitle = "Built-in device GPU driver",
                                    selected = effectiveOverride == "",
                                    focused = focusedRow == 4,
                                    onClick = { focusedRow = 4; updateProfile { it.copy(driverOverride = "") } },
                                    modifier = Modifier.onGloballyPositioned { rowYMap[4] = it.positionInParent().y.roundToInt() }
                                )

                                // Row 5..: Installed Turnip Drivers
                                installedDrivers.forEachIndexed { idx, drv ->
                                    val rowIdx = 5 + idx
                                    GameMenuRadioRow(
                                        title = drv.label,
                                        subtitle = listOf(drv.vendor, drv.libraryName).filter { it.isNotBlank() }.joinToString(" • "),
                                        selected = effectiveOverride == drv.folderName,
                                        focused = focusedRow == rowIdx,
                                        onClick = { focusedRow = rowIdx; updateProfile { it.copy(driverOverride = drv.folderName) } },
                                        modifier = Modifier.onGloballyPositioned { rowYMap[rowIdx] = it.positionInParent().y.roundToInt() }
                                    )
                                }

                                HorizontalDivider(color = palette.divider, modifier = Modifier.padding(vertical = 2.dp))

                                Text(
                                    text = "Build: $buildLocationPath/$folderName" +
                                        if (savesLocationPath.isNotBlank()) "\nSaves: $savesLocationPath/$folderName" else "",
                                    fontSize = 11.sp,
                                    color = palette.textSecondary,
                                    lineHeight = 16.sp
                                )

                                val maintRow = 5 + installedDrivers.size
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onGloballyPositioned { rowYMap[maintRow] = it.positionInParent().y.roundToInt() },
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    GameMenuButton(
                                        text = "Clear Shaders",
                                        isPrimary = false,
                                        focused = focusedRow == maintRow && focusedCol == 0,
                                        onClick = { focusedRow = maintRow; focusedCol = 0; onClearGameShaderCacheClick() },
                                        icon = Icons.Rounded.DeleteSweep,
                                        modifier = Modifier.weight(1f)
                                    )
                                    GameMenuButton(
                                        text = "Change Storage",
                                        isPrimary = false,
                                        focused = focusedRow == maintRow && focusedCol == 1,
                                        onClick = { focusedRow = maintRow; focusedCol = 1; onChangeBuildLocationClick() },
                                        icon = Icons.Rounded.SdStorage,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }

    // Peanuts-Native-style Floating Launch Log Picker Overlay (Choose "Newest Launch" or any previous launch)
    if (showLogPicker) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = if (palette.isDark) 0.68f else 0.44f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { showLogPicker = false }
                ),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(min = 300.dp, max = 500.dp)
                    .fillMaxWidth(0.90f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(palette.glassCardElevated)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(16.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Share Launch Log",
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary
                        )
                        Text(
                            text = "Select a captured launch for ${game.titleName}",
                            fontSize = 11.5.sp,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.glassCard)
                            .border(1.dp, palette.glassBorder, RoundedCornerShape(8.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { showLogPicker = false }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = palette.textPrimary, modifier = Modifier.size(16.dp))
                    }
                }

                HorizontalDivider(color = palette.divider)

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    capturedLogs.forEachIndexed { idx, entry ->
                        val isNewest = idx == 0
                        val label = if (isNewest) "Newest Launch" else "Previous Launch #${idx + 1}"
                        val isFocused = logPickerIndex == idx
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .explicitBreathingCursor(active = isFocused, cornerRadius = 12.dp, scaleWhenActive = 1.015f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (isNewest) UNativeCyan.copy(alpha = if (palette.isDark) 0.14f else 0.10f)
                                    else palette.glassCardSubtle
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (isNewest) UNativeCyan.copy(alpha = 0.45f) else palette.glassBorder,
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {
                                        logPickerIndex = idx
                                        showLogPicker = false
                                        LogShareHelper.shareCapturedLogFile(context, entry.file, game.titleName)
                                    }
                                )
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.textPrimary
                                    )
                                    if (isNewest) {
                                        ConsoleStatusPill("Latest", UNativeCyan)
                                    }
                                }
                                Text(
                                    text = "${entry.displayTime}  •  ${entry.summary}",
                                    fontSize = 11.sp,
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = "Share",
                                tint = if (isNewest) UNativeCyan else palette.accentPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    // Live session fallback row
                    val liveIdx = capturedLogs.size
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .explicitBreathingCursor(active = logPickerIndex == liveIdx, cornerRadius = 12.dp, scaleWhenActive = 1.015f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.glassCardSubtle)
                            .border(1.dp, palette.glassBorder, RoundedCornerShape(12.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {
                                    logPickerIndex = liveIdx
                                    showLogPicker = false
                                    LogShareHelper.shareDiagnosticsLog(context, titleTag = game.titleName)
                                }
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Current Live Session Log",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary
                            )
                            Text(
                                text = "Capture live runtime & app diagnostics right now",
                                fontSize = 11.sp,
                                color = palette.textSecondary
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = "Share live log",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(17.dp)
                        )
                    }

                    // Cancel row (matches controller index = capturedLogs.size + 1)
                    val cancelIdx = capturedLogs.size + 1
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .explicitBreathingCursor(active = logPickerIndex == cancelIdx, cornerRadius = 12.dp, scaleWhenActive = 1.015f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.glassCardSubtle)
                            .border(1.dp, palette.glassBorder, RoundedCornerShape(12.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { showLogPicker = false }
                            )
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Cancel",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textSecondary
                        )
                    }
                }
            }
        }
    }
    }
}

private fun triStateLabel(value: Boolean?): String = when (value) {
    null -> "Global"
    true -> "On"
    false -> "Off"
}

@Composable
private fun GameMenuButton(
    text: String,
    isPrimary: Boolean,
    focused: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accentColor: Color = LocalUNativeColors.current.accentPrimary,
    icon: ImageVector? = null
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(13.dp)
    val bgBrush = if (isPrimary) {
        val top = if (enabled) lerp(accentColor, Color.White, 0.14f) else Color.Gray.copy(alpha = 0.45f)
        val bot = if (enabled) lerp(accentColor, Color.Black, 0.14f) else Color.Gray.copy(alpha = 0.45f)
        Brush.verticalGradient(listOf(top, bot))
    } else {
        Brush.verticalGradient(
            listOf(
                palette.glassCardElevated,
                if (palette.isDark) lerp(palette.glassCard, Color.Black, 0.12f)
                else lerp(palette.glassCard, Color(0xFFE6ECF4), 0.35f)
            )
        )
    }
    val fg = if (isPrimary) Color.White else palette.textPrimary

    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 41.dp)
            .explicitBreathingCursor(active = focused, cornerRadius = 13.dp, scaleWhenActive = 1.028f)
            .clip(shape)
            .background(bgBrush)
            .border(
                width = 1.dp,
                color = if (isPrimary) Color.White.copy(alpha = 0.22f) else palette.glassBorder,
                shape = shape
            )
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 15.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            color = fg,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun GameMenuCycleRow(
    title: String,
    subtitle: String,
    valueText: String,
    focused: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(13.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .explicitBreathingCursor(active = focused, cornerRadius = 13.dp, scaleWhenActive = 1.015f)
            .clip(shape)
            .background(palette.glassCardSubtle)
            .border(1.dp, palette.glassBorder, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onNext
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
            if (subtitle.isNotBlank()) {
                Text(subtitle, fontSize = 11.sp, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onPrev
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.ChevronLeft, null, tint = if (focused) palette.accentPrimary else palette.textMuted, modifier = Modifier.size(18.dp))
            }
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 74.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.glassCardElevated)
                    .border(1.dp, if (focused) palette.accentPrimary.copy(alpha = 0.6f) else palette.glassBorder, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = valueText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (focused) palette.accentPrimary else palette.textPrimary,
                    maxLines = 1
                )
            }
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onNext
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.ChevronRight, null, tint = if (focused) palette.accentPrimary else palette.textMuted, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun GameMenuToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    focused: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(13.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .explicitBreathingCursor(active = focused, cornerRadius = 13.dp, scaleWhenActive = 1.015f)
            .clip(shape)
            .background(palette.glassCardSubtle)
            .border(1.dp, palette.glassBorder, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggle
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
            Text(subtitle, fontSize = 11.sp, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        ConsoleToggleSwitch(checked = checked)
    }
}

@Composable
private fun GameMenuActionRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    focused: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(13.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .explicitBreathingCursor(active = focused, cornerRadius = 13.dp, scaleWhenActive = 1.015f)
            .clip(shape)
            .background(palette.glassCardSubtle)
            .border(1.dp, palette.glassBorder, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f).padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(icon, null, tint = if (focused) palette.accentPrimary else palette.textSecondary, modifier = Modifier.size(18.dp))
            Column {
                Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                Text(subtitle, fontSize = 11.sp, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = if (focused) palette.accentPrimary else palette.textMuted, modifier = Modifier.size(19.dp))
    }
}

@Composable
private fun GameMenuRadioRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    focused: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(13.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .explicitBreathingCursor(active = focused, cornerRadius = 13.dp, scaleWhenActive = 1.015f)
            .clip(shape)
            .background(
                if (selected) palette.accentPrimary.copy(alpha = if (palette.isDark) 0.18f else 0.11f)
                else palette.glassCardSubtle
            )
            .border(
                width = if (selected) 1.4.dp else 1.dp,
                color = if (selected) palette.accentPrimary.copy(alpha = 0.7f) else palette.glassBorder,
                shape = shape
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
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
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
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
            .padding(4.dp)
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
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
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
            .clip(RoundedCornerShape(11.dp))
            .background(palette.glassCardSubtle)
            .border(1.dp, palette.glassBorder, RoundedCornerShape(11.dp))
            .padding(horizontal = 11.dp, vertical = 8.dp),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start
    ) {
        Text(label, fontSize = 10.sp, color = palette.textSecondary, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start
        )
    }
}
