package org.unative.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.unative.app.R
import org.unative.app.model.OverlayVisibilityMode
import org.unative.app.model.ScreenMode
import org.unative.app.ui.state.FrameGenMode
import org.unative.app.ui.state.PlaytimeStore
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeAccentGreen
import org.unative.app.ui.theme.UNativeCoral
import org.unative.app.ui.theme.UNativeCyanGlow
import kotlin.math.roundToInt

/**
 * Deterministic controller command routed directly from GameActivity when the in-game menu is open.
 * Eliminates SurfaceView / Android View-tree focus flakiness so controller navigation is 100% reliable.
 */
enum class InGameMenuCommand {
    UP, DOWN, LEFT, RIGHT, CONFIRM, BACK
}

data class InGameMenuCommandEvent(
    val command: InGameMenuCommand,
    val seq: Long
)

private const val MENU_ROW_RESUME = 0
private const val MENU_ROW_SCREEN_MODE = 1
private const val MENU_ROW_TOUCH_CONTROLS = 2
private const val MENU_ROW_GYRO = 3
private const val MENU_ROW_PERF_HUD = 4
private const val MENU_ROW_SHARE_LOGS = 5
private const val MENU_ROW_EXIT = 6
private const val MENU_ROW_COUNT = 7

/**
 * Invisible right-edge swipe trigger + clean console right-side pull-out Quick Menu.
 *
 * - Closed: ZERO visible icon, tab, chevron, or indicator on screen — 100% pure gameplay window.
 * - Open: Swipe inward from the RIGHT edge, or press Controller Back / Android Back / Guide.
 * - Controller Navigation: Deterministic D-Pad + Left Stick + Hat D-Pad + A/B navigation with
 *   breathing cyan cursor outline, instant Left/Right option cycling, and smooth auto-scroll.
 */
