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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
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
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.launch
import org.unative.app.model.WuaGameEntry
import org.unative.app.ui.components.ConsoleGlassCard
import org.unative.app.ui.components.ConsolePrimaryButton
import org.unative.app.ui.components.ConsoleRailIconButton
import org.unative.app.ui.components.ConsoleSecondaryButton
import org.unative.app.ui.components.ConsoleStatusPill
import org.unative.app.ui.components.consoleFocusable
import org.unative.app.ui.state.PlaytimeStats
import org.unative.app.ui.state.PlaytimeStore
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeAccentGreen
import org.unative.app.ui.theme.UNativeAmber
import org.unative.app.ui.theme.UNativeCyan
import org.unative.app.ui.theme.UNativeCyanGlow
import org.unative.app.ui.theme.UNativeViolet
import kotlin.math.abs

private enum class LibraryViewFilter(val label: String) {
    ALL("All Titles"),
    COMPILED("Compiled"),
    PENDING("Not Compiled")
}

private enum class LibrarySortOrder(val label: String) {
    ALPHABETICAL("Alphabetical"),
    RECENTLY_PLAYED("Recently Played"),
    MOST_PLAYED("Most Played")
}

@Composable
fun LibraryScreen(
    games: List<WuaGameEntry>,
    statusBanner: String?,
    playtimeByTitleId: Map<String, PlaytimeStats> = emptyMap(),
    folderCount: Int = 0,
    controllerConnected: Boolean = false,
    onSelectGameFolderClick: () -> Unit = {},
    onImportWuaClick: () -> Unit = {},
    onRescanFoldersClick: () -> Unit = {},
    onShareLogsClick: () -> Unit = {},
    onBuildClick: (WuaGameEntry) -> Unit = {},
    onPlayClick: (WuaGameEntry) -> Unit = {},
    onOpenBuildTabForGame: (WuaGameEntry) -> Unit = onBuildClick,
    onSelectGame: (WuaGameEntry) -> Unit = {},
    onDismissBanner: () -> Unit = {}
) {
    val palette = LocalUNativeColors.current
    val config = LocalConfiguration.current
    val isLandscape = config.screenWidthDp >= 640
    val scope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()
    val firstTileFocus = remember { FocusRequester() }

    var activeFilter by remember { mutableStateOf(LibraryViewFilter.ALL) }
    var activeSort by remember { mutableStateOf(LibrarySortOrder.ALPHABETICAL) }
    var focusedGamePath by remember { mutableStateOf<String?>(null) }
    var detailsGame by remember { mutableStateOf<WuaGameEntry?>(null) }
    var showFilterSheet by remember { mutableStateOf(false) }

    val filteredGames = remember(games, activeFilter, activeSort, playtimeByTitleId) {
        val base = when (activeFilter) {
            LibraryViewFilter.ALL -> games
            LibraryViewFilter.COMPILED -> games.filter { it.isBuilt }
            LibraryViewFilter.PENDING -> games.filter { !it.isBuilt }
        }
        when (activeSort) {
            LibrarySortOrder.ALPHABETICAL -> base.sortedBy { it.titleName.lowercase() }
            LibrarySortOrder.RECENTLY_PLAYED -> base.sortedByDescending {
                playtimeByTitleId[it.titleId]?.lastPlayedEpochMs ?: 0L
            }
            LibrarySortOrder.MOST_PLAYED -> base.sortedByDescending {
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

    // Request initial controller focus cleanly when library populates
    LaunchedEffect(filteredGames.isNotEmpty()) {
        if (filteredGames.isNotEmpty()) {
            try {
                firstTileFocus.requestFocus()
            } catch (_: Exception) {
            }
        }
    }

    val hasActiveFilterOrSort = activeFilter != LibraryViewFilter.ALL || activeSort != LibrarySortOrder.ALPHABETICAL

    Row(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.key == Key.ButtonX && selectedGame != null && detailsGame == null) {
                    detailsGame = selectedGame
                    true
                } else false
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Center Content Column (Grid + Floating Bottom Title Pill)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(horizontal = if (isLandscape) 12.dp else 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Optional transient status toast
            if (!statusBanner.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.pillBackground)
                        .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = statusBanner,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.accentPrimary,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Box(
                        modifier = Modifier
                            .consoleFocusable(cornerRadius = 8.dp, onClick = onDismissBanner)
                            .padding(3.dp)
                    ) {
                        Icon(Icons.Rounded.Close, "Dismiss", tint = palette.textSecondary, modifier = Modifier.size(15.dp))
                    }
                }
            }

            if (games.isEmpty()) {
                // Clean, calm empty state centered on screen
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    ConsoleGlassCard(
                        modifier = Modifier.widthIn(max = 460.dp),
                        cornerRadius = 22.dp,
                        elevated = true,
                        contentPadding = PaddingValues(26.dp)
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(palette.accentPrimary.copy(alpha = 0.12f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FolderOpen,
                                    contentDescription = null,
                                    tint = palette.accentPrimary,
                                    modifier = Modifier.size(30.dp)
                                )
                            }

                            Spacer(Modifier.height(14.dp))

                            Text(
                                text = "Select Your Game Folder",
                                fontWeight = FontWeight.Bold,
                                fontSize = 19.sp,
                                color = palette.textPrimary,
                                textAlign = TextAlign.Center
                            )

                            Spacer(Modifier.height(6.dp))

                            Text(
                                text = "Point U Native to the folder holding your .wua files on internal storage or microSD.",
                                color = palette.textSecondary,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                                lineHeight = 19.sp
                            )

                            Spacer(Modifier.height(20.dp))

                            ConsolePrimaryButton(
                                text = "Select Game Folder",
                                onClick = onSelectGameFolderClick,
                                modifier = Modifier.focusRequester(firstTileFocus),
                                leadingIcon = {
                                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(17.dp))
                                }
                            )

                            Spacer(Modifier.height(10.dp))

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ConsoleSecondaryButton(
                                    text = "Import Single .wua",
                                    onClick = onImportWuaClick,
                                    leadingIcon = { Icon(Icons.Rounded.Add, null, Modifier.size(15.dp)) }
                                )
                                ConsoleSecondaryButton(
                                    text = "Logs",
                                    onClick = onShareLogsClick,
                                    leadingIcon = { Icon(Icons.Rounded.Share, null, Modifier.size(15.dp)) }
                                )
                            }
                        }
                    }
                }
            } else {
                // Portrait compact utility row (in landscape these live in the clean right rail!)
                if (!isLandscape) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ConsoleRailIconButton(
                                icon = Icons.Rounded.FolderOpen,
                                contentDescription = "Select Game Folder",
                                accentColor = Color(0xFFE08B15),
                                onClick = onSelectGameFolderClick
                            )
                            ConsoleRailIconButton(
                                icon = Icons.Rounded.Tune,
                                contentDescription = "Filter and Sort",
                                accentColor = UNativeCyan,
                                showBadgeDot = hasActiveFilterOrSort,
                                badgeColor = UNativeCyan,
                                onClick = { showFilterSheet = true }
                            )
                            ConsoleRailIconButton(
                                icon = Icons.Rounded.Refresh,
                                contentDescription = "Rescan Folders",
                                accentColor = palette.textSecondary,
                                onClick = onRescanFoldersClick
                            )
                        }
                    }
                }

                // Spacious Console Tile Grid (5 columns landscape, 3 columns portrait — Reference Image 2 & 3 style!)
                val gridColumns = if (isLandscape) GridCells.Fixed(5) else GridCells.Fixed(3)

                if (filteredGames.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "No games in \"${activeFilter.label}\"",
                                color = palette.textSecondary,
                                fontSize = 14.sp
                            )
                            ConsoleSecondaryButton(
                                text = "Show All Titles",
                                onClick = { activeFilter = LibraryViewFilter.ALL }
                            )
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = gridColumns,
                        horizontalArrangement = Arrangement.spacedBy(if (isLandscape) 16.dp else 14.dp),
                        verticalArrangement = Arrangement.spacedBy(if (isLandscape) 16.dp else 14.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        itemsIndexed(filteredGames, key = { _, g -> g.filePath }) { idx, game ->
                            val isSelected = selectedGame?.filePath == game.filePath
                            val stats = playtimeByTitleId[game.titleId]
                            ConsoleGameTile(
                                game = game,
                                playtimeStats = stats,
                                isSelected = isSelected,
                                modifier = if (idx == 0) Modifier.focusRequester(firstTileFocus) else Modifier,
                                onFocused = {
                                    focusedGamePath = game.filePath
                                    scope.launch {
                                        gridState.animateScrollToItem(idx)
                                    }
                                },
                                onClick = {
                                    if (isSelected) {
                                        if (game.isBuilt) onPlayClick(game) else onBuildClick(game)
                                    } else {
                                        focusedGamePath = game.filePath
                                    }
                                }
                            )
                        }
                    }
                }

                // Clean Centered Floating Title & Action Pill + Page Indicator Dots (Reference Image 2!)
                if (selectedGame != null) {
                    val stats = playtimeByTitleId[selectedGame.titleId]
                    val pageSize = if (isLandscape) 15 else 9
                    val pageCount = ((filteredGames.size - 1) / pageSize + 1).coerceAtLeast(1)
                    val currentPage by remember(gridState, pageSize, pageCount) {
                        derivedStateOf {
                            (gridState.firstVisibleItemIndex / pageSize).coerceIn(0, pageCount - 1)
                        }
                    }

                    FloatingSelectedTitlePill(
                        game = selectedGame,
                        playtimeStats = stats,
                        onPlayClick = { onPlayClick(selectedGame) },
                        onBuildClick = { onBuildClick(selectedGame) },
                        onDetailsClick = { detailsGame = selectedGame },
                        modifier = Modifier.padding(top = 6.dp, bottom = 6.dp)
                    )

                    if (pageCount > 1) {
                        Row(
                            modifier = Modifier
                                .padding(bottom = 8.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(palette.pillBackground)
                                .border(1.dp, palette.glassBorder, RoundedCornerShape(999.dp))
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            for (p in 0 until pageCount) {
                                val active = p == currentPage
                                Box(
                                    modifier = Modifier
                                        .height(6.dp)
                                        .width(if (active) 16.dp else 6.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (active) palette.focusRingPrimary
                                            else palette.textMuted.copy(alpha = 0.45f)
                                        )
                                )
                            }
                        }
                    } else {
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        }

        // Right Floating Utility Icon Rail (Landscape / Handheld — Reference Image 2 symmetry!)
        if (isLandscape) {
            Column(
                modifier = Modifier.padding(start = 6.dp, end = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ConsoleRailIconButton(
                    icon = Icons.Rounded.FolderOpen,
                    contentDescription = if (folderCount > 0) "Game Folders ($folderCount)" else "Select Game Folder",
                    accentColor = Color(0xFFE08B15),
                    showBadgeDot = folderCount > 0,
                    badgeColor = Color(0xFFE08B15),
                    onClick = onSelectGameFolderClick
                )
                ConsoleRailIconButton(
                    icon = Icons.Rounded.Tune,
                    contentDescription = "Filter and Sort Library",
                    accentColor = UNativeCyan,
                    showBadgeDot = hasActiveFilterOrSort,
                    badgeColor = UNativeCyan,
                    onClick = { showFilterSheet = true }
                )
                ConsoleRailIconButton(
                    icon = if (controllerConnected) Icons.Rounded.SportsEsports else Icons.Rounded.Refresh,
                    contentDescription = if (controllerConnected) "Controller Active • Rescan" else "Rescan Folders",
                    accentColor = if (controllerConnected) UNativeAccentGreen else palette.textSecondary,
                    showBadgeDot = controllerConnected,
                    badgeColor = UNativeAccentGreen,
                    onClick = onRescanFoldersClick
                )
            }
        }
    }

    // Unique U Native Library Filter & Sort Popover Dialog
    if (showFilterSheet) {
        LibraryFilterSortDialog(
            activeFilter = activeFilter,
            activeSort = activeSort,
            totalGames = games.size,
            compiledCount = games.count { it.isBuilt },
            pendingCount = games.count { !it.isBuilt },
            onFilterSelected = { activeFilter = it },
            onSortSelected = { activeSort = it },
            onSelectFolderClick = {
                showFilterSheet = false
                onSelectGameFolderClick()
            },
            onImportSingleWuaClick = {
                showFilterSheet = false
                onImportWuaClick()
            },
            onRescanClick = {
                showFilterSheet = false
                onRescanFoldersClick()
            },
            onDismiss = { showFilterSheet = false }
        )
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
                onSelectGame(game)
                onShareLogsClick()
            }
        )
    }
}

