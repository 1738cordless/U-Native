package org.unative.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.unative.app.R
import org.unative.app.model.WuaGameEntry
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeAccentGreen
import org.unative.app.ui.theme.UNativeCyan

@Composable
fun LibraryScreen(
    games: List<WuaGameEntry>,
    statusBanner: String?,
    onImportWuaClick: () -> Unit,
    onShareLogsClick: () -> Unit,
    onBuildClick: (WuaGameEntry) -> Unit,
    onPlayClick: (WuaGameEntry) -> Unit
) {
    val palette = LocalUNativeColors.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        // Clean Wii/Wii U-inspired frosted top bar with user's official U Native logo
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(palette.glassCard)
                .border(1.dp, palette.glassBorder, RoundedCornerShape(20.dp))
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = painterResource(R.drawable.u_native_logo),
                contentDescription = "U Native",
                contentScale = ContentScale.Fit,
                modifier = Modifier.height(30.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onShareLogsClick,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Share, contentDescription = "Share Logs", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Logs", fontSize = 12.sp)
                }
                Button(
                    onClick = onImportWuaClick,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Add .wua", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (!statusBanner.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.glassCardElevated)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text(statusBanner, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            }
        }

        Spacer(Modifier.height(16.dp))

        if (games.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 460.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(palette.glassCard)
                        .border(1.25.dp, palette.glassBorder, RoundedCornerShape(24.dp))
                        .padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        Icons.Default.SportsEsports,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(54.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Welcome to U Native",
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp,
                        color = palette.textPrimary
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Tap \"Add .wua\" to select a legally dumped Wii U Archive (.wua) from internal storage or microSD. " +
                            "U Native streams directly with zero file copying and zero console keys.",
                        color = palette.textSecondary,
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(18.dp))
                    Button(
                        onClick = onImportWuaClick,
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Select .wua Game File", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        } else {
            // Responsive Wii U Channel-inspired glass tile grid (works on portrait phones & 16:9 handhelds!)
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 195.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(bottom = 12.dp)
            ) {
                items(games, key = { it.filePath }) { game ->
                    ChannelGameTile(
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
private fun ChannelGameTile(
    game: WuaGameEntry,
    onBuildClick: () -> Unit,
    onPlayClick: () -> Unit
) {
    val palette = LocalUNativeColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(palette.glassCard)
            .border(1.25.dp, palette.glassBorder, RoundedCornerShape(22.dp))
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.glassCardElevated)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp)),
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
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    game.titleName,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = palette.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    "${game.titleId} • v${game.version}",
                    fontSize = 11.sp,
                    color = palette.textSecondary,
                    maxLines = 1
                )
            }
        }

        if (game.hasUpdate || game.hasDlc) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (game.hasUpdate) StatusPill("Update", UNativeCyan)
                if (game.hasDlc) StatusPill("DLC", UNativeAccentGreen)
            }
        }

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (game.isBuilt) {
                Button(
                    onClick = onPlayClick,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = UNativeAccentGreen),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Play", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onBuildClick,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Default.Build, contentDescription = "Rebuild", modifier = Modifier.size(15.dp))
                }
            } else {
                Button(
                    onClick = onBuildClick,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Build Native", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun StatusPill(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.18f))
            .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) {
        Text(text, color = color, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    }
}