@Composable
fun BoxScope.InGameRightDrawerHost(
    isOpen: Boolean,
    commandEvent: InGameMenuCommandEvent?,
    titleName: String,
    sessionSeconds: Long,
    priorTotalPlaytimeSeconds: Long,
    controllerConnected: Boolean,
    controllerName: String?,
    showControllerHints: Boolean = false,
    screenMode: ScreenMode,
    overlayMode: OverlayVisibilityMode,
    gyroEnabled: Boolean,
    showPerfHud: Boolean,
    resScale: Float,
    frameGenMode: FrameGenMode = FrameGenMode.OFF,
    usingCustomProfile: Boolean = false,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    onScreenModeSelected: (ScreenMode) -> Unit,
    onOverlayModeSelected: (OverlayVisibilityMode) -> Unit,
    onGyroToggled: (Boolean) -> Unit,
    onPerfHudToggled: (Boolean) -> Unit,
    onShareLogsClick: () -> Unit,
    onExitToLibraryClick: () -> Unit
) {
    val palette = LocalUNativeColors.current
    var focusedRow by remember { mutableIntStateOf(MENU_ROW_RESUME) }
    val scrollState = rememberScrollState()
    val rowPositions = remember { mutableStateMapOf<Int, Int>() }

    // Always reset cursor cleanly to "Resume Game" whenever the menu opens
    LaunchedEffect(isOpen) {
        if (isOpen) {
            focusedRow = MENU_ROW_RESUME
            scrollState.scrollTo(0)
        }
    }

    // Smoothly keep the focused row scrolled into view on compact landscape handhelds
    LaunchedEffect(focusedRow, isOpen) {
        if (!isOpen) return@LaunchedEffect
        val targetY = rowPositions[focusedRow] ?: return@LaunchedEffect
        val desiredScroll = (targetY - 110).coerceIn(0, scrollState.maxValue)
        scrollState.animateScrollTo(desiredScroll, tween(170, easing = FastOutSlowInEasing))
    }

    // Handle deterministic controller commands directly from GameActivity
    val currentScreenMode by rememberUpdatedState(screenMode)
    val currentOverlayMode by rememberUpdatedState(overlayMode)
    val currentGyro by rememberUpdatedState(gyroEnabled)
    val currentPerfHud by rememberUpdatedState(showPerfHud)

    LaunchedEffect(commandEvent?.seq) {
        val ev = commandEvent ?: return@LaunchedEffect
        if (!isOpen) return@LaunchedEffect
        when (ev.command) {
            InGameMenuCommand.UP -> {
                focusedRow = if (focusedRow <= 0) MENU_ROW_COUNT - 1 else focusedRow - 1
            }
            InGameMenuCommand.DOWN -> {
                focusedRow = (focusedRow + 1) % MENU_ROW_COUNT
            }
            InGameMenuCommand.LEFT -> {
                when (focusedRow) {
                    MENU_ROW_SCREEN_MODE -> {
                        val all = ScreenMode.entries
                        val prev = (currentScreenMode.ordinal - 1 + all.size) % all.size
                        onScreenModeSelected(all[prev])
                    }
                    MENU_ROW_TOUCH_CONTROLS -> {
                        val all = OverlayVisibilityMode.entries
                        val prev = (currentOverlayMode.ordinal - 1 + all.size) % all.size
                        onOverlayModeSelected(all[prev])
                    }
                    MENU_ROW_GYRO -> onGyroToggled(!currentGyro)
                    MENU_ROW_PERF_HUD -> onPerfHudToggled(!currentPerfHud)
                }
            }
            InGameMenuCommand.RIGHT -> {
                when (focusedRow) {
                    MENU_ROW_SCREEN_MODE -> {
                        val all = ScreenMode.entries
                        val next = (currentScreenMode.ordinal + 1) % all.size
                        onScreenModeSelected(all[next])
                    }
                    MENU_ROW_TOUCH_CONTROLS -> {
                        val all = OverlayVisibilityMode.entries
                        val next = (currentOverlayMode.ordinal + 1) % all.size
                        onOverlayModeSelected(all[next])
                    }
                    MENU_ROW_GYRO -> onGyroToggled(!currentGyro)
                    MENU_ROW_PERF_HUD -> onPerfHudToggled(!currentPerfHud)
                }
            }
            InGameMenuCommand.CONFIRM -> {
                when (focusedRow) {
                    MENU_ROW_RESUME -> onClose()
                    MENU_ROW_SCREEN_MODE -> {
                        val all = ScreenMode.entries
                        onScreenModeSelected(all[(currentScreenMode.ordinal + 1) % all.size])
                    }
                    MENU_ROW_TOUCH_CONTROLS -> {
                        val all = OverlayVisibilityMode.entries
                        onOverlayModeSelected(all[(currentOverlayMode.ordinal + 1) % all.size])
                    }
                    MENU_ROW_GYRO -> onGyroToggled(!currentGyro)
                    MENU_ROW_PERF_HUD -> onPerfHudToggled(!currentPerfHud)
                    MENU_ROW_SHARE_LOGS -> onShareLogsClick()
                    MENU_ROW_EXIT -> onExitToLibraryClick()
                }
            }
            InGameMenuCommand.BACK -> onClose()
        }
    }

    // Optional compact Performance HUD pill (only when enabled & menu is closed)
    if (showPerfHud && !isOpen) {
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(12.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xC20D1420))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(UNativeAccentGreen)
            )
            val hudParts = buildList {
                add("Vulkan")
                add(screenMode.shortLabel)
                add("${"%.2f".format(resScale)}x")
                if (frameGenMode != FrameGenMode.OFF) add("FG ${frameGenMode.shortLabel}")
                add(PlaytimeStore.formatSessionClock(sessionSeconds))
            }
            Text(
                text = hudParts.joinToString("  •  "),
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }

    // COMPLETELY INVISIBLE right-edge pull-out swipe strip (NO icon, NO tab, NO indicator!)
    if (!isOpen) {
        var cumulativeLeftDrag by remember { mutableFloatStateOf(0f) }
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(34.dp)
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { cumulativeLeftDrag = 0f },
                        onDragCancel = { cumulativeLeftDrag = 0f },
                        onDragEnd = { cumulativeLeftDrag = 0f },
                        onHorizontalDrag = { change, dragAmount ->
                            if (dragAmount < 0f) {
                                cumulativeLeftDrag += -dragAmount
                                if (cumulativeLeftDrag > 30f) {
                                    change.consume()
                                    cumulativeLeftDrag = 0f
                                    onOpen()
                                }
                            }
                        }
                    )
                }
        )
    }

    // Smooth dimmed backdrop scrim
    AnimatedVisibility(
        visible = isOpen,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(150)),
        modifier = Modifier.fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.54f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClose
                )
        )
    }

    // Floating Console Right-Side Pull-Out Quick Menu
    AnimatedVisibility(
        visible = isOpen,
        enter = slideInHorizontally(
            animationSpec = tween(220, easing = FastOutSlowInEasing),
            initialOffsetX = { it }
        ) + fadeIn(tween(160)),
        exit = slideOutHorizontally(
            animationSpec = tween(180, easing = FastOutSlowInEasing),
            targetOffsetX = { it }
        ) + fadeOut(tween(140)),
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
    ) {
        val drawerShape = RoundedCornerShape(22.dp)
        val totalSeconds = priorTotalPlaytimeSeconds + sessionSeconds
        var closeDragAccum by remember { mutableFloatStateOf(0f) }

        Box(
            modifier = Modifier
                .fillMaxHeight()
                .displayCutoutPadding()
                .padding(top = 10.dp, bottom = 10.dp, end = 10.dp)
        ) {
            Column(
                modifier = Modifier
                    .width(340.dp)
                    .fillMaxHeight()
                    .shadow(16.dp, drawerShape, ambientColor = Color.Black.copy(alpha = 0.45f))
                    .clip(drawerShape)
                    .background(palette.glassCardElevated.copy(alpha = 0.98f))
                    .border(1.dp, palette.glassBorder, drawerShape)
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragStart = { closeDragAccum = 0f },
                            onDragEnd = { closeDragAccum = 0f },
                            onHorizontalDrag = { _, dragAmount ->
                                if (dragAmount > 0f) {
                                    closeDragAccum += dragAmount
                                    if (closeDragAccum > 52f) {
                                        closeDragAccum = 0f
                                        onClose()
                                    }
                                }
                            }
                        )
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                // Fixed Compact Header (always visible while rows scroll)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(11.dp)
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_launcher_art),
                        contentDescription = "U Native",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, palette.glassBorder, RoundedCornerShape(10.dp))
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = titleName,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(2.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Rounded.Schedule, null, tint = palette.accentPrimary, modifier = Modifier.size(12.dp))
                            Text(
                                text = "${PlaytimeStore.formatSessionClock(sessionSeconds)}  •  Total ${PlaytimeStore.formatPlaytime(totalSeconds)}",
                                fontSize = 11.sp,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (usingCustomProfile || frameGenMode != FrameGenMode.OFF) {
                            Spacer(Modifier.height(2.dp))
                            val profileParts = buildList {
                                if (usingCustomProfile) add("Custom Profile")
                                if (frameGenMode != FrameGenMode.OFF) add("FG: ${frameGenMode.shortLabel}")
                            }
                            Text(
                                text = profileParts.joinToString("  •  "),
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = palette.accentPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Subtle live input badge
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (controllerConnected) UNativeAccentGreen.copy(alpha = 0.14f)
                                else palette.glassCardSubtle
                            )
                            .border(
                                1.dp,
                                if (controllerConnected) UNativeAccentGreen.copy(alpha = 0.45f)
                                else palette.glassBorder,
                                RoundedCornerShape(10.dp)
                            )
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SportsEsports,
                            contentDescription = controllerName ?: "Input",
                            tint = if (controllerConnected) UNativeAccentGreen else palette.textSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = palette.divider)
                Spacer(Modifier.height(10.dp))

                // Scrollable Controller-Driven Menu Rows
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(scrollState)
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    // Row 0: Resume Game (Primary)
                    DrawerActionRow(
                        label = "Resume Game",
                        icon = Icons.Rounded.PlayArrow,
                        focused = focusedRow == MENU_ROW_RESUME,
                        fillColor = UNativeAccentGreen,
                        contentColor = Color.White,
                        onClick = {
                            focusedRow = MENU_ROW_RESUME
                            onClose()
                        },
                        modifier = Modifier.onGloballyPositioned {
                            rowPositions[MENU_ROW_RESUME] = it.positionInParent().y.roundToInt()
                        }
                    )

                    // Row 1: Screen Mode (Left/Right cycles smoothly, or tap any pill)
                    DrawerSegmentedRow(
                        title = "Screen Mode",
                        focused = focusedRow == MENU_ROW_SCREEN_MODE,
                        options = ScreenMode.entries.map { it.shortLabel },
                        selectedIndex = screenMode.ordinal,
                        onSelectOption = { idx ->
                            focusedRow = MENU_ROW_SCREEN_MODE
                            onScreenModeSelected(ScreenMode.entries[idx])
                        },
                        modifier = Modifier.onGloballyPositioned {
                            rowPositions[MENU_ROW_SCREEN_MODE] = it.positionInParent().y.roundToInt()
                        }
                    )

                    // Row 2: On-Screen Touch Controls (Left/Right cycles smoothly, or tap any pill)
                    DrawerSegmentedRow(
                        title = "Touch Controls",
                        focused = focusedRow == MENU_ROW_TOUCH_CONTROLS,
                        options = OverlayVisibilityMode.entries.map { it.shortLabel },
                        selectedIndex = overlayMode.ordinal,
                        onSelectOption = { idx ->
                            focusedRow = MENU_ROW_TOUCH_CONTROLS
                            onOverlayModeSelected(OverlayVisibilityMode.entries[idx])
                        },
                        modifier = Modifier.onGloballyPositioned {
                            rowPositions[MENU_ROW_TOUCH_CONTROLS] = it.positionInParent().y.roundToInt()
                        }
                    )

                    // Row 3: Device Gyroscope Toggle
                    DrawerToggleRow(
                        label = "Device Gyroscope",
                        icon = Icons.Rounded.ScreenRotation,
                        checked = gyroEnabled,
                        focused = focusedRow == MENU_ROW_GYRO,
                        onToggle = {
                            focusedRow = MENU_ROW_GYRO
                            onGyroToggled(!gyroEnabled)
                        },
                        modifier = Modifier.onGloballyPositioned {
                            rowPositions[MENU_ROW_GYRO] = it.positionInParent().y.roundToInt()
                        }
                    )

                    // Row 4: Performance HUD Toggle
                    DrawerToggleRow(
                        label = "Performance HUD",
                        icon = Icons.Rounded.Speed,
                        checked = showPerfHud,
                        focused = focusedRow == MENU_ROW_PERF_HUD,
                        onToggle = {
                            focusedRow = MENU_ROW_PERF_HUD
                            onPerfHudToggled(!showPerfHud)
                        },
                        modifier = Modifier.onGloballyPositioned {
                            rowPositions[MENU_ROW_PERF_HUD] = it.positionInParent().y.roundToInt()
                        }
                    )

                    HorizontalDivider(color = palette.divider, modifier = Modifier.padding(vertical = 2.dp))

                    // Row 5: Share Diagnostics Log
                    DrawerActionRow(
                        label = "Share Diagnostics Log",
                        icon = Icons.Rounded.Share,
                        focused = focusedRow == MENU_ROW_SHARE_LOGS,
                        fillColor = palette.glassCardSubtle,
                        contentColor = palette.textPrimary,
                        onClick = {
                            focusedRow = MENU_ROW_SHARE_LOGS
                            onShareLogsClick()
                        },
                        modifier = Modifier.onGloballyPositioned {
                            rowPositions[MENU_ROW_SHARE_LOGS] = it.positionInParent().y.roundToInt()
                        }
                    )

                    // Row 6: Exit to Library
                    DrawerActionRow(
                        label = "Exit to Library",
                        icon = Icons.AutoMirrored.Rounded.ExitToApp,
                        focused = focusedRow == MENU_ROW_EXIT,
                        fillColor = UNativeCoral.copy(alpha = if (palette.isDark) 0.18f else 0.11f),
                        contentColor = UNativeCoral,
                        borderColor = UNativeCoral.copy(alpha = 0.35f),
                        onClick = {
                            focusedRow = MENU_ROW_EXIT
                            onExitToLibraryClick()
                        },
                        modifier = Modifier.onGloballyPositioned {
                            rowPositions[MENU_ROW_EXIT] = it.positionInParent().y.roundToInt()
                        }
                    )
                }

                // Opt-in Controller Hints Footer (only when enabled in Settings -> Appearance)
                if (showControllerHints && controllerConnected) {
                    Spacer(Modifier.height(8.dp))
                    ControllerHintStrip(
                        hints = listOf("◀▶" to "Adjust", "A" to "Select", "B" to "Resume"),
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    )
                }
            }
        }
    }
}

