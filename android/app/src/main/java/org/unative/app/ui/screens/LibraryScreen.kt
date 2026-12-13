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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.launch
import org.unative.app.model.WuaGameEntry
import org.unative.app.ui.components.ConsoleGlassCard
import org.unative.app.ui.components.ConsolePrimaryButton
import org.unative.app.ui.components.ConsoleSecondaryButton
import org.unative.app.ui.components.consoleFocusable
import org.unative.app.ui.components.explicitBreathingCursor
import org.unative.app.ui.state.PerGameProfile
import org.unative.app.ui.state.PlaytimeStats
import org.unative.app.ui.state.PlaytimeStore
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeAccentGreen
import org.unative.app.ui.theme.UNativeCyan
import org.unative.app.ui.theme.UNativeCyanGlow
import kotlin.math.abs

/**
 * Deterministic Home / Library navigation commands routed from MainActivity.
 * Eliminates unpredictable 2D Android focus-search jumps and guarantees silky 1:1 grid traversal.
 */
enum class HomeNavCommand {
    UP, DOWN, LEFT, RIGHT, CONFIRM, DETAILS
}

data class HomeNavEvent(
    val command: HomeNavCommand,
    val seq: Long
)

private enum class LibraryViewFilter(val label: String) {
    ALL("All Titles"),
    COMPILED("Built"),
    PENDING("Needs Build")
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
    perGameProfiles: Map<String, PerGameProfile> = emptyMap(),
    isGridFocused: Boolean = true,
    navEvent: HomeNavEvent? = null,
    showFilterDialog: Boolean = false,
    onRequestFocusTopBar: () -> Unit = {},
    onRequestFocusGrid: () -> Unit = {},
    onDismissFilterDialog: () -> Unit = {},
    onFilterActiveChanged: (Boolean) -> Unit = {},
    onSelectGameFolderClick: () -> Unit = {},
    onImportWuaClick: () -> Unit = {},
    onRescanFoldersClick: () -> Unit = {},
    onShareLogsClick: () -> Unit = {},
    onOpenGamePage: (WuaGameEntry, Int) -> Unit = { _, _ -> },
    onPlayClick: (WuaGameEntry) -> Unit = {},
    onSelectGame: (WuaGameEntry) -> Unit = {},
    onDismissBanner: () -> Unit = {}
) {
    val palette = LocalUNativeColors.current
    val config = LocalConfiguration.current
    val isLandscape = config.screenWidthDp >= 640
    val cols = if (isLandscape) 5 else 3
    val rows = if (isLandscape) 3 else 4
    val pageSize = cols * rows
    val scope = rememberCoroutineScope()

    var activeFilter by remember { mutableStateOf(LibraryViewFilter.ALL) }
    var activeSort by remember { mutableStateOf(LibrarySortOrder.ALPHABETICAL) }
    var selectedIndex by remember { mutableIntStateOf(0) }
    var emptyStateFocus by remember { mutableIntStateOf(0) } // 0 = Select Folder, 1 = Import .wua, 2 = Share Log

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

    // Clamp selectedIndex cleanly whenever the list changes
    LaunchedEffect(filteredGames.size) {
        if (filteredGames.isEmpty()) {
            selectedIndex = 0
        } else if (selectedIndex >= filteredGames.size) {
            selectedIndex = filteredGames.lastIndex
        }
    }

    val selectedGame = filteredGames.getOrNull(selectedIndex)
    LaunchedEffect(selectedGame) {
        if (selectedGame != null) onSelectGame(selectedGame)
    }

    val hasActiveFilterOrSort = activeFilter != LibraryViewFilter.ALL || activeSort != LibrarySortOrder.ALPHABETICAL
    LaunchedEffect(hasActiveFilterOrSort) {
        onFilterActiveChanged(hasActiveFilterOrSort)
    }

    val pageCount = ((filteredGames.size - 1).coerceAtLeast(0) / pageSize) + 1
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { pageCount })

    // Keep HorizontalPager smoothly synced with controller selection
    LaunchedEffect(selectedIndex, pageSize, pageCount) {
        if (filteredGames.isNotEmpty()) {
            val targetPage = (selectedIndex / pageSize).coerceIn(0, pageCount - 1)
            if (pagerState.currentPage != targetPage) {
                pagerState.animateScrollToPage(targetPage)
            }
        }
    }

    // Handle deterministic controller commands for the Library grid (100% predictable spatial traversal!)
    val currentGames by rememberUpdatedState(games)
    val currentFiltered by rememberUpdatedState(filteredGames)
    val currentIsGridFocused by rememberUpdatedState(isGridFocused)

    var lastHandledNavSeq by remember { mutableLongStateOf(navEvent?.seq ?: 0L) }

    LaunchedEffect(navEvent?.seq) {
        val ev = navEvent ?: return@LaunchedEffect
        if (ev.seq <= lastHandledNavSeq) return@LaunchedEffect
        lastHandledNavSeq = ev.seq
        if (!currentIsGridFocused || showFilterDialog) return@LaunchedEffect

        val list = currentFiltered
        if (list.isEmpty()) {
            // Empty because of an active filter vs truly empty library
            if (currentGames.isNotEmpty()) {
                when (ev.command) {
                    HomeNavCommand.UP -> onRequestFocusTopBar()
                    HomeNavCommand.CONFIRM -> activeFilter = LibraryViewFilter.ALL
                    else -> Unit
                }
                return@LaunchedEffect
            }
            when (ev.command) {
                HomeNavCommand.UP -> {
                    if (emptyStateFocus == 0) onRequestFocusTopBar() else emptyStateFocus = 0
                }
                HomeNavCommand.DOWN -> {
                    if (emptyStateFocus == 0) emptyStateFocus = 1
                }
                HomeNavCommand.LEFT -> {
                    if (emptyStateFocus == 2) emptyStateFocus = 1
                }
                HomeNavCommand.RIGHT -> {
                    if (emptyStateFocus == 1) emptyStateFocus = 2
                }
                HomeNavCommand.CONFIRM -> {
                    when (emptyStateFocus) {
                        0 -> onSelectGameFolderClick()
                        1 -> onImportWuaClick()
                        2 -> onShareLogsClick()
                    }
                }
                else -> Unit
            }
            return@LaunchedEffect
        }

        val count = list.size
        val idx = selectedIndex.coerceIn(0, count - 1)
        val page = idx / pageSize
        val indexInPage = idx % pageSize
        val row = indexInPage / cols
        val col = indexInPage % cols

        when (ev.command) {
            HomeNavCommand.LEFT -> {
                if (col > 0) {
                    selectedIndex = idx - 1
                } else if (page > 0) {
                    val prevPageStart = (page - 1) * pageSize
                    val candidate = prevPageStart + row * cols + (cols - 1)
                    selectedIndex = candidate.coerceAtMost(count - 1)
                }
            }
            HomeNavCommand.RIGHT -> {
                if (col < cols - 1 && idx + 1 < count) {
                    selectedIndex = idx + 1
                } else if (col == cols - 1 && (page + 1) * pageSize < count) {
                    val nextPageStart = (page + 1) * pageSize
                    val candidate = nextPageStart + row * cols
                    selectedIndex = if (candidate < count) candidate else (count - 1)
                }
            }
            HomeNavCommand.UP -> {
                if (row > 0) {
                    selectedIndex = idx - cols
                } else {
                    onRequestFocusTopBar()
                }
            }
            HomeNavCommand.DOWN -> {
                if (row < rows - 1) {
                    val nextRowStart = page * pageSize + (row + 1) * cols
                    if (nextRowStart < count) {
                        selectedIndex = (idx + cols).coerceAtMost(count - 1)
                    }
                }
            }
            HomeNavCommand.CONFIRM -> {
                // Opens the dedicated Wii / Wii U Game Page (Pre-Build view or Play + Per-Game Profiles)
                onOpenGamePage(list[idx], 0)
            }
            HomeNavCommand.DETAILS -> {
                val g = list[idx]
                onOpenGamePage(g, if (g.isBuilt) 1 else 0)
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Optional transient status toast
        if (!statusBanner.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 2.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.pillBackground)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 7.dp),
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
            // Clean, restrained console empty state (zero AI icon boxes)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                ConsoleGlassCard(
                    modifier = Modifier.widthIn(max = 460.dp),
                    cornerRadius = 16.dp,
                    elevated = true,
                    contentPadding = PaddingValues(24.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.Start,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No Games Linked Yet",
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            color = palette.textPrimary
                        )

                        Spacer(Modifier.height(6.dp))

                        Text(
                            text = "Select the folder containing your .wua game files on internal storage or microSD. U Native reads directly from your folder without copying.",
                            color = palette.textSecondary,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )

                        Spacer(Modifier.height(18.dp))

                        ConsolePrimaryButton(
                            text = "Select Game Folder",
                            onClick = {
                                onRequestFocusGrid()
                                emptyStateFocus = 0
                                onSelectGameFolderClick()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .explicitBreathingCursor(
                                    active = isGridFocused && emptyStateFocus == 0,
                                    cornerRadius = 10.dp,
                                    scaleWhenActive = 1.02f
                                ),
                            leadingIcon = {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(17.dp))
                            }
                        )

                        Spacer(Modifier.height(9.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ConsoleSecondaryButton(
                                text = "Import .wua",
                                onClick = {
                                    onRequestFocusGrid()
                                    emptyStateFocus = 1
                                    onImportWuaClick()
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .explicitBreathingCursor(
                                        active = isGridFocused && emptyStateFocus == 1,
                                        cornerRadius = 10.dp,
                                        scaleWhenActive = 1.02f
                                    ),
                                leadingIcon = { Icon(Icons.Rounded.Add, null, Modifier.size(15.dp)) }
                            )
                            ConsoleSecondaryButton(
                                text = "Share Log",
                                onClick = {
                                    onRequestFocusGrid()
                                    emptyStateFocus = 2
                                    onShareLogsClick()
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .explicitBreathingCursor(
                                        active = isGridFocused && emptyStateFocus == 2,
                                        cornerRadius = 10.dp,
                                        scaleWhenActive = 1.02f
                                    ),
                                leadingIcon = { Icon(Icons.Rounded.Share, null, Modifier.size(15.dp)) }
                            )
                        }
                    }
                }
            }
        } else if (filteredGames.isEmpty()) {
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
                        onClick = { activeFilter = LibraryViewFilter.ALL },
                        modifier = Modifier.explicitBreathingCursor(
                            active = isGridFocused,
                            cornerRadius = 12.dp,
                            scaleWhenActive = 1.035f
                        )
                    )
                }
            }
        } else {
            // Main-Reference 5x3 (landscape) / 3x4 (portrait) HorizontalPager with peeking next page!
            HorizontalPager(
                state = pagerState,
                contentPadding = PaddingValues(
                    start = if (isLandscape) 44.dp else 18.dp,
                    end = if (isLandscape) 58.dp else 26.dp
                ),
                pageSpacing = if (isLandscape) 20.dp else 14.dp,
                beyondViewportPageCount = 1,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) { pageIndex ->
                val pageOffset = ((pagerState.currentPage - pageIndex) + pagerState.currentPageOffsetFraction)
                val pageAlpha = (1f - abs(pageOffset).coerceIn(0f, 1f) * 0.32f)
                val pageStart = pageIndex * pageSize

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = pageAlpha }
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val gap = if (isLandscape) 12.dp else 10.dp
                    val availW = maxWidth - 12.dp
                    val availH = maxHeight - 12.dp
                    val tileW = (availW - gap * (cols - 1)) / cols
                    val tileH = (availH - gap * (rows - 1)) / rows
                    val tileSize = minOf(tileW, tileH).coerceAtLeast(56.dp)

                    Column(
                        verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        for (r in 0 until rows) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                for (c in 0 until cols) {
                                    val globalIdx = pageStart + r * cols + c
                                    val game = filteredGames.getOrNull(globalIdx)
                                    if (game != null) {
                                        val isSelectedTile = globalIdx == selectedIndex
                                        val isFocusedTile = isGridFocused && isSelectedTile
                                        MainRefGameTile(
                                            game = game,
                                            size = tileSize,
                                            playtimeStats = playtimeByTitleId[game.titleId],
                                            hasCustomProfile = perGameProfiles[game.titleId]?.enabled == true,
                                            isSelected = isSelectedTile,
                                            isFocused = isFocusedTile,
                                            onClick = {
                                                onRequestFocusGrid()
                                                if (isSelectedTile && isGridFocused) {
                                                    onOpenGamePage(game, 0)
                                                } else {
                                                    selectedIndex = globalIdx
                                                }
                                            }
                                        )
                                    } else {
                                        // Subtle recessed empty Wii U ceramic slot (non-interactive)
                                        EmptyCeramicSlot(size = tileSize)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Compact Bottom Floating Title & Quick-Launch Bar + Rounded-Square Page Dots (main reference!)
            if (selectedGame != null) {
                BottomTitleAndDotsBar(
                    game = selectedGame,
                    playtimeStats = playtimeByTitleId[selectedGame.titleId],
                    hasCustomProfile = perGameProfiles[selectedGame.titleId]?.enabled == true,
                    pageCount = pageCount,
                    currentPage = pagerState.currentPage,
                    onPageSelected = { targetPage ->
                        scope.launch {
                            pagerState.animateScrollToPage(targetPage)
                            val firstOnPage = (targetPage * pageSize).coerceAtMost(filteredGames.lastIndex)
                            selectedIndex = firstOnPage
                        }
                    },
                    onPlayClick = { onPlayClick(selectedGame) },
                    onOpenGamePage = { onOpenGamePage(selectedGame, 0) },
                    onOpenGameSettings = { onOpenGamePage(selectedGame, if (selectedGame.isBuilt) 1 else 0) }
                )
            }
        }
    }

    // Clean Library Filter & Sort Modal (opened from Top Bar Filter icon)
    if (showFilterDialog) {
        LibraryFilterSortDialog(
            activeFilter = activeFilter,
            activeSort = activeSort,
            totalGames = games.size,
            compiledCount = games.count { it.isBuilt },
            pendingCount = games.count { !it.isBuilt },
            onFilterSelected = { activeFilter = it },
            onSortSelected = { activeSort = it },
            onSelectFolderClick = {
                onDismissFilterDialog()
                onSelectGameFolderClick()
            },
            onImportSingleWuaClick = {
                onDismissFilterDialog()
                onImportWuaClick()
            },
            onRescanClick = {
                onDismissFilterDialog()
                onRescanFoldersClick()
            },
            onDismiss = onDismissFilterDialog
        )
    }
}

/**
 * Main-reference-faithful 1:1 beveled square ceramic game tile.
 * Crisp cool-grey/slate recessed outer frame, rounded inner artwork, unmistakable breathing cyan
 * outline drawn on top when focused, and minimal status/playtime markers.
 */
@Composable
private fun MainRefGameTile(
    game: WuaGameEntry,
    size: Dp,
    playtimeStats: PlaytimeStats?,
    hasCustomProfile: Boolean,
    isSelected: Boolean,
    isFocused: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalUNativeColors.current
    val outerShape = RoundedCornerShape(13.dp)
    val innerShape = RoundedCornerShape(9.dp)
    val framePadding = (size * 0.062f).coerceIn(5.dp, 8.dp)
    val playtimeLabel = PlaytimeStore.formatCompactPlaytime(playtimeStats?.totalSeconds ?: 0L)
    val cachedBitmap = remember(game.titleId, game.icon) { game.icon?.asImageBitmap() }

    // Crisp zero-shadow-lag recessed ceramic tile frame matching main reference
    Box(
        modifier = Modifier
            .size(size)
            .explicitBreathingCursor(
                active = isFocused,
                cornerRadius = 13.dp,
                scaleWhenActive = 1.035f,
                subtleSelectedOutline = isSelected && !isFocused
            )
            .background(palette.tileFrame, outerShape)
            .border(1.dp, palette.glassBorder, outerShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(framePadding)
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
                GeneratedTileArtwork(titleName = game.titleName)
            }

            // Whisper-clean status dots (top-right): emerald compiled + optional cyan custom profile
            if (game.isBuilt) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (hasCustomProfile) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(UNativeCyan)
                                .border(1.2.dp, Color.White, CircleShape)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(UNativeAccentGreen)
                            .border(1.5.dp, Color.White, CircleShape)
                    )
                }
            }

            // Compact playtime chip (bottom-left, only shown when played)
            if (playtimeLabel.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.62f))
                        .padding(horizontal = 5.dp, vertical = 1.5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = UNativeCyanGlow,
                        modifier = Modifier.size(9.dp)
                    )
                    Text(
                        text = playtimeLabel,
                        color = Color.White,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyCeramicSlot(size: Dp) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(palette.emptySlotFill)
            .border(1.dp, palette.emptySlotBorder, shape)
    )
}

