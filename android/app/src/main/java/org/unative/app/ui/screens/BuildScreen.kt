package org.unative.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.unative.app.model.BuildResultInfo
import org.unative.app.model.WuaGameEntry
import org.unative.app.storage.StorageManager
import org.unative.app.ui.components.ConsolePrimaryButton
import org.unative.app.ui.components.ConsoleSecondaryButton
import org.unative.app.ui.components.FloatingSheetHeader
import org.unative.app.ui.components.consoleFocusable
import org.unative.app.ui.state.BuildHistoryEntry
import org.unative.app.ui.state.PlaytimeStore
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeAccentGreen
import org.unative.app.ui.theme.UNativeCoral
import org.unative.app.ui.theme.UNativeCyan
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class BuildTabSection(val label: String) {
    ACTIVE("Active Build"),
    HISTORY("History")
}

internal val AotPipelineStages = listOf(
    "Mount ZArchive" to "Opening .wua package in-place",
    "Unpack RPX / RPL" to "Extracting compressed Cafe OS executables",
    "Analyze PowerPC CFG" to "Discovering functions, jump tables & imports",
    "Compile Native ARM64" to "Translating PowerPC blocks to ARM64 machine code",
    "Pack & Index" to "Writing game-named Builds & Saves folders"
)

@Composable
fun BuildScreen(
    activeBuildGame: WuaGameEntry?,
    buildLocationPath: String,
    savesLocationPath: String = "",
    isBuilding: Boolean,
    elapsedSeconds: Int = 0,
    activeStageIndex: Int = 0,
    buildProgress: Float = 0f,
    buildFilesDone: Long = 0L,
    buildFilesTotal: Long = 0L,
    buildBytesDone: Long = 0L,
    buildBytesTotal: Long = 0L,
    buildDetail: String = "",
    keepAwakeScreenOff: Boolean = true,
    wakeLockHeld: Boolean = false,
    lastResult: BuildResultInfo?,
    diagnosticsText: String,
    allGames: List<WuaGameEntry> = emptyList(),
    buildHistory: List<BuildHistoryEntry> = emptyList(),
    onCloseClick: () -> Unit = {},
    onKeepAwakeScreenOffChanged: (Boolean) -> Unit = {},
    onEnterSleepScreenClick: () -> Unit = {},
    onGoToLibraryClick: () -> Unit = {},
    onChangeBuildLocationClick: () -> Unit = {},
    onRunBuild: (WuaGameEntry) -> Unit = {},
    onLaunchGame: (WuaGameEntry) -> Unit = {},
    onOpenGamePage: (WuaGameEntry) -> Unit = {},
    onRefreshDiagnostics: () -> Unit = {},
    onShareLogsClick: (String?) -> Unit = {},
    onClearHistoryClick: () -> Unit = {}
) {
    val palette = LocalUNativeColors.current
    val config = LocalConfiguration.current
    val isWide = config.screenWidthDp >= 640

    var section by remember { mutableStateOf(BuildTabSection.ACTIVE) }
    var wasBuilding by remember { mutableStateOf(isBuilding) }
    var showDiagnostics by remember { mutableStateOf(false) }
    val initialFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        withFrameNanos {}
        runCatching { initialFocus.requestFocus() }
    }

    // Focus Active Build while running; smoothly switch to History the moment compilation finishes
    LaunchedEffect(isBuilding) {
        if (isBuilding) {
            section = BuildTabSection.ACTIVE
        } else if (wasBuilding && buildHistory.isNotEmpty()) {
            section = BuildTabSection.HISTORY
        }
        wasBuilding = isBuilding
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown) {
                    when (ev.key) {
                        Key.ButtonL1, Key.ButtonR1 -> {
                            section = if (section == BuildTabSection.ACTIVE) BuildTabSection.HISTORY else BuildTabSection.ACTIVE
                            true
                        }
                        else -> false
                    }
                } else false
            }
    ) {
        // Floating Sheet Header with integrated section switcher & close button
        FloatingSheetHeader(
            title = "AOT Builds",
            subtitle = if (isBuilding && activeBuildGame != null) {
                "Compiling ${activeBuildGame.titleName}"
            } else {
                "${buildHistory.count { it.success }} compiled  •  Background screen-off ready"
            },
            onClose = onCloseClick,
            trailingContent = {
                ConsoleSecondaryButton(
                    text = "Share Log",
                    onClick = { onShareLogsClick(activeBuildGame?.titleName ?: buildHistory.firstOrNull()?.titleName) },
                    leadingIcon = { Icon(Icons.Rounded.Share, null, Modifier.size(14.dp)) }
                )
            }
        )

        // Sub-Tab Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ConsoleSecondaryButton(
                text = if (isBuilding) "Active • Running" else BuildTabSection.ACTIVE.label,
                selected = section == BuildTabSection.ACTIVE,
                onClick = { section = BuildTabSection.ACTIVE },
                modifier = Modifier.focusRequester(initialFocus),
                leadingIcon = { Icon(Icons.Rounded.Memory, null, Modifier.size(15.dp)) }
            )
            ConsoleSecondaryButton(
                text = "${BuildTabSection.HISTORY.label} (${buildHistory.size})",
                selected = section == BuildTabSection.HISTORY,
                onClick = { section = BuildTabSection.HISTORY },
                leadingIcon = { Icon(Icons.Rounded.History, null, Modifier.size(15.dp)) }
            )
        }

        Spacer(Modifier.height(6.dp))
        HorizontalDivider(color = palette.divider)

        // Scrollable Sheet Content
        AnimatedContent(
            targetState = section,
            transitionSpec = { fadeIn(tween(140)) togetherWith fadeOut(tween(100)) },
            label = "buildSectionFade",
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) { curSection ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (curSection == BuildTabSection.ACTIVE) {
                    if (isBuilding && activeBuildGame != null) {
                        ActiveBuildWorkbench(
                            game = activeBuildGame,
                            isWide = isWide,
                            elapsedSeconds = elapsedSeconds,
                            activeStageIndex = activeStageIndex,
                            buildProgress = buildProgress,
                            buildFilesDone = buildFilesDone,
                            buildFilesTotal = buildFilesTotal,
                            buildBytesDone = buildBytesDone,
                            buildBytesTotal = buildBytesTotal,
                            buildDetail = buildDetail,
                            keepAwakeScreenOff = keepAwakeScreenOff,
                            wakeLockHeld = wakeLockHeld,
                            buildLocationPath = buildLocationPath,
                            savesLocationPath = savesLocationPath,
                            onKeepAwakeScreenOffChanged = onKeepAwakeScreenOffChanged,
                            onEnterSleepScreenClick = onEnterSleepScreenClick
                        )
                    } else {
                        IdleBuildWorkbench(
                            buildHistoryCount = buildHistory.size,
                            keepAwakeScreenOff = keepAwakeScreenOff,
                            buildLocationPath = buildLocationPath,
                            savesLocationPath = savesLocationPath,
                            onKeepAwakeScreenOffChanged = onKeepAwakeScreenOffChanged,
                            onGoToLibraryClick = onGoToLibraryClick,
                            onViewHistoryClick = { section = BuildTabSection.HISTORY },
                            onChangeBuildLocationClick = onChangeBuildLocationClick
                        )
                    }

                    // Collapsible Diagnostics Console
                    DiagnosticsCollapsiblePanel(
                        expanded = showDiagnostics,
                        diagnosticsText = diagnosticsText,
                        onToggle = { showDiagnostics = !showDiagnostics },
                        onRefresh = onRefreshDiagnostics,
                        onShare = { onShareLogsClick(activeBuildGame?.titleName ?: lastResult?.titleName) }
                    )
                } else {
                    BuildHistorySection(
                        history = buildHistory,
                        allGames = allGames,
                        onLaunchGame = onLaunchGame,
                        onOpenGamePage = onOpenGamePage,
                        onRebuildGame = { game ->
                            section = BuildTabSection.ACTIVE
                            onRunBuild(game)
                        },
                        onShareLogForTitle = { name -> onShareLogsClick(name) },
                        onClearHistory = onClearHistoryClick
                    )
                }
            }
        }
    }
}