/**
 * Clean, beveled Wii U / Reference Image 2 square game tile.
 * Crisp ceramic frame, full-bleed artwork, subtle compiled dot, optional playtime chip,
 * and smooth sky-blue focus ring.
 */
@Composable
private fun ConsoleGameTile(
    game: WuaGameEntry,
    playtimeStats: PlaytimeStats?,
    isSelected: Boolean,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    val outerShape = RoundedCornerShape(19.dp)
    val innerShape = RoundedCornerShape(13.dp)
    val playtimeLabel = PlaytimeStore.formatCompactPlaytime(playtimeStats?.totalSeconds ?: 0L)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .consoleFocusable(
                cornerRadius = 19.dp,
                scaleOnFocus = 1.04f,
                isSelected = isSelected,
                breatheWhenSelected = false,
                onFocused = onFocused,
                onClick = onClick
            )
            .shadow(
                elevation = if (isSelected) 9.dp else 4.dp,
                shape = outerShape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = if (palette.isDark) 0.42f else 0.13f),
                spotColor = Color.Black.copy(alpha = if (palette.isDark) 0.42f else 0.13f)
            )
            .background(palette.tileFrame, outerShape)
            .border(1.dp, palette.glassBorder, outerShape)
            .padding(6.dp)
    ) {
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

            // Minimal emerald compiled dot (clean, never obscures artwork!)
            if (game.isBuilt) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(UNativeAccentGreen)
                        .border(1.5.dp, Color.White, CircleShape)
                )
            }

            // Compact playtime badge (only shown once played)
            if (playtimeLabel.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.62f))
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
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun GeneratedTileArtwork(titleName: String) {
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
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(8.dp)
        ) {
            Text(
                text = initials,
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = titleName,
                color = Color.White.copy(alpha = 0.9f),
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 12.sp
            )
        }
    }
}

