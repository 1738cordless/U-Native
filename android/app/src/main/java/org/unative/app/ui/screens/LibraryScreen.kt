package org.unative.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import org.unative.app.model.WuaGameEntry
import org.unative.app.ui.components.ConsoleGlassCard
import org.unative.app.ui.components.ConsolePrimaryButton
import org.unative.app.ui.components.ConsoleSecondaryButton
import org.unative.app.ui.components.ConsoleStatusPill
import org.unative.app.ui.components.consoleFocusable
import org.unative.app.ui.state.PlaytimeStats
import org.unative.app.ui.state.PlaytimeStore
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeAccentGreen
import org.unative.app.ui.theme.UNativeAmber
import org.unative.app.ui.theme.UNativeAzure
import org.unative.app.ui.theme.UNativeCyan
import org.unative.app.ui.theme.UNativeCyanGlow
import org.unative.app.ui.theme.UNativeViolet
import kotlin.math.abs

private enum class LibraryFilter(val label: String) {
    ALL("All"),
    READY("Ready"),
    UNBUILT("Needs Build")
}

private enum class LibrarySort(val label: String) {
    NAME("A–Z"),
    RECENT("Recent"),
    PLAYTIME("Most Played")
}

@Composable
fun LibraryScreen(
    games: List<WuaGameEntry>,
    statusBanner: String?,
    playtimeByTitleId: Map<String, PlaytimeStats> = emptyMap(),
    folderCount: Int = 0,
    onSelectGameFolderClick: () -> Unit = {},
    onImportWuaClick: () -> Unit = {},
    onRescanFoldersClick: () -> Unit = {},
    onShareLogsClick: () -> Unit = {},
    onBuildClick: (WuaGameEntry) -> Unit = {},
    onPlayClick: (WuaGameEntry) -> Unit = {},
    onOpenBuildTabForGame: (WuaGameEntry) -> Unit = onBuildClick,
    onDismissBanner: () -> Unit = {}
) {
    val palette = LocalUNativeColors.current
    val config = LocalConfiguration.current
    val isLandscape = config.screenWidthDp >= 640

    var activeFilter by remember { mutableStateOf(LibraryFilter.ALL) }
    var activeSort by remember { mutableStateOf(LibrarySort.NAME) }
    var focusedGamePath by remember { mutableStateOf<String?>(null) }
    var detailsGame by remember { mutableStateOf<WuaGameEntry?>(null) }

    val filteredGames = remember(games, activeFilter, activeSort, playtimeByTitleId) {
        val base = when (activeFilter) {
            LibraryFilter.ALL -> games
            LibraryFilter.READY -> games.filter { it.isBuilt }
            LibraryFilter.UNBUILT -> games.filter { !it.isBuilt }
        }
        when (activeSort) {
            LibrarySort.NAME -> base.sortedBy { it.titleName.lowercase() }
            LibrarySort.RECENT -> base.sortedByDescending {
                playtimeByTitleId[it.titleId]?.lastPlayedEpochMs ?: 0L
            }
            LibrarySort.PLAYTIME -> base.sortedByDescending {
                playtimeByTitleId[it.titleId]?.totalSeconds ?: 0L
            }
        }
    }

    val selectedGame = remember(filteredGames, focusedGamePath) {
        filteredGames.firstOrNull { it.filePath == focusedGamePath } ?: filteredGames.firstOrNull()
    }

    LaunchedEffect(filteredGames) {
        if (focusedGamePath == null || filteredGames.none { it.filePath == focusedGamePath }) {
            focusedGamePath = filteredGames.firstOrNull()?.filePath
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        // Optional transient status toast pill
        if (!statusBanner.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(palette.glassCardElevated)
                    .border(1.dp, palette.accentPrimary.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = statusBanner,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.accentPrimary,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .consoleFocusable(cornerRadius = 10.dp, onClick = onDismissBanner)
                        .padding(4.dp)
                ) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "Dismiss",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        if (games.isEmpty()) {
            // Polished Wii/Wii U-inspired Empty State — primary CTA is "Select Game Folder"!
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                ConsoleGlassCard(
                    modifier = Modifier.widthIn(max = 500.dp),
                    cornerRadius = 28.dp,
                    elevated = true,
                    contentPadding = PaddingValues(28.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(
                                            UNativeCyanGlow.copy(alpha = 0.22f),
                                            UNativeAzure.copy(alpha = 0.14f)
                                        )
                                    )
                                )
                                .border(1.2.dp, palette.glassBorder, RoundedCornerShape(22.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FolderOpen,
                                contentDescription = null,
                                tint = palette.accentPrimary,
                                modifier = Modifier.size(36.dp)
                            )
                        }

                        Spacer(Modifier.height(16.dp))

                        Text(
                            text = "Point U Native to Your Games",
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            color = palette.textPrimary,
                            textAlign = TextAlign.Center
                        )

                        Spacer(Modifier.height(8.dp))

                        Text(
                            text = "Select the folder where you store your legally dumped .wua game files on internal storage or microSD. U Native discovers and streams them directly with zero file copying.",
                            color = palette.textSecondary,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                            lineHeight = 19.sp
                        )

                        Spacer(Modifier.height(22.dp))

                        ConsolePrimaryButton(
                            text = "Select Game Folder",
                            onClick = onSelectGameFolderClick,
                            leadingIcon = {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                        )

                        Spacer(Modifier.height(10.dp))

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ConsoleSecondaryButton(
                                text = "Import Single .wua",
                                onClick = onImportWuaClick,
                                leadingIcon = {
                                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                                }
                            )
                            ConsoleSecondaryButton(
                                text = "Logs",
                                onClick = onShareLogsClick,
                                leadingIcon = {
                                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(15.dp))
                                }
                            )
                        }
                    }
                }
            }
        } else {
            // Compact Library Controls Strip (Filters + Sort + Select Game Folder)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LibraryFilter.entries.forEach { filter ->
                        val count = when (filter) {
                            LibraryFilter.ALL -> games.size
                            LibraryFilter.READY -> games.count { it.isBuilt }
                            LibraryFilter.UNBUILT -> games.count { !it.isBuilt }
                        }
                        ConsoleSecondaryButton(
                            text = "${filter.label} ($count)",
                            selected = activeFilter == filter,
                            onClick = { activeFilter = filter }
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ConsoleSecondaryButton(
                        text = activeSort.label,
                        onClick = {
                            val next = (activeSort.ordinal + 1) % LibrarySort.entries.size
                            activeSort = LibrarySort.entries[next]
                        },
                        leadingIcon = {
                            Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = "Sort", modifier = Modifier.size(15.dp))
                        }
                    )
                    if (isLandscape) {
                        ConsoleSecondaryButton(
                            text = if (folderCount > 0) "Folders ($folderCount)" else "Select Game Folder",
                            onClick = onSelectGameFolderClick,
                            leadingIcon = {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(15.dp))
                            }
                        )
                    } else {
                        ConsoleSecondaryButton(
                            text = "Folder",
                            onClick = onSelectGameFolderClick,
                            leadingIcon = {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(15.dp))
                            }
                        )
                    }
                    ConsoleSecondaryButton(
                        text = "",
                        onClick = onRescanFoldersClick,
                        leadingIcon = {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Rescan", modifier = Modifier.size(16.dp))
                        }
                    )
                }
            }

            // Wii / Wii U-Inspired Beveled Glossy Square Tile Grid!
            val gridColumns = if (isLandscape) GridCells.Fixed(5) else GridCells.Fixed(3)

            if (filteredGames.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No games match the \"${activeFilter.label}\" filter.",
                        color = palette.textSecondary,
                        fontSize = 14.sp
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = gridColumns,
                    horizontalArrangement = Arrangement.spacedBy(if (isLandscape) 14.dp else 12.dp),
                    verticalArrangement = Arrangement.spacedBy(if (isLandscape) 14.dp else 12.dp),
                    contentPadding = PaddingValues(top = 6.dp, bottom = 12.dp, start = 4.dp, end = 4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    items(filteredGames, key = { it.filePath }) { game ->
                        val isSelected = selectedGame?.filePath == game.filePath
                        val stats = playtimeByTitleId[game.titleId]
                        GlossyChannelTile(
                            game = game,
                            playtimeStats = stats,
                            isSelected = isSelected,
                            onFocused = { focusedGamePath = game.filePath },
                            onClick = {
                                if (isSelected) {
                                    // Second tap or controller A on selected tile triggers Play/Build!
                                    if (game.isBuilt) onPlayClick(game) else onBuildClick(game)
                                } else {
                                    focusedGamePath = game.filePath
                                }
                            }
                        )
                    }
                }
            }

            // Bottom Floating Selected-Game Hero Pill (inspired directly by Reference Image 2!)
            if (selectedGame != null) {
                val stats = playtimeByTitleId[selectedGame.titleId]
                SelectedGameHeroDock(
                    game = selectedGame,
                    playtimeStats = stats,
                    onPlayClick = { onPlayClick(selectedGame) },
                    onBuildClick = { onBuildClick(selectedGame) },
                    onDetailsClick = { detailsGame = selectedGame },
                    modifier = Modifier.padding(top = 4.dp, bottom = 10.dp)
                )
            }
        }
    }

    // Rich Game Details & Playtime Modal
    detailsGame?.let { game ->
        GameDetailsDialog(
            game = game,
            playtimeStats = playtimeByTitleId[game.titleId],
            onDismiss = { detailsGame = null },
            onPlayClick = {
                detailsGame = null
                onPlayClick(game)
            },
            onBuildClick = {
                detailsGame = null
                onBuildClick(game)
            },
            onOpenBuilderClick = {
                detailsGame = null
                onOpenBuildTabForGame(game)
            },
            onShareLogsClick = {
                onShareLogsClick()
            }
        )
    }
}

