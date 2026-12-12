package org.unative.app.ui.screens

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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.unative.app.model.BuildResultInfo
import org.unative.app.model.WuaGameEntry
import org.unative.app.ui.theme.UNativeAccentGreen
import org.unative.app.ui.theme.UNativeCyan
import org.unative.app.ui.theme.UNativeSurface
import org.unative.app.ui.theme.UNativeTextSecondary

@Composable
fun BuildScreen(
    selectedGame: WuaGameEntry?,
    isBuilding: Boolean,
    lastResult: BuildResultInfo?,
    diagnosticsText: String,
    onRunBuild: (WuaGameEntry) -> Unit,
    onLaunchGame: (WuaGameEntry) -> Unit,
    onRefreshDiagnostics: () -> Unit,
    onShareLogsClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("AOT Static Recompiler", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = UNativeCyan)
            FilledTonalButton(onClick = onShareLogsClick) {
                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Share Logs")
            }
        }

        if (selectedGame == null) {
            Text(
                "Select a .wua game from your Library to analyze its RPX/RPL binaries and compile it natively for ARM64.",
                color = UNativeTextSecondary,
                fontSize = 14.sp
            )
        } else {
            Card(
                colors = CardDefaults.cardColors(containerColor = UNativeSurface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(selectedGame.titleName, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(
                        "Title ID: ${selectedGame.titleId} | Main RPX: ${selectedGame.mainRpx}",
                        color = UNativeTextSecondary,
                        fontSize = 12.sp
                    )

                    if (isBuilding) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("Decompressing RPX, analyzing PowerPC CFG & emitting native ARM64 AOT code...", fontSize = 12.sp)
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = { onRunBuild(selectedGame) }) {
                                Text("Compile Native AOT")
                            }
                            if (lastResult?.success == true) {
                                Button(
                                    onClick = { onLaunchGame(selectedGame) },
                                    colors = ButtonDefaults.buttonColors(containerColor = UNativeAccentGreen)
                                ) {
                                    Text("Launch Now")
                                }
                            }
                        }
                    }
                }
            }
        }

        if (lastResult != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = UNativeSurface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (lastResult.success) "Build Succeeded" else "Build Failed",
                        fontWeight = FontWeight.Bold,
                        color = if (lastResult.success) UNativeAccentGreen else MaterialTheme.colorScheme.error
                    )
                    if (lastResult.success) {
                        val cov = if (lastResult.instructions > 0) {
                            100.0 * lastResult.decodedInstructions / lastResult.instructions
                        } else 100.0
                        Text("Functions analyzed: ${lastResult.functions}", fontSize = 13.sp)
                        Text("PPC decoded coverage: ${"%.2f".format(cov)}% (${lastResult.decodedInstructions}/${lastResult.instructions})", fontSize = 13.sp)
                        Text("Native ARM64 AOT blocks: ${lastResult.nativeArm64Blocks}", fontSize = 13.sp)
                        Text("Cafe OS imports bound: ${lastResult.imports}", fontSize = 13.sp)
                        Text("Compile time: ${"%.1f".format(lastResult.compileTimeMs)} ms", fontSize = 13.sp)
                    } else {
                        Text(lastResult.errorMessage ?: "Unknown error", fontSize = 13.sp)
                        Spacer(Modifier.height(4.dp))
                        OutlinedButton(onClick = onShareLogsClick) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Share Error Log to Google Drive")
                        }
                    }
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = UNativeSurface),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Runtime Diagnostics & Import Audit", fontWeight = FontWeight.Bold)
                    Row {
                        TextButton(onClick = onRefreshDiagnostics) { Text("Refresh") }
                        TextButton(onClick = onShareLogsClick) { Text("Share") }
                    }
                }
                Text(
                    diagnosticsText.ifBlank { "Run a build or game session to capture Cafe OS import & GX2 diagnostics." },
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = UNativeTextSecondary
                )
            }
        }
    }
}