/**
 * Shared GPU-draw-phase breathing cyan focus ring modifier specifically for deterministic cursor rows.
 */
@Composable
private fun Modifier.drawerBreathingCursor(
    focused: Boolean,
    cornerRadiusDp: Float = 14f
): Modifier {
    val palette = LocalUNativeColors.current
    val breathState = LocalCursorBreath.current
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.022f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "drawerRowScale"
    )

    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .drawBehind {
            if (!focused) return@drawBehind
            val b = breathState.value
            val cr = CornerRadius(cornerRadiusDp.dp.toPx(), cornerRadiusDp.dp.toPx())
            val outerSpread = (3.2f + b * 2.4f).dp.toPx()
            val strokeColor = lerp(palette.focusRingPrimary, UNativeCyanGlow, b * 0.65f)

            drawRoundRect(
                color = palette.focusRingPrimary.copy(alpha = 0.20f + b * 0.16f),
                topLeft = Offset(-outerSpread, -outerSpread),
                size = Size(size.width + outerSpread * 2f, size.height + outerSpread * 2f),
                cornerRadius = CornerRadius(cr.x + outerSpread, cr.y + outerSpread)
            )
            drawRoundRect(
                color = strokeColor.copy(alpha = 0.88f + b * 0.12f),
                topLeft = Offset(-1.2.dp.toPx(), -1.2.dp.toPx()),
                size = Size(size.width + 2.4.dp.toPx(), size.height + 2.4.dp.toPx()),
                cornerRadius = CornerRadius(cr.x + 1.2.dp.toPx(), cr.y + 1.2.dp.toPx()),
                style = Stroke(width = 2.4.dp.toPx())
            )
        }
}