@Composable
private fun ActiveBuildWorkbench(
    game: WuaGameEntry,
    isWide: Boolean,
    elapsedSeconds: Int,
    activeStageIndex: Int,
    buildProgress: Float,
    buildFilesDone: Long,
    buildFilesTotal: Long,
    buildBytesDone: Long,
    buildBytesTotal: Long,
    buildDetail: String,
    keepAwakeScreenOff: Boolean,
    wakeLockHeld: Boolean,
    buildLocationPath: String,
    savesLocationPath: String,
    onKeepAwakeScreenOffChanged: (Boolean) -> Unit,
    onEnterSleepScreenClick: () -> Unit
) {
    val palette = LocalUNativeColors.current
    val cachedIcon = remember(game.titleId, game.icon) { game.icon?.asImageBitmap() }
    val folderName = remember(game.titleName, game.titleId) {
        StorageManager.sanitizeGameFolderName(game.titleName, game.titleId)
    }
    val clock = "%02d:%02d".format(elapsedSeconds / 60, elapsedSeconds % 60)
    val stagePair = AotPipelineStages[activeStageIndex.coerceIn(0, AotPipelineStages.lastIndex)]
    val hasDeterminateProgress = buildProgress > 0f
    val pct = (buildProgress * 100f).toInt().coerceIn(0, 100)
    val liveProgressLine = when {
        buildFilesTotal > 0L -> {
            val doneMb = buildBytesDone / (1024 * 1024)
            val totalMb = buildBytesTotal / (1024 * 1024)
            "$pct%  •  $buildFilesDone/$buildFilesTotal files  •  $doneMb/$totalMb MB  •  $clock"
        }
        buildDetail.isNotBlank() -> "$buildDetail  •  $clock"
        else -> "Elapsed $clock  •  ${stagePair.first}"
    }

    val leftTelemetry: @Composable (Modifier) -> Unit = { mod ->
        Column(
            modifier = mod
                .clip(RoundedCornerShape(14.dp))
                .background(palette.glassCardSubtle)
                .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
                .padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(palette.tileFrame)
                        .border(1.dp, palette.glassBorder, RoundedCornerShape(11.dp))
                        .padding(3.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.tileSurface),
                        contentAlignment = Alignment.Center
                    ) {
                        if (cachedIcon != null) {
                            Image(
                                bitmap = cachedIcon,
                                contentDescription = game.titleName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(Icons.Rounded.SportsEsports, null, tint = UNativeCyan, modifier = Modifier.size(24.dp))
                        }
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = game.titleName,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${game.titleId}  •  ${game.mainRpx.ifBlank { "Main RPX" }}",
                        fontSize = 11.sp,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = liveProgressLine,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.accentPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (hasDeterminateProgress) {
                LinearProgressIndicator(
                    progress = { buildProgress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = palette.accentPrimary,
                    trackColor = palette.glassBorder
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = palette.accentPrimary,
                    trackColor = palette.glassBorder
                )
            }

            // Crisp Vertical 5-Stage Pipeline List
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                AotPipelineStages.forEachIndexed { idx, (label, detail) ->
                    val done = idx < activeStageIndex
                    val active = idx == activeStageIndex
                    val badgeColor = when {
                        done -> UNativeAccentGreen
                        active -> palette.accentPrimary
                        else -> palette.textMuted
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(
                                    if (done) UNativeAccentGreen
                                    else if (active) palette.accentPrimary.copy(alpha = 0.16f)
                                    else Color.Transparent
                                )
                                .border(
                                    width = 1.4.dp,
                                    color = if (done) UNativeAccentGreen else badgeColor.copy(alpha = if (active) 1f else 0.45f),
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (done) {
                                Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(12.dp))
                            } else {
                                Text(
                                    text = "${idx + 1}",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (active) palette.accentPrimary else palette.textMuted
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = label,
                                fontSize = 12.5.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active || done) palette.textPrimary else palette.textMuted,
                                maxLines = 1
                            )
                            if (active) {
                                Text(
                                    text = detail,
                                    fontSize = 10.5.sp,
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val rightControls: @Composable (Modifier) -> Unit = { mod ->
        Column(
            modifier = mod,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Screen-Off Background Build Panel
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.glassCardSubtle)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (wakeLockHeld || keepAwakeScreenOff) UNativeAccentGreen else palette.textMuted)
                    )
                    Text(
                        text = if (wakeLockHeld || keepAwakeScreenOff) "Screen-Off Build Active" else "Screen-Off Wake Lock Off",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                }

                Text(
                    text = "You can press your device's Power button to turn the screen completely off — U Native keeps compiling in the background and notifies you when finished.",
                    fontSize = 11.5.sp,
                    color = palette.textSecondary,
                    lineHeight = 16.5.sp
                )

                ConsolePrimaryButton(
                    text = "Turn Screen Off (OLED Sleep)",
                    onClick = onEnterSleepScreenClick,
                    modifier = Modifier.fillMaxWidth(),
                    leadingIcon = { Icon(Icons.Rounded.Bedtime, null, Modifier.size(16.dp)) }
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .consoleFocusable(
                            cornerRadius = 10.dp,
                            scaleOnFocus = 1.015f,
                            onClick = { onKeepAwakeScreenOffChanged(!keepAwakeScreenOff) }
                        )
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Keep CPU awake when screen off",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.textPrimary,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Switch(
                        checked = keepAwakeScreenOff,
                        onCheckedChange = onKeepAwakeScreenOffChanged,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = palette.accentPrimary
                        )
                    )
                }
            }

            // Output Destination Summary
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.glassCardSubtle)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
                    .padding(13.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text("Output Folders", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                Text(
                    text = "Builds: $buildLocationPath/$folderName",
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
    }

    if (isWide) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            leftTelemetry(Modifier.weight(1.15f))
            rightControls(Modifier.weight(0.85f))
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            leftTelemetry(Modifier.fillMaxWidth())
            rightControls(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun IdleBuildWorkbench(
    buildHistoryCount: Int,
    keepAwakeScreenOff: Boolean,
    buildLocationPath: String,
    savesLocationPath: String,
    onKeepAwakeScreenOffChanged: (Boolean) -> Unit,
    onGoToLibraryClick: () -> Unit,
    onViewHistoryClick: () -> Unit,
    onChangeBuildLocationClick: () -> Unit
) {
    val palette = LocalUNativeColors.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.glassCardSubtle)
            .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "No Active Build",
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = palette.textPrimary
        )
        Text(
            text = "Select any unbuilt game in your Library (A) or open options on a built game (Y) to compile it here. Completed builds move to History automatically.",
            fontSize = 12.5.sp,
            color = palette.textSecondary,
            lineHeight = 18.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ConsolePrimaryButton(
                text = "Back to Library",
                onClick = onGoToLibraryClick,
                leadingIcon = { Icon(Icons.Rounded.GridView, null, Modifier.size(15.dp)) }
            )
            if (buildHistoryCount > 0) {
                ConsoleSecondaryButton(
                    text = "History ($buildHistoryCount)",
                    onClick = onViewHistoryClick,
                    leadingIcon = { Icon(Icons.Rounded.History, null, Modifier.size(15.dp)) }
                )
            }
        }
    }

    // Background Screen-Off Building Setting Row
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .consoleFocusable(
                cornerRadius = 14.dp,
                scaleOnFocus = 1.012f,
                onClick = { onKeepAwakeScreenOffChanged(!keepAwakeScreenOff) }
            )
            .clip(RoundedCornerShape(14.dp))
            .background(palette.glassCardSubtle)
            .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f).padding(end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(Icons.Rounded.Bedtime, null, tint = palette.accentPrimary, modifier = Modifier.size(19.dp))
            Column {
                Text(
                    text = "Continue Builds With Screen Off",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary
                )
                Text(
                    text = "Runs builds as a foreground background task with CPU wake lock",
                    fontSize = 11.sp,
                    color = palette.textSecondary
                )
            }
        }
        Switch(
            checked = keepAwakeScreenOff,
            onCheckedChange = onKeepAwakeScreenOffChanged,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = palette.accentPrimary
            )
        )
    }

    // Builds & Saves Folder Summary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.glassCardSubtle)
            .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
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
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Builds & Saves Folders (Named by Game)", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                Text(
                    text = "Builds: $buildLocationPath",
                    fontSize = 11.sp,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (savesLocationPath.isNotBlank()) {
                    Text(
                        text = "Saves: $savesLocationPath",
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

@Composable
private fun DiagnosticsCollapsiblePanel(
    expanded: Boolean,
    diagnosticsText: String,
    onToggle: () -> Unit,
    onRefresh: () -> Unit,
    onShare: () -> Unit
) {
    val palette = LocalUNativeColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.glassCardSubtle)
            .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .consoleFocusable(cornerRadius = 10.dp, scaleOnFocus = 1.01f, onClick = onToggle)
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Terminal, null, tint = palette.textSecondary, modifier = Modifier.size(17.dp))
                Text("Diagnostics & Import Audit", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
            }
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = palette.textSecondary
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(modifier = Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ConsoleSecondaryButton(
                        text = "Refresh",
                        onClick = onRefresh,
                        leadingIcon = { Icon(Icons.Rounded.Refresh, null, Modifier.size(14.dp)) }
                    )
                    ConsoleSecondaryButton(
                        text = "Share",
                        onClick = onShare,
                        leadingIcon = { Icon(Icons.Rounded.Share, null, Modifier.size(14.dp)) }
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.glassCard)
                        .border(1.dp, palette.glassBorder, RoundedCornerShape(10.dp))
                        .padding(12.dp)
                ) {
                    Text(
                        text = diagnosticsText.ifBlank { "Run a build or game session to capture Cafe OS import and GX2 diagnostics." },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = palette.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun BuildHistorySection(
    history: List<BuildHistoryEntry>,
    allGames: List<WuaGameEntry>,
    onLaunchGame: (WuaGameEntry) -> Unit,
    onOpenGamePage: (WuaGameEntry) -> Unit,
    onRebuildGame: (WuaGameEntry) -> Unit,
    onShareLogForTitle: (String) -> Unit,
    onClearHistory: () -> Unit
) {
    val palette = LocalUNativeColors.current
    val succeeded = history.count { it.success }
    val failed = history.size - succeeded

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.glassCardSubtle)
            .border(1.dp, palette.glassBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = buildString {
                append("${history.size} builds  •  $succeeded succeeded")
                if (failed > 0) append("  •  $failed failed")
            },
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = palette.textSecondary
        )
        if (history.isNotEmpty()) {
            ConsoleSecondaryButton(
                text = "Clear",
                onClick = onClearHistory,
                leadingIcon = { Icon(Icons.Rounded.DeleteSweep, null, Modifier.size(15.dp)) }
            )
        }
    }

    if (history.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(palette.glassCardSubtle)
                .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("No Build History", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
            Text(
                text = "Completed builds appear here with decode coverage, ARM64 block count, and compile duration.",
                fontSize = 12.5.sp,
                color = palette.textSecondary
            )
        }
    } else {
        val dateFmt = remember { SimpleDateFormat("MMM d • HH:mm", Locale.getDefault()) }
        history.forEach { entry ->
            val matchingGame = allGames.firstOrNull { it.titleId == entry.titleId }
            val thumb = remember(matchingGame?.titleId, matchingGame?.icon) {
                matchingGame?.icon?.asImageBitmap()
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.glassCardSubtle)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(11.dp)
                ) {
                    if (thumb != null) {
                        Image(
                            bitmap = thumb,
                            contentDescription = entry.titleName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .border(1.dp, palette.glassBorder, RoundedCornerShape(9.dp))
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (entry.success) Icons.Rounded.CheckCircle else Icons.Rounded.Error,
                                contentDescription = null,
                                tint = if (entry.success) UNativeAccentGreen else UNativeCoral,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = entry.titleName,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "${dateFmt.format(Date(entry.timestampEpochMs))}  •  ${PlaytimeStore.formatRelativeLastPlayed(entry.timestampEpochMs)}",
                            fontSize = 11.sp,
                            color = palette.textSecondary
                        )
                    }
                }

                if (entry.success) {
                    Text(
                        text = "${"%.1f".format(entry.decodeCoveragePercent)}% PPC  •  ${entry.nativeArm64Blocks} ARM64 blocks  •  ${entry.functions} functions  •  ${formatCompileDuration(entry.compileTimeMs)}",
                        fontSize = 11.5.sp,
                        color = palette.textSecondary
                    )
                } else if (!entry.errorMessage.isNullOrBlank()) {
                    Text(
                        text = entry.errorMessage,
                        fontSize = 12.sp,
                        color = UNativeCoral,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (matchingGame != null && entry.success && matchingGame.isBuilt) {
                        ConsolePrimaryButton(
                            text = "Play",
                            accentStart = UNativeAccentGreen,
                            accentEnd = UNativeAccentGreen,
                            onClick = { onLaunchGame(matchingGame) },
                            leadingIcon = { Icon(Icons.Rounded.PlayArrow, null, Modifier.size(15.dp)) }
                        )
                    }
                    if (matchingGame != null) {
                        ConsoleSecondaryButton(
                            text = "Options",
                            onClick = { onOpenGamePage(matchingGame) },
                            leadingIcon = { Icon(Icons.Rounded.Tune, null, Modifier.size(14.dp)) }
                        )
                        ConsoleSecondaryButton(
                            text = "Rebuild",
                            onClick = { onRebuildGame(matchingGame) },
                            leadingIcon = { Icon(Icons.Rounded.Build, null, Modifier.size(14.dp)) }
                        )
                    }
                    ConsoleSecondaryButton(
                        text = "Log",
                        onClick = { onShareLogForTitle(entry.titleName) },
                        leadingIcon = { Icon(Icons.Rounded.Share, null, Modifier.size(14.dp)) }
                    )
                }
            }
        }
    }
}

private fun formatCompileDuration(ms: Double): String {
    return if (ms >= 1000.0) {
        "${"%.2f".format(ms / 1000.0)} s"
    } else {
        "${"%.0f".format(ms)} ms"
    }
}