/**
 * Clean centered floating title & action pill at the bottom of the Library
 * (echoes Reference Image 2's clean centered title capsule).
 */
@Composable
private fun FloatingSelectedTitlePill(
    game: WuaGameEntry,
    playtimeStats: PlaytimeStats?,
    onPlayClick: () -> Unit,
    onBuildClick: () -> Unit,
    onDetailsClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(20.dp)
    val playtimeText = PlaytimeStore.formatPlaytime(playtimeStats?.totalSeconds ?: 0L)

    Row(
        modifier = modifier
            .widthIn(max = 620.dp)
            .fillMaxWidth()
            .shadow(6.dp, shape, ambientColor = Color.Black.copy(alpha = 0.10f))
            .clip(shape)
            .background(palette.pillBackground)
            .border(1.dp, palette.glassBorder, shape)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        AnimatedContent(
            targetState = game,
            transitionSpec = { fadeIn(tween(140)) togetherWith fadeOut(tween(100)) },
            label = "selectedTitleFade",
            modifier = Modifier.weight(1f).padding(end = 12.dp)
        ) { target ->
            Column {
                Text(
                    text = target.titleName,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (target.isBuilt) "Compiled" else "Not Compiled",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (target.isBuilt) UNativeAccentGreen else UNativeAmber
                    )
                    Text("•", fontSize = 11.sp, color = palette.textMuted)
                    Text(
                        text = playtimeText,
                        fontSize = 11.sp,
                        color = palette.textSecondary
                    )
                    if (target.hasUpdate) ConsoleStatusPill("Update", UNativeCyan)
                    if (target.hasDlc) ConsoleStatusPill("DLC", UNativeViolet)
                }
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ConsoleSecondaryButton(
                text = "",
                onClick = onDetailsClick,
                leadingIcon = { Icon(Icons.Rounded.Info, contentDescription = "Game Details", modifier = Modifier.size(18.dp)) }
            )
            if (game.isBuilt) {
                ConsolePrimaryButton(
                    text = "Play",
                    accentStart = UNativeAccentGreen,
                    accentEnd = UNativeAccentGreen,
                    onClick = onPlayClick,
                    leadingIcon = { Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp)) }
                )
            } else {
                ConsolePrimaryButton(
                    text = "Build",
                    onClick = onBuildClick,
                    leadingIcon = { Icon(Icons.Rounded.Build, null, Modifier.size(16.dp)) }
                )
            }
        }
    }
}

