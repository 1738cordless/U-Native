package org.unative.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.unative.app.model.BuildResultInfo
import org.unative.app.model.WuaGameEntry
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeAccentGreen

@Composable
fun BuildScreen(
    selectedGame: WuaGameEntry?,
    buildLocationPath: String,
    isBuilding: Boolean,
    lastResult: BuildResultInfo?,
    diagnosticsText: String,
    onChangeBuildLocationClick: () -> Unit,
    onRunBuild: (WuaGameEntry) -> Unit,
    onLaunchGame: (WuaGameEntry) -> Unit,
    onRefreshDiagnostics: () -> Unit,
    onShareLogsClick: () -> Unit
) {
    val palette = LocalUNativeColors.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(palette.glassCard)
                .border(1.dp, palette.glassBorder, RoundedCornerShape(20.dp))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "AOT Static Recompiler",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            FilledTonalButton(onClick = onShareLogsClick, shape = RoundedCornerShape(14.dp)) {
                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Share Logs")
            }
        }

        // Build Location card (SD Card / Internal Storage)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(palette.glassCard)
                .border(1.dp, palette.glassBorder, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text("Build Output Location", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = palette.textPrimary)
                Text(buildLocationPath, fontSize = 11.sp, color = palette.textSecondary)
            }
            OutlinedButton(onClick = onChangeBuildLocationClick, shape = RoundedCornerShape(12.dp)) {
                Text("Change", fontSize = 12.sp)
            }
        }

        if (selectedGame == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.glassCard)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(18.dp))
                    .padding(20.dp)
            ) {
                Text(
                    "Select a .wua game from your Library to analyze its RPX/RPL binaries and compile it natively for ARM64.",
                    color = palette.textSecondary,
                    fontSize = 14.sp
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(palette.glassCard)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(20.dp))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(selectedGame.titleName, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = palette.textPrimary)
                Text(
                    "Title ID: ${selectedGame.titleId} | Main RPX: ${selectedGame.mainRpx}",
                    color = palette.textSecondary,
                    fontSize = 12.sp
                )
                if (isBuilding) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        "Decompressing RPX, analyzing PowerPC CFG & emitting native ARM64 AOT code...",
                        fontSize = 12.sp,
                        color = palette.textSecondary
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { onRunBuild(selectedGame) }, shape = RoundedCornerShape(14.dp)) {
                            Text("Compile Native AOT")
                        }
                        if (lastResult?.success == true) {
                            Button(
                                onClick = { onLaunchGame(selectedGame) },
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = UNativeAccentGreen)
                            ) {
                                Text("Launch Now", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        if (lastResult != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(palette.glassCard)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(20.dp))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    if (lastResult.success) "Build Succeeded" else "Build Failed",
                    fontWeight = FontWeight.Bold,
                    color = if (lastResult.success) UNativeAccentGreen else MaterialTheme.colorScheme.error
                )
                if (lastResult.success) {
                    val cov = if (lastResult.instructions > 0) {
                        100.0 * lastResult.decodedInstructions / lastResult.instructions
                    } else 100.0
                    Text("Functions analyzed: ${lastResult.functions}", fontSize = 13.sp, color = palette.textPrimary)
                    Text("PPC decoded coverage: ${"%.2f".format(cov)}% (${lastResult.decodedInstructions}/${lastResult.instructions})", fontSize = 13.sp, color = palette.textPrimary)
                    Text("Native ARM64 AOT blocks: ${lastResult.nativeArm64Blocks}", fontSize = 13.sp, color = palette.textPrimary)
                    Text("Cafe OS imports bound: ${lastResult.imports}", fontSize = 13.sp, color = palette.textPrimary)
                    Text("Compile time: ${"%.1f".format(lastResult.compileTimeMs)} ms", fontSize = 13.sp, color = palette.textPrimary)
                } else {
                    Text(lastResult.errorMessage ?: "Unknown error", fontSize = 13.sp, color = palette.textPrimary)
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(onClick = onShareLogsClick, shape = RoundedCornerShape(14.dp)) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Share Error Log to Google Drive")
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(palette.glassCard)
                .border(1.dp, palette.glassBorder, RoundedCornerShape(20.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Runtime Diagnostics & Import Audit", fontWeight = FontWeight.Bold, color = palette.textPrimary)
                Row {
                    TextButton(onClick = onRefreshDiagnostics) { Text("Refresh") }
                    TextButton(onClick = onShareLogsClick) { Text("Share") }
                }
            }
            Text(
                diagnosticsText.ifBlank { "Run a build or game session to capture Cafe OS import & GX2 diagnostics." },
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = palette.textSecondary
            )
        }
    }
}
