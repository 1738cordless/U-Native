package org.unative.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.unative.app.model.BuildResultInfo
import org.unative.app.model.WuaGameEntry
import org.unative.app.ui.components.ConsoleGlassCard
import org.unative.app.ui.components.ConsolePrimaryButton
import org.unative.app.ui.components.ConsoleSecondaryButton
import org.unative.app.ui.components.ConsoleStatusPill
import org.unative.app.ui.components.consoleFocusable
import org.unative.app.ui.state.BuildHistoryEntry
import org.unative.app.ui.state.PlaytimeStore
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeAccentGreen
import org.unative.app.ui.theme.UNativeAmber
import org.unative.app.ui.theme.UNativeCoral
import org.unative.app.ui.theme.UNativeCyan
import org.unative.app.ui.theme.UNativeCyanGlow
import org.unative.app.ui.theme.UNativeViolet
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class BuildSubTab(val label: String) {
    WORKBENCH("Active Build"),
    HISTORY("Build History")
}

private val PipelineStages = listOf(
    "ZArchive" to "Mount .wua",
    "RPX / RPL" to "Decompress",
    "PPC CFG" to "Analyze",
    "ARM64" to "AOT Emit",
    "Pack" to "Verify"
)

@Composable
fun BuildScreen(
    selectedGame: WuaGameEntry?,
    buildLocationPath: String,
    isBuilding: Boolean,
    lastResult: BuildResultInfo?,
    diagnosticsText: String,
    allGames: List<WuaGameEntry> = emptyList(),
    buildHistory: List<BuildHistoryEntry> = emptyList(),
    onSelectGame: (WuaGameEntry) -> Unit = {},
    onChangeBuildLocationClick: () -> Unit = {},
    onRunBuild: (WuaGameEntry) -> Unit = {},
    onLaunchGame: (WuaGameEntry) -> Unit = {},
    onRefreshDiagnostics: () -> Unit = {},
    onShareLogsClick: () -> Unit = {},
    onClearHistoryClick: () -> Unit = {}
) {
    val palette = LocalUNativeColors.current
    var subTab by remember { mutableStateOf(BuildSubTab.WORKBENCH) }
    var showDiagnostics by remember { mutableStateOf(false) }

    // If a build starts, automatically switch to Active Build view so the user sees live progress!
    LaunchedEffect(isBuilding) {
        if (isBuilding) subTab = BuildSubTab.WORKBENCH
    }

    // Simulated live pipeline stage tracker + elapsed timer during AOT compilation
    var elapsedDeciSeconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(isBuilding) {
        if (isBuilding) {
            elapsedDeciSeconds = 0
            while (true) {
                delay(100L)
                elapsedDeciSeconds += 1
            }
        }
    }

    val resultForSelected = remember(lastResult, selectedGame) {
        if (lastResult != null && selectedGame != null && lastResult.titleId == selectedGame.titleId) {
            lastResult
        } else {
            null
        }
    }

    val activeStageIndex = remember(isBuilding, elapsedDeciSeconds, selectedGame, resultForSelected) {
        when {
            isBuilding -> ((elapsedDeciSeconds / 8) % PipelineStages.size)
            selectedGame?.isBuilt == true -> PipelineStages.size // all done for THIS game
            resultForSelected?.success == true -> PipelineStages.size
            else -> -1
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Unique Build Tab Header & Sub-Tab Switcher
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ConsoleSecondaryButton(
                    text = BuildSubTab.WORKBENCH.label,
                    selected = subTab == BuildSubTab.WORKBENCH,
                    onClick = { subTab = BuildSubTab.WORKBENCH },
                    leadingIcon = {
                        Icon(Icons.Rounded.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                )
                ConsoleSecondaryButton(
                    text = "${BuildSubTab.HISTORY.label} (${buildHistory.size})",
                    selected = subTab == BuildSubTab.HISTORY,
                    onClick = { subTab = BuildSubTab.HISTORY },
                    leadingIcon = {
                        Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                )
            }

            ConsoleSecondaryButton(
                text = "Share Logs",
                onClick = onShareLogsClick,
                leadingIcon = {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(15.dp))
                }
            )
        }

        if (subTab == BuildSubTab.WORKBENCH) {
            // Compact Build Output Location Bar
            ConsoleGlassCard(
                cornerRadius = 18.dp,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp)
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
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(palette.accentPrimary.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.SdStorage,
                                contentDescription = null,
                                tint = palette.accentPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Build Output Directory",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary
                            )
                            Text(
                                text = buildLocationPath,
                                fontSize = 11.sp,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    ConsoleSecondaryButton(
                        text = "Change",
                        onClick = onChangeBuildLocationClick
                    )
                }
            }

            // Quick Library Game Selector Strip (pick any discovered game right inside the Build tab!)
            if (allGames.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Target Game",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textSecondary,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        allGames.forEach { game ->
                            val isSel = selectedGame?.filePath == game.filePath
                            ConsoleSecondaryButton(
                                text = game.shortName.ifBlank { game.titleName },
                                selected = isSel,
                                onClick = { onSelectGame(game) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (game.isBuilt) Icons.Rounded.CheckCircle else Icons.Rounded.SportsEsports,
                                        contentDescription = null,
                                        tint = if (game.isBuilt) UNativeAccentGreen else palette.textSecondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            )
                        }
                    }
                }
            }

            // Main Active Build Pipeline Workbench Card
            ConsoleGlassCard(
                cornerRadius = 24.dp,
                elevated = true,
                contentPadding = PaddingValues(20.dp)
            ) {
                if (selectedGame == null) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Memory,
                            contentDescription = null,
                            tint = palette.accentPrimary,
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            text = "No Game Selected for Compilation",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary
                        )
                        Text(
                            text = "Select a game from your Library (or the target strip above) to analyze its RPX/RPL binaries and compile native ARM64 AOT code.",
                            fontSize = 12.5.sp,
                            color = palette.textSecondary
                        )
                    }
                } else {
                    // Selected Game Header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(60.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(palette.tileSurface)
                                .border(1.2.dp, palette.glassBorder, RoundedCornerShape(16.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selectedGame.icon != null) {
                                Image(
                                    bitmap = selectedGame.icon.asImageBitmap(),
                                    contentDescription = selectedGame.titleName,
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
                                text = selectedGame.titleName,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${selectedGame.titleId} • ${selectedGame.mainRpx.ifBlank { "Main RPX" }}",
                                fontSize = 11.5.sp,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(5.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ConsoleStatusPill(
                                    text = when {
                                        isBuilding -> "Compiling • ${"%.1f".format(elapsedDeciSeconds / 10f)}s"
                                        selectedGame.isBuilt -> "Native Build Ready"
                                        else -> "Ready to Compile"
                                    },
                                    accentColor = when {
                                        isBuilding -> UNativeCyanGlow
                                        selectedGame.isBuilt -> UNativeAccentGreen
                                        else -> UNativeAmber
                                    }
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    // Unique 5-Stage Visual AOT Pipeline Stepper
                    PipelineStepperBar(
                        isBuilding = isBuilding,
                        activeStageIndex = activeStageIndex,
                        failed = !isBuilding && resultForSelected != null && !resultForSelected.success
                    )

                    Spacer(Modifier.height(14.dp))

                    if (isBuilding) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp)),
                            color = UNativeCyanGlow,
                            trackColor = palette.glassCardSubtle
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Decompressing RPX, analyzing PowerPC 750CL CFG & emitting native ARM64 AOT blocks...",
                            fontSize = 12.sp,
                            color = palette.textSecondary
                        )
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            ConsolePrimaryButton(
                                text = if (selectedGame.isBuilt) "Rebuild Native AOT" else "Compile Native AOT",
                                onClick = { onRunBuild(selectedGame) },
                                modifier = Modifier.weight(1f),
                                leadingIcon = {
                                    Icon(Icons.Rounded.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                            )
                            if (selectedGame.isBuilt) {
                                ConsolePrimaryButton(
                                    text = "Launch Now",
                                    accentStart = UNativeAccentGreen,
                                    accentEnd = Color(0xFF0E9F6E),
                                    onClick = { onLaunchGame(selectedGame) },
                                    modifier = Modifier.weight(1f),
                                    leadingIcon = {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Build Telemetry Result Dashboard (scoped strictly to the selected game)
            if (resultForSelected != null) {
                val res = resultForSelected
                ConsoleGlassCard(
                    cornerRadius = 22.dp,
                    contentPadding = PaddingValues(18.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (res.success) Icons.Rounded.CheckCircle else Icons.Rounded.Error,
                                contentDescription = null,
                                tint = if (res.success) UNativeAccentGreen else UNativeCoral,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = if (res.success) "Build Succeeded" else "Build Failed",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (res.success) UNativeAccentGreen else UNativeCoral
                            )
                        }
                        if (res.titleName.isNotBlank()) {
                            Text(
                                text = res.titleName,
                                fontSize = 11.5.sp,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    if (res.success) {
                        val cov = if (res.instructions > 0) {
                            100.0 * res.decodedInstructions / res.instructions
                        } else 100.0

                        // Decode Coverage visual bar
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("PowerPC Decode Coverage", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                            Text(
                                "${"%.2f".format(cov)}% (${res.decodedInstructions}/${res.instructions})",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = UNativeAccentGreen
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(palette.glassCardSubtle)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth((cov / 100.0).toFloat().coerceIn(0.02f, 1f))
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Brush.horizontalGradient(listOf(UNativeCyanGlow, UNativeAccentGreen)))
                            )
                        }

                        Spacer(Modifier.height(12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TelemetryTile("Functions", "${res.functions}", UNativeCyan, Modifier.weight(1f))
                            TelemetryTile("ARM64 Blocks", "${res.nativeArm64Blocks}", UNativeAccentGreen, Modifier.weight(1f))
                            TelemetryTile("Cafe Imports", "${res.imports}", UNativeViolet, Modifier.weight(1f))
                            TelemetryTile(
                                "Compile Time",
                                formatCompileDuration(res.compileTimeMs),
                                UNativeAmber,
                                Modifier.weight(1f)
                            )
                        }
                    } else {
                        Text(
                            text = res.errorMessage ?: "Unknown compilation error.",
                            fontSize = 12.5.sp,
                            color = palette.textPrimary
                        )
                        Spacer(Modifier.height(10.dp))
                        ConsoleSecondaryButton(
                            text = "Share Error Log",
                            onClick = onShareLogsClick,
                            leadingIcon = { Icon(Icons.Rounded.Share, null, Modifier.size(15.dp)) }
                        )
                    }
                }
            }

            // Collapsible Diagnostics Console
            ConsoleGlassCard(
                cornerRadius = 20.dp,
                contentPadding = PaddingValues(16.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .consoleFocusable(cornerRadius = 12.dp, scaleOnFocus = 1.01f, onClick = { showDiagnostics = !showDiagnostics })
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.Terminal, null, tint = palette.accentPrimary, modifier = Modifier.size(18.dp))
                        Text(
                            text = "Runtime Diagnostics & Import Audit",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary
                        )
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
                                onClick = onShareLogsClick,
                                leadingIcon = { Icon(Icons.Rounded.Share, null, Modifier.size(14.dp)) }
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.glassCardSubtle)
                                .border(1.dp, palette.glassBorder, RoundedCornerShape(12.dp))
                                .padding(12.dp)
                        ) {
                            Text(
                                text = diagnosticsText.ifBlank { "Run a build or game session to capture Cafe OS import & GX2 diagnostics." },
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = palette.textSecondary
                            )
                        }
                    }
                }
            }
        } else {
            // Dedicated Build History View!
            BuildHistorySection(
                history = buildHistory,
                allGames = allGames,
                onLaunchGame = onLaunchGame,
                onRebuildGame = { game ->
                    onSelectGame(game)
                    subTab = BuildSubTab.WORKBENCH
                    onRunBuild(game)
                },
                onClearHistory = onClearHistoryClick
            )
        }

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun PipelineStepperBar(
    isBuilding: Boolean,
    activeStageIndex: Int,
    failed: Boolean
) {
    val palette = LocalUNativeColors.current
    val pulse = if (isBuilding) {
        val inf = rememberInfiniteTransition(label = "stagePulse")
        val a by inf.animateFloat(
            initialValue = 0.45f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(tween(650, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "stagePulseAlpha"
        )
        a
    } else 1f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(palette.glassCardSubtle)
            .border(1.dp, palette.glassBorder, RoundedCornerShape(16.dp))
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        PipelineStages.forEachIndexed { idx, (title, sub) ->
            val completed = activeStageIndex > idx
            val active = isBuilding && activeStageIndex == idx
            val dotColor = when {
                failed && idx == PipelineStages.lastIndex -> UNativeCoral
                completed -> UNativeAccentGreen
                active -> UNativeCyanGlow.copy(alpha = pulse)
                else -> palette.textMuted.copy(alpha = 0.35f)
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(if (active) 24.dp else 20.dp)
                        .clip(CircleShape)
                        .background(dotColor.copy(alpha = if (completed || active) 0.22f else 0.14f))
                        .border(1.5.dp, dotColor, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (completed) "✓" else "${idx + 1}",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (completed || active) dotColor else palette.textSecondary
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = title,
                    fontSize = 10.5.sp,
                    fontWeight = if (active || completed) FontWeight.Bold else FontWeight.Medium,
                    color = if (active || completed) palette.textPrimary else palette.textSecondary,
                    maxLines = 1
                )
                Text(
                    text = sub,
                    fontSize = 9.sp,
                    color = palette.textMuted,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun TelemetryTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(palette.glassCardSubtle)
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            fontSize = 14.sp,
            fontWeight = FontWeight.ExtraBold,
            color = palette.textPrimary,
            maxLines = 1
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            fontSize = 10.sp,
            color = palette.textSecondary,
            maxLines = 1
        )
    }
}

@Composable
private fun BuildHistorySection(
    history: List<BuildHistoryEntry>,
    allGames: List<WuaGameEntry>,
    onLaunchGame: (WuaGameEntry) -> Unit,
    onRebuildGame: (WuaGameEntry) -> Unit,
    onClearHistory: () -> Unit
) {
    val palette = LocalUNativeColors.current
    val succeeded = history.count { it.success }
    val failed = history.size - succeeded

    // Summary Card
    ConsoleGlassCard(
        cornerRadius = 20.dp,
        contentPadding = PaddingValues(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ConsoleStatusPill("${history.size} Total", palette.accentPrimary)
                ConsoleStatusPill("$succeeded Succeeded", UNativeAccentGreen)
                if (failed > 0) ConsoleStatusPill("$failed Failed", UNativeCoral)
            }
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
        ConsoleGlassCard(
            cornerRadius = 22.dp,
            contentPadding = PaddingValues(28.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.History, null, tint = palette.textMuted, modifier = Modifier.size(38.dp))
                Text("No Build History Yet", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                Text(
                    "Every native AOT compilation you run will be logged here with timestamp, PPC decode coverage, ARM64 block count, and build duration.",
                    fontSize = 12.5.sp,
                    color = palette.textSecondary
                )
            }
        }
    } else {
        val dateFmt = remember { SimpleDateFormat("MMM d • HH:mm", Locale.getDefault()) }
        history.forEach { entry ->
            val matchingGame = allGames.firstOrNull { it.titleId == entry.titleId }
            ConsoleGlassCard(
                cornerRadius = 20.dp,
                contentPadding = PaddingValues(16.dp)
            ) {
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ConsoleStatusPill("${"%.1f".format(entry.decodeCoveragePercent)}% PPC", UNativeCyan)
                            ConsoleStatusPill("${entry.nativeArm64Blocks} ARM64", UNativeAccentGreen)
                            ConsoleStatusPill(formatCompileDuration(entry.compileTimeMs), UNativeAmber)
                        }
                    }
                } else if (!entry.errorMessage.isNullOrBlank()) {
                    Text(
                        text = entry.errorMessage,
                        fontSize = 12.sp,
                        color = UNativeCoral,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (matchingGame != null) {
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (entry.success && matchingGame.isBuilt) {
                            ConsolePrimaryButton(
                                text = "Play",
                                accentStart = UNativeAccentGreen,
                                accentEnd = Color(0xFF0E9F6E),
                                onClick = { onLaunchGame(matchingGame) },
                                leadingIcon = { Icon(Icons.Rounded.PlayArrow, null, Modifier.size(16.dp)) }
                            )
                        }
                        ConsoleSecondaryButton(
                            text = "Rebuild",
                            onClick = { onRebuildGame(matchingGame) },
                            leadingIcon = { Icon(Icons.Rounded.Build, null, Modifier.size(14.dp)) }
                        )
                    }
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