@Composable
private fun DrawerActionRow(
    label: String,
    icon: ImageVector,
    focused: Boolean,
    fillColor: Color,
    contentColor: Color,
    borderColor: Color? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(14.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 44.dp)
            .drawerBreathingCursor(focused = focused, cornerRadiusDp = 14f)
            .clip(shape)
            .background(fillColor)
            .border(1.dp, borderColor ?: palette.glassBorder, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            color = contentColor,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun DrawerSegmentedRow(
    title: String,
    focused: Boolean,
    options: List<String>,
    selectedIndex: Int,
    onSelectOption: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(14.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .drawerBreathingCursor(focused = focused, cornerRadiusDp = 14f)
            .clip(shape)
            .background(palette.glassCardSubtle)
            .border(1.dp, palette.glassBorder, shape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (focused) palette.accentPrimary else palette.textSecondary
            )
            if (focused) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.ChevronLeft, null, tint = palette.accentPrimary, modifier = Modifier.size(15.dp))
                    Icon(Icons.Rounded.ChevronRight, null, tint = palette.accentPrimary, modifier = Modifier.size(15.dp))
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            options.forEachIndexed { idx, label ->
                val active = idx == selectedIndex
                val pillShape = RoundedCornerShape(9.dp)
                val bg by animateColorAsState(
                    targetValue = if (active) palette.accentPrimary else palette.pillBackground,
                    animationSpec = tween(140),
                    label = "segPillBg"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(pillShape)
                        .background(bg)
                        .border(
                            width = 1.dp,
                            color = if (active) palette.accentPrimary else palette.glassBorder,
                            shape = pillShape
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onSelectOption(idx) }
                        )
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontSize = 11.5.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) Color.White else palette.textPrimary,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun DrawerToggleRow(
    label: String,
    icon: ImageVector,
    checked: Boolean,
    focused: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(14.dp)
    val trackColor by animateColorAsState(
        targetValue = if (checked) palette.accentPrimary else palette.glassBorder,
        animationSpec = tween(150),
        label = "toggleTrack"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 18.dp else 2.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "toggleThumb"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 44.dp)
            .drawerBreathingCursor(focused = focused, cornerRadiusDp = 14f)
            .clip(shape)
            .background(palette.glassCardSubtle)
            .border(1.dp, palette.glassBorder, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggle
            )
            .padding(horizontal = 13.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (focused || checked) palette.accentPrimary else palette.textSecondary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = palette.textPrimary
            )
        }

        // Clean custom animated pill switch (never steals focus!)
        Box(
            modifier = Modifier
                .width(40.dp)
                .height(22.dp)
                .clip(CircleShape)
                .background(trackColor),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}