@Composable
private fun BottomTitleAndDotsBar(
    game: WuaGameEntry,
    playtimeStats: PlaytimeStats?,
    hasCustomProfile: Boolean,
    pageCount: Int,
    currentPage: Int,
    onPageSelected: (Int) -> Unit,
    onPlayClick: () -> Unit,
    onOpenGamePage: () -> Unit,
    onOpenGameSettings: () -> Unit
) {
    val palette = LocalUNativeColors.current
    val pillShape = RoundedCornerShape(16.dp)
    val playtimeText = PlaytimeStore.formatPlaytime(playtimeStats?.totalSeconds ?: 0L)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        // Clean, calm bottom title bar matching console home screens (zero shadow lag, zero badge spam)
        Row(
            modifier = Modifier
                .widthIn(max = 540.dp)
                .fillMaxWidth()
                .clip(pillShape)
                .background(palette.pillBackground)
                .border(1.dp, palette.glassBorder, pillShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpenGamePage
                )
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            AnimatedContent(
                targetState = game,
                transitionSpec = { fadeIn(tween(110)) togetherWith fadeOut(tween(80)) },
                label = "bottomTitleFade",
                modifier = Modifier.weight(1f).padding(end = 10.dp)
            ) { target ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = target.titleName,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (playtimeStats != null && playtimeStats.totalSeconds > 0L) {
                        Text(
                            text = "•  $playtimeText",
                            fontSize = 11.5.sp,
                            color = palette.textSecondary,
                            maxLines = 1
                        )
                    } else if (!target.isBuilt) {
                        Text(
                            text = "•  Needs Build",
                            fontSize = 11.5.sp,
                            color = palette.textSecondary,
                            maxLines = 1
                        )
                    } else if (hasCustomProfile) {
                        Text(
                            text = "•  Custom Profile",
                            fontSize = 11.5.sp,
                            color = palette.accentPrimary,
                            maxLines = 1
                        )
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.glassCardSubtle)
                        .border(1.dp, palette.glassBorder, RoundedCornerShape(9.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onOpenGameSettings
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Tune, contentDescription = "Game Options", tint = palette.textSecondary, modifier = Modifier.size(16.dp))
                }

                Box(
                    modifier = Modifier
                        .height(32.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (game.isBuilt) UNativeAccentGreen else palette.accentPrimary)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { if (game.isBuilt) onPlayClick() else onOpenGamePage() }
                        )
                        .padding(horizontal = 13.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (game.isBuilt) Icons.Rounded.PlayArrow else Icons.Rounded.Build,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = if (game.isBuilt) "Play" else "Build",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // Main-reference rounded-square page indicator dots (■ ■ ■)
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(bottom = 2.dp)
        ) {
            val shownDots = pageCount.coerceAtLeast(1)
            for (p in 0 until shownDots) {
                val active = p == currentPage
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(
                            if (active) palette.accentPrimary
                            else palette.textMuted.copy(alpha = 0.45f)
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onPageSelected(p) }
                        )
                )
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
            modifier = Modifier.padding(6.dp)
        ) {
            Text(
                text = initials,
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = titleName,
                color = Color.White.copy(alpha = 0.9f),
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 11.sp
            )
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
    val initialFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos {}
        runCatching { initialFocus.requestFocus() }
    }
    Dialog(onDismissRequest = onDismiss) {
        ConsoleGlassCard(
            modifier = Modifier
                .widthIn(min = 310.dp, max = 460.dp)
                .onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown &&
                        (ev.key == Key.ButtonB || ev.key == Key.Escape || ev.key == Key.Back)
                    ) {
                        onDismiss()
                        true
                    } else false
                },
            cornerRadius = 20.dp,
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
                LibraryViewFilter.entries.forEachIndexed { idx, f ->
                    val count = when (f) {
                        LibraryViewFilter.ALL -> totalGames
                        LibraryViewFilter.COMPILED -> compiledCount
                        LibraryViewFilter.PENDING -> pendingCount
                    }
                    ConsoleSecondaryButton(
                        text = "${f.label} ($count)",
                        selected = activeFilter == f,
                        onClick = { onFilterSelected(f) },
                        modifier = Modifier
                            .weight(1f)
                            .then(if (idx == 0) Modifier.focusRequester(initialFocus) else Modifier)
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