/**
 * Wii / Wii U-inspired glossy beveled 1:1 square channel tile.
 * Displays crisp game art inside a ceramic frame, built status badge, playtime chip,
 * and glowing cyan focus halo when highlighted via touch or controller.
 */
@Composable
private fun GlossyChannelTile(
    game: WuaGameEntry,
    playtimeStats: PlaytimeStats?,
    isSelected: Boolean,
    onFocused: () -> Unit,
    onClick: () -> Unit
) {
    val palette = LocalUNativeColors.current
    val outerShape = RoundedCornerShape(20.dp)
    val innerShape = RoundedCornerShape(15.dp)
    val playtimeLabel = PlaytimeStore.formatCompactPlaytime(playtimeStats?.totalSeconds ?: 0L)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .shadow(
                elevation = if (isSelected) 12.dp else 6.dp,
                shape = outerShape,
                ambientColor = Color.Black.copy(alpha = if (palette.isDark) 0.45f else 0.14f),
                spotColor = if (isSelected) UNativeCyanGlow.copy(alpha = 0.4f) else Color.Black.copy(alpha = 0.1f)
            )
            .consoleFocusable(
                cornerRadius = 20.dp,
                scaleOnFocus = 1.05f,
                isSelected = isSelected,
                onFocused = onFocused,
                onClick = onClick
            )
            .background(palette.tileFrame, outerShape)
            .border(
                width = 1.2.dp,
                brush = Brush.verticalGradient(
                    listOf(
                        palette.glassHighlightTop.copy(alpha = if (palette.isDark) 0.22f else 0.95f),
                        palette.glassBorder
                    )
                ),
                shape = outerShape
            )
            .padding(5.dp)
    ) {
        // Inner Game Artwork Surface
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(innerShape)
                .background(palette.tileSurface)
        ) {
            if (game.icon != null) {
                Image(
                    bitmap = game.icon.asImageBitmap(),
                    contentDescription = game.titleName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                GeneratedTileArtwork(titleName = game.titleName)
            }

            // Subtle glossy top specular crescent sheen (tactile Wii/Wii U ceramic feel)
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.22f),
                            Color.White.copy(alpha = 0.04f),
                            Color.Transparent
                        ),
                        startY = 0f,
                        endY = size.height * 0.42f
                    )
                )
            }

            // Top-right Native Built Status Badge
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(CircleShape)
                    .background(
                        if (game.isBuilt) UNativeAccentGreen.copy(alpha = 0.92f)
                        else Color.Black.copy(alpha = 0.52f)
                    )
                    .border(1.dp, Color.White.copy(alpha = 0.7f), CircleShape)
                    .padding(4.dp)
            ) {
                Icon(
                    imageVector = if (game.isBuilt) Icons.Rounded.CheckCircle else Icons.Rounded.Build,
                    contentDescription = if (game.isBuilt) "Native Build Ready" else "Needs Build",
                    tint = Color.White,
                    modifier = Modifier.size(12.dp)
                )
            }

            // Bottom subtle frosted playtime pill (shown when the game has recorded playtime)
            if (playtimeLabel.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.Black.copy(alpha = 0.62f))
                        .border(0.8.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = UNativeCyanGlow,
                        modifier = Modifier.size(10.dp)
                    )
                    Text(
                        text = playtimeLabel,
                        color = Color.White,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun GeneratedTileArtwork(titleName: String) {
    val palettes = listOf(
        listOf(Color(0xFF0096D6), Color(0xFF004E89)),
        listOf(Color(0xFF1EC98B), Color(0xFF0B6E4F)),
        listOf(Color(0xFF7B74FF), Color(0xFF3E3699)),
        listOf(Color(0xFFF5A524), Color(0xFFC2590A)),
        listOf(Color(0xFFEF5A6F), Color(0xFF8F1D3A))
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
                color = Color.White.copy(alpha = 0.12f),
                radius = size.minDimension * 0.55f,
                center = Offset(size.width * 0.85f, size.height * 0.15f)
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(8.dp)
        ) {
            Text(
                text = initials,
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = titleName,
                color = Color.White.copy(alpha = 0.9f),
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 12.sp
            )
        }
    }
}