@Composable
private fun LibraryFilterSortDialog(
    activeFilter: LibraryViewFilter,
    activeSort: LibrarySortOrder,
    totalGames: Int,
    compiledCount: Int,
    pendingCount: Int,
    onFilterSelected: (LibraryViewFilter) -> Unit,
    onSortSelected: (LibrarySortOrder) -> Unit,
    onSelectFolderClick: () -> Unit,
    onImportSingleWuaClick: () -> Unit,
    onRescanClick: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalUNativeColors.current
    Dialog(onDismissRequest = onDismiss) {
        ConsoleGlassCard(
            modifier = Modifier.widthIn(min = 310.dp, max = 460.dp),
            cornerRadius = 22.dp,
            elevated = true,
            contentPadding = PaddingValues(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Library View", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                Box(
                    modifier = Modifier
                        .consoleFocusable(cornerRadius = 8.dp, onClick = onDismiss)
                        .padding(4.dp)
                ) {
                    Icon(Icons.Rounded.Close, "Close", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                }
            }

            Spacer(Modifier.height(14.dp))
            Text("Show", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.textSecondary)
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LibraryViewFilter.entries.forEach { f ->
                    val count = when (f) {
                        LibraryViewFilter.ALL -> totalGames
                        LibraryViewFilter.COMPILED -> compiledCount
                        LibraryViewFilter.PENDING -> pendingCount
                    }
                    ConsoleSecondaryButton(
                        text = "${f.label} ($count)",
                        selected = activeFilter == f,
                        onClick = { onFilterSelected(f) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Text("Sort By", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.textSecondary)
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LibrarySortOrder.entries.forEach { s ->
                    ConsoleSecondaryButton(
                        text = s.label,
                        selected = activeSort == s,
                        onClick = { onSortSelected(s) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = palette.divider)
            Spacer(Modifier.height(12.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ConsoleSecondaryButton(
                    text = "Select Folder",
                    onClick = onSelectFolderClick,
                    modifier = Modifier.weight(1f),
                    leadingIcon = { Icon(Icons.Rounded.FolderOpen, null, Modifier.size(15.dp)) }
                )
                ConsoleSecondaryButton(
                    text = "Add .wua",
                    onClick = onImportSingleWuaClick,
                    modifier = Modifier.weight(1f),
                    leadingIcon = { Icon(Icons.Rounded.Add, null, Modifier.size(15.dp)) }
                )
                ConsoleSecondaryButton(
                    text = "Rescan",
                    onClick = onRescanClick,
                    leadingIcon = { Icon(Icons.Rounded.Refresh, null, Modifier.size(15.dp)) }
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
            modifier = Modifier.widthIn(min = 320.dp, max = 500.dp),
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
                        .size(68.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(palette.tileSurface)
                        .border(1.dp, palette.glassBorder, RoundedCornerShape(16.dp))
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
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (game.publisher.isNotBlank()) {
                        Text(game.publisher, fontSize = 12.sp, color = palette.textSecondary)
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ConsoleStatusPill(
                            text = if (game.isBuilt) "Compiled" else "Not Compiled",
                            accentColor = if (game.isBuilt) UNativeAccentGreen else UNativeAmber
                        )
                        ConsoleStatusPill("v${game.version}", palette.accentPrimary)
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = palette.divider)
            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricMiniBox("Playtime", totalPlaytime, Modifier.weight(1f))
                MetricMiniBox("Sessions", "$sessions", Modifier.weight(1f))
                MetricMiniBox("Last Played", lastPlayed, Modifier.weight(1f))
            }

            Spacer(Modifier.height(10.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.glassCardSubtle)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text("Title ID: ${game.titleId}", fontSize = 11.5.sp, color = palette.textSecondary)
                Text("Executable: ${game.mainRpx.ifBlank { "Auto-detected RPX" }}", fontSize = 11.5.sp, color = palette.textSecondary)
            }

            Spacer(Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (game.isBuilt) {
                    ConsolePrimaryButton(
                        text = "Play",
                        accentStart = UNativeAccentGreen,
                        accentEnd = UNativeAccentGreen,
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
                        text = "Build Native",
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
                    text = "Build Tab",
                    onClick = onOpenBuilderClick,
                    leadingIcon = { Icon(Icons.Rounded.History, null, Modifier.size(15.dp)) }
                )
                ConsoleSecondaryButton(
                    text = "Logs",
                    onClick = onShareLogsClick,
                    leadingIcon = { Icon(Icons.Rounded.Share, null, Modifier.size(15.dp)) }
                )
                ConsoleSecondaryButton(text = "Close", onClick = onDismiss)
            }
        }
    }
}

@Composable
private fun MetricMiniBox(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(palette.glassCardSubtle)
            .border(1.dp, palette.glassBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, fontSize = 10.sp, color = palette.textSecondary)
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
