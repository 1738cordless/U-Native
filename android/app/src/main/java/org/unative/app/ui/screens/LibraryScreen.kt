package org.unative.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.unative.app.model.WuaGameEntry
import org.unative.app.ui.theme.UNativeAccentGreen
import org.unative.app.ui.theme.UNativeCyan
import org.unative.app.ui.theme.UNativeSurface
import org.unative.app.ui.theme.UNativeSurfaceElevated
import org.unative.app.ui.theme.UNativeTextSecondary

@Composable
fun LibraryScreen(
    games: List<WuaGameEntry>,
    statusBanner: String?,
    onImportWuaClick: () -> Unit,
    onShareLogsClick: () -> Unit,
    onBuildClick: (WuaGameEntry) -> Unit,
    onPlayClick: (WuaGameEntry) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("U Native", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = UNativeCyan)
                Text("Native Wii U (.wua) Static Recompiler", fontSize = 12.sp, color = UNativeTextSecondary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onShareLogsClick) {
                    Icon(Icons.Default.Share, contentDescription = "Share Logs", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Share Logs")
                }
                FilledTonalButton(onClick = onImportWuaClick) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add .wua")
                }
            }
        }

        if (!statusBanner.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = UNativeSurfaceElevated),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    statusBanner,
                    modifier = Modifier.padding(12.dp),
                    fontSize = 12.sp,
                    color = UNativeCyan
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        if (games.isEmpty()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = UNativeSurface),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        Icons.Default.SportsEsports,
                        contentDescription = null,
                        tint = UNativeCyan,
                        modifier = Modifier.size(56.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text("No Wii U games added yet", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Tap \"Add .wua\" to pick a legally dumped Wii U Archive (.wua) from internal storage or microSD. " +
                            "U Native streams directly with zero file copying and zero console keys.",
                        color = UNativeTextSecondary,
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = onImportWuaClick) {
                        Text("Select .wua Game File")
                    }
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(games, key = { it.filePath }) { game ->
                    GameLibraryCard(
                        game = game,
                        onBuildClick = { onBuildClick(game) },
                        onPlayClick = { onPlayClick(game) }
                    )
                }
            }
        }
    }
}

@Composable
private fun GameLibraryCard(
    game: WuaGameEntry,
    onBuildClick: () -> Unit,
    onPlayClick: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = UNativeSurface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(UNativeSurfaceElevated),
                contentAlignment = Alignment.Center
            ) {
                if (game.icon != null) {
                    Image(
                        bitmap = game.icon.asImageBitmap(),
                        contentDescription = game.titleName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(Icons.Default.SportsEsports, contentDescription = null, tint = UNativeCyan)
                }
            }

            Spacer(Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(game.titleName, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1)
                Text(
                    "${game.titleId} • v${game.version}" +
                        (if (game.hasUpdate) " • Update" else "") +
                        (if (game.hasDlc) " • DLC" else ""),
                    color = UNativeTextSecondary,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (game.isBuilt) {
                        Button(
                            onClick = onPlayClick,
                            colors = ButtonDefaults.buttonColors(containerColor = UNativeAccentGreen)
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Play Native")
                        }
                        OutlinedButton(onClick = onBuildClick) {
                            Text("Rebuild")
                        }
                    } else {
                        Button(onClick = onBuildClick) {
                            Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Build Native")
                        }
                    }
                }
            }
        }
    }
}