/**
 * Floating frosted bottom hero bar showing the currently highlighted game's full title,
 * build status, playtime, and instant Play / Build / Details controls.
 */
@Composable
private fun SelectedGameHeroDock(
    game: WuaGameEntry,
    playtimeStats: PlaytimeStats?,
    onPlayClick: () -> Unit,
    onBuildClick: () -> Unit,
    onDetailsClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(22.dp)
    val playtimeText = PlaytimeStore.formatPlaytime(playtimeStats?.totalSeconds ?: 0L)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .shadow(10.dp, shape, ambientColor = Color.Black.copy(alpha = 0.16f))
            .clip(shape)
            .background(palette.glassCardElevated)
            .border(
                width = 1.2.dp,
                brush = Brush.verticalGradient(
                    listOf(
                        palette.glassHighlightTop.copy(alpha = if (palette.isDark) 0.18f else 0.95f),
                        palette.glassBorder
                    )
                ),
                shape = shape
            )
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = game.titleName,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Bold,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ConsoleStatusPill(
                    text = if (game.isBuilt) "Native Ready" else "Not Built",
                    accentColor = if (game.isBuilt) UNativeAccentGreen else UNativeAmber
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = palette.textSecondary,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = playtimeText,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.textSecondary
                    )
                }
                if (game.hasUpdate) ConsoleStatusPill("Update", UNativeCyan)
                if (game.hasDlc) ConsoleStatusPill("DLC", UNativeViolet)
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ConsoleSecondaryButton(
                text = "Details",
                onClick = onDetailsClick,
                leadingIcon = {
                    Icon(Icons.Rounded.Info, contentDescription = null, modifier = Modifier.size(16.dp))
                }
            )
            if (game.isBuilt) {
                ConsolePrimaryButton(
                    text = "Play",
                    accentStart = UNativeAccentGreen,
                    accentEnd = Color(0xFF0E9F6E),
                    onClick = onPlayClick,
                    leadingIcon = {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                )
            } else {
                ConsolePrimaryButton(
                    text = "Build Native",
                    onClick = onBuildClick,
                    leadingIcon = {
                        Icon(Icons.Rounded.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                )
            }
        }
    }
}

