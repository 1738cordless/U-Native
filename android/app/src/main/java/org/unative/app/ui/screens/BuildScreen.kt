package org.unative.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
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
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.unative.app.model.BuildResultInfo
import org.unative.app.model.WuaGameEntry
import org.unative.app.nativebridge.UNativeBridge
import org.unative.app.ui.components.ConsoleGlassCard
import org.unative.app.ui.components.ConsolePrimaryButton
import org.unative.app.ui.components.ConsoleSecondaryButton
import org.unative.app.ui.components.ConsoleStatusPill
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

private val PipelineStages = listOf(
    "Archive" to "Open",
    "Game Data" to "Unpack",
    "Code & RPL" to "Analyze",
    "Native" to "Build",
    "Package" to "Save"
)

@Composable
fun BuildScreen(
    activeBuildGame: WuaGameEntry?,
    buildLocationPath: String,
    savesLocationPath: String = "",
    isBuilding: Boolean,
    lastResult: BuildResultInfo?,
    diagnosticsText: String,
    allGames: List<WuaGameEntry> = emptyList(),
    buildHistory: List<BuildHistoryEntry> = emptyList(),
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
    var section by remember { mutableStateOf(BuildTabSection.ACTIVE) }
    var wasBuilding by remember { mutableStateOf(isBuilding) }
    var showDiagnostics by remember { mutableStateOf(false) }
    val initialFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        withFrameNanos {}
        runCatching { initialFocus.requestFocus() }
    }

    // Pop into Active Build when compilation starts; smoothly move to History the instant it finishes!
    LaunchedEffect(isBuilding) {
        if (isBuilding) {
            section = BuildTabSection.ACTIVE
        } else if (wasBuilding && buildHistory.isNotEmpty()) {
            section = BuildTabSection.HISTORY
        }
        wasBuilding = isBuilding
    }

    var elapsedDeciSeconds by remember { mutableIntStateOf(0) }
    var buildProgress by remember { mutableStateOf(UNativeBridge.BuildProgressSnapshot()) }
    LaunchedEffect(isBuilding) {
        if (isBuilding) {
            elapsedDeciSeconds = 0
            buildProgress = UNativeBridge.BuildProgressSnapshot()
            while (true) {
                buildProgress = UNativeBridge.getBuildProgress()
                delay(150L)
                elapsedDeciSeconds += 1
            }
        }
    }

    val activeStageIndex = remember(isBuilding, buildProgress.stageIndex) {
        if (isBuilding) buildProgress.stageIndex.coerceIn(0, PipelineStages.lastIndex) else -1
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Clean Top Section Bar: Active Build | History + Share Logs
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ConsoleSecondaryButton(
                    text = if (isBuilding) "Active Build • Running" else BuildTabSection.ACTIVE.label,
                    selected = section == BuildTabSection.ACTIVE,
                    onClick = { section = BuildTabSection.ACTIVE },
                    modifier = Modifier.focusRequester(initialFocus),
                    leadingIcon = {
                        Icon(Icons.Rounded.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                )
                ConsoleSecondaryButton(
                    text = "${BuildTabSection.HISTORY.label} (${buildHistory.size})",
                    selected = section == BuildTabSection.HISTORY,
                    onClick = { section = BuildTabSection.HISTORY },
                    leadingIcon = {
                        Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                )
            }

            ConsoleSecondaryButton(
                text = "Share Log",
                onClick = { onShareLogsClick(activeBuildGame?.titleName ?: buildHistory.firstOrNull()?.titleName) },
                leadingIcon = {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(15.dp))
                }
            )
        }

        if (section == BuildTabSection.ACTIVE) {
            // Active Build Card — empty until a build is triggered from the Library!
            if (isBuilding && activeBuildGame != null) {
                ConsoleGlassCard(
                    cornerRadius = 22.dp,
                    elevated = true,
                    contentPadding = PaddingValues(20.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(60.dp)
                                .clip(RoundedCornerShape(15.dp))
                                .background(palette.tileSurface)
                                .border(1.dp, palette.glassBorder, RoundedCornerShape(15.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (activeBuildGame.icon != null) {
                                Image(
                                    bitmap = activeBuildGame.icon.asImageBitmap(),
                                    contentDescription = activeBuildGame.titleName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(Icons.Rounded.SportsEsports, null, tint = UNativeCyan, modifier = Modifier.size(28.dp))
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = activeBuildGame.titleName,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${activeBuildGame.titleId} • ${activeBuildGame.mainRpx.ifBlank { "Main RPX" }}",
                                fontSize = 11.5.sp,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(6.dp))
                            val pct = (buildProgress.progress * 100f).toInt().coerceIn(0, 100)
                            ConsoleStatusPill(
                                text = if (pct > 0) "Building  •  $pct%  •  ${"%.1f".format(elapsedDeciSeconds * 0.15f)}s"
                                       else "Building  •  ${"%.1f".format(elapsedDeciSeconds * 0.15f)}s",
                                accentColor = palette.accentPrimary
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    PipelineStepperBar(activeStageIndex = activeStageIndex)

                    Spacer(Modifier.height(14.dp))

                    if (buildProgress.progress > 0.01f) {
                        LinearProgressIndicator(
                            progress = { buildProgress.progress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(999.dp)),
                            color = palette.accentPrimary,
                            trackColor = palette.glassCardSubtle
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(999.dp)),
                            color = palette.accentPrimary,
                            trackColor = palette.glassCardSubtle
                        )
                    }

                    Spacer(Modifier.height(8.dp))

                    val progressDetail = if (buildProgress.filesTotal > 0L) {
                        val doneMb = buildProgress.bytesDone / (1024L * 1024L)
                        val totalMb = buildProgress.bytesTotal / (1024L * 1024L)
                        "Unpacking ${buildProgress.filesDone}/${buildProgress.filesTotal} files ($doneMb / $totalMb MB)  •  ${buildProgress.detail}"
                    } else if (buildProgress.detail.isNotBlank()) {
                        buildProgress.detail
                    } else {
                        "Unpacking game files and building standalone package..."
                    }
                    Text(
                        text = progressDetail,
                        fontSize = 12.sp,
                        color = palette.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                // Clean, calm empty Active Build state (zero AI icon boxes)
                ConsoleGlassCard(
                    cornerRadius = 16.dp,
                    elevated = true,
                    contentPadding = PaddingValues(24.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.Start,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "No Active Build",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary
                        )
                        Text(
                            text = "Open any game in your Library and select Build to unpack and build it here. Finished builds move into History automatically.",
                            fontSize = 13.sp,
                            color = palette.textSecondary,
                            lineHeight = 19.sp
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ConsolePrimaryButton(
                                text = "Go to Library",
                                onClick = onGoToLibraryClick,
                                leadingIcon = { Icon(Icons.Rounded.GridView, null, Modifier.size(16.dp)) }
                            )
                            if (buildHistory.isNotEmpty()) {
                                ConsoleSecondaryButton(
                                    text = "View History (${buildHistory.size})",
                                    onClick = { section = BuildTabSection.HISTORY },
                                    leadingIcon = { Icon(Icons.Rounded.History, null, Modifier.size(16.dp)) }
                                )
                            }
                        }
                    }
                }
            }

            // Clean Builds & Saves Storage Directories Row
            ConsoleGlassCard(
                cornerRadius = 14.dp,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
            ) {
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

            // Collapsible Runtime Diagnostics Console
            ConsoleGlassCard(
                cornerRadius = 18.dp,
                contentPadding = PaddingValues(14.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .consoleFocusable(cornerRadius = 10.dp, scaleOnFocus = 1.01f, onClick = { showDiagnostics = !showDiagnostics })
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Terminal, null, tint = palette.accentPrimary, modifier = Modifier.size(17.dp))
                        Text("Diagnostics & Import Audit", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                    }
                    Icon(
                        imageVector = if (showDiagnostics) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = palette.textSecondary
                    )
                }

                AnimatedVisibility(visible = showDiagnostics) {
                    Column(modifier = Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ConsoleSecondaryButton(
                                text = "Refresh",
                                onClick = onRefreshDiagnostics,
                                leadingIcon = { Icon(Icons.Rounded.Refresh, null, Modifier.size(14.dp)) }
                            )
                            ConsoleSecondaryButton(
                                text = "Share",
                                onClick = { onShareLogsClick(activeBuildGame?.titleName ?: lastResult?.titleName) },
                                leadingIcon = { Icon(Icons.Rounded.Share, null, Modifier.size(14.dp)) }
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.glassCardSubtle)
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
        } else {
            // Dedicated Build History View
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

@Composable
private fun PipelineStepperBar(activeStageIndex: Int) {
    val palette = LocalUNativeColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.glassCardSubtle)
            .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        PipelineStages.forEachIndexed { idx, (title, sub) ->
            val completed = activeStageIndex > idx
            val active = activeStageIndex == idx
            val dotColor = when {
                completed -> UNativeAccentGreen
                active -> palette.accentPrimary
                else -> palette.textMuted.copy(alpha = 0.45f)
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(dotColor.copy(alpha = if (completed || active) 0.18f else 0.10f))
                        .border(1.5.dp, dotColor, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${idx + 1}",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (completed || active) dotColor else palette.textSecondary
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = title,
                    fontSize = 10.5.sp,
                    fontWeight = if (active || completed) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (active || completed) palette.textPrimary else palette.textSecondary,
                    maxLines = 1
                )
                Text(text = sub, fontSize = 9.sp, color = palette.textMuted, maxLines = 1)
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

    ConsoleGlassCard(cornerRadius = 14.dp, contentPadding = PaddingValues(14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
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
    }

    if (history.isEmpty()) {
        ConsoleGlassCard(cornerRadius = 22.dp, contentPadding = PaddingValues(28.dp)) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.History, null, tint = palette.textMuted, modifier = Modifier.size(34.dp))
                Text("No Build History", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                Text(
                    text = "Completed builds appear here with decode coverage, ARM64 block count, and compile duration.",
                    fontSize = 12.5.sp,
                    color = palette.textSecondary,
                    textAlign = TextAlign.Center
                )
            }
        }
    } else {
        val dateFmt = remember { SimpleDateFormat("MMM d • HH:mm", Locale.getDefault()) }
        history.forEach { entry ->
            val matchingGame = allGames.firstOrNull { it.titleId == entry.titleId }
            ConsoleGlassCard(cornerRadius = 18.dp, contentPadding = PaddingValues(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Icon(
                                imageVector = if (entry.success) Icons.Rounded.CheckCircle else Icons.Rounded.Error,
                                contentDescription = null,
                                tint = if (entry.success) UNativeAccentGreen else UNativeCoral,
                                modifier = Modifier.size(17.dp)
                            )
                            Text(
                                text = entry.titleName,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "${entry.titleId} • ${dateFmt.format(Date(entry.timestampEpochMs))} (${PlaytimeStore.formatRelativeLastPlayed(entry.timestampEpochMs)})",
                            fontSize = 11.sp,
                            color = palette.textSecondary
                        )
                    }
                    ConsoleStatusPill(
                        text = if (entry.success) "Success" else "Failed",
                        accentColor = if (entry.success) UNativeAccentGreen else UNativeCoral
                    )
                }

                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = palette.divider)
                Spacer(Modifier.height(10.dp))

                if (entry.success) {
                    Text(
                        text = "${"%.1f".format(entry.decodeCoveragePercent)}% PPC decoded  •  ${entry.nativeArm64Blocks} ARM64 blocks  •  ${entry.functions} functions  •  ${formatCompileDuration(entry.compileTimeMs)}",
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

                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (matchingGame != null && entry.success && matchingGame.isBuilt) {
                        ConsolePrimaryButton(
                            text = "Play",
                            accentStart = UNativeAccentGreen,
                            accentEnd = UNativeAccentGreen,
                            onClick = { onLaunchGame(matchingGame) },
                            leadingIcon = { Icon(Icons.Rounded.PlayArrow, null, Modifier.size(16.dp)) }
                        )
                    }
                    if (matchingGame != null) {
                        ConsoleSecondaryButton(
                            text = "Profile",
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
                        text = "Share Log",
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