@Composable
private fun GameDetailsDialog(
    game: WuaGameEntry,
    playtimeStats: PlaytimeStats?,
    onDismiss: () -> Unit,
    onPlayClick: () -> Unit,
    onBuildClick: () -> Unit,
    onOpenBuilderClick: () -> Unit,
    onShareLogsClick: () -> Unit
) {
    val palette = LocalUNativeColors.current
    val totalPlaytime = PlaytimeStore.formatPlaytime(playtimeStats?.totalSeconds ?: 0L)
    val lastPlayed = PlaytimeStore.formatRelativeLastPlayed(playtimeStats?.lastPlayedEpochMs ?: 0L)
    val sessions = playtimeStats?.sessionCount ?: 0

    Dialog(onDismissRequest = onDismiss) {
        ConsoleGlassCard(
            modifier = Modifier.widthIn(min = 320.dp, max = 520.dp),
            cornerRadius = 26.dp,
            elevated = true,
            contentPadding = PaddingValues(22.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(palette.tileSurface)
                        .border(1.2.dp, palette.glassBorder, RoundedCornerShape(18.dp))
                ) {
                    if (game.icon != null) {
                        Image(
                            bitmap = game.icon.asImageBitmap(),
                            contentDescription = game.titleName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        GeneratedTileArtwork(game.titleName)
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = game.titleName,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (game.publisher.isNotBlank()) {
                        Text(
                            text = game.publisher,
                            fontSize = 12.sp,
                            color = palette.textSecondary
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ConsoleStatusPill(
                            text = if (game.isBuilt) "Native Built" else "Needs Build",
                            accentColor = if (game.isBuilt) UNativeAccentGreen else UNativeAmber
                        )
                        ConsoleStatusPill("v${game.version}", palette.accentPrimary)
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = palette.divider)
            Spacer(Modifier.height(14.dp))

            // Playtime & Activity Metrics Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricMiniBox(
                    label = "Playtime",
                    value = totalPlaytime,
                    accent = UNativeCyanGlow,
                    modifier = Modifier.weight(1f)
                )
                MetricMiniBox(
                    label = "Sessions",
                    value = "$sessions",
                    accent = UNativeAccentGreen,
                    modifier = Modifier.weight(1f)
                )
                MetricMiniBox(
                    label = "Last Played",
                    value = lastPlayed,
                    accent = UNativeViolet,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(12.dp))

            // Technical archive details
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.glassCardSubtle)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("Title ID: ${game.titleId}", fontSize = 11.5.sp, color = palette.textSecondary)
                Text("Executable: ${game.mainRpx.ifBlank { "Auto-detected RPX" }}", fontSize = 11.5.sp, color = palette.textSecondary)
                val extras = buildList {
                    if (game.hasUpdate) add("Official Update Included")
                    if (game.hasDlc) add("DLC Included")
                }.joinToString(" • ")
                if (extras.isNotEmpty()) {
                    Text(extras, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = palette.accentPrimary)
                }
            }

            Spacer(Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (game.isBuilt) {
                    ConsolePrimaryButton(
                        text = "Play Now",
                        accentStart = UNativeAccentGreen,
                        accentEnd = Color(0xFF0E9F6E),
                        onClick = onPlayClick,
                        modifier = Modifier.weight(1f),
                        leadingIcon = { Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp)) }
                    )
                    ConsoleSecondaryButton(
                        text = "Rebuild",
                        onClick = onBuildClick,
                        leadingIcon = { Icon(Icons.Rounded.Build, null, Modifier.size(15.dp)) }
                    )
                } else {
                    ConsolePrimaryButton(
                        text = "Build Native AOT",
                        onClick = onBuildClick,
                        modifier = Modifier.weight(1f),
                        leadingIcon = { Icon(Icons.Rounded.Build, null, Modifier.size(16.dp)) }
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                ConsoleSecondaryButton(
                    text = "Build Workbench",
                    onClick = onOpenBuilderClick,
                    leadingIcon = { Icon(Icons.Rounded.History, null, Modifier.size(15.dp)) }
                )
                ConsoleSecondaryButton(
                    text = "Share Logs",
                    onClick = onShareLogsClick,
                    leadingIcon = { Icon(Icons.Rounded.Share, null, Modifier.size(15.dp)) }
                )
                ConsoleSecondaryButton(
                    text = "Close",
                    onClick = onDismiss
                )
            }
        }
    }
}

@Composable
private fun MetricMiniBox(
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
            .padding(horizontal = 10.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, fontSize = 10.sp, color = palette.textSecondary)
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
