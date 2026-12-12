package org.unative.app.ui.components

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.unative.app.R
import org.unative.app.model.OverlayVisibilityMode
import org.unative.app.model.ScreenMode
import org.unative.app.ui.state.PlaytimeStore
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeAccentGreen
import org.unative.app.ui.theme.UNativeCyanGlow

/**
 * Invisible right-edge swipe trigger + sleek Wii U / Horizon Glass right-side pull-out menu.
 *
 * When CLOSED: ZERO visible icon, tab, chevron, or indicator on screen — 100% pure unobstructed gameplay.
 * Opening: Swipe inward from the RIGHT edge OR press Controller Back / Android Back button.
 * Navigation: Full D-Pad / Stick + A/B controller compatibility while open.
 */
@Composable
fun BoxScope.InGameRightDrawerHost(
    isOpen: Boolean,
    titleName: String,
    sessionSeconds: Long,
    priorTotalPlaytimeSeconds: Long,
    controllerConnected: Boolean,
    controllerName: String?,
    screenMode: ScreenMode,
    overlayMode: OverlayVisibilityMode,
    gyroEnabled: Boolean,
    showPerfHud: Boolean,
    resScale: Float,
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
    val resumeFocusRequester = remember { FocusRequester() }

    // Automatically focus "Resume Game" when the drawer opens for instant controller navigation
    LaunchedEffect(isOpen) {
        if (isOpen) {
            try {
                resumeFocusRequester.requestFocus()
            } catch (_: Exception) {
            }
        }
    }

    // Compact optional Performance HUD pill (top-left so right-edge swipe stays clean)
    if (showPerfHud && !isOpen) {
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(12.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xB80A1220))
                .border(1.dp, UNativeCyanGlow.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .padding(horizontal = 11.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(UNativeAccentGreen)
            )
            Text(
                text = "U Native • Vulkan AOT • ${screenMode.shortLabel} • ${"%.2f".format(resScale)}x • ${PlaytimeStore.formatSessionClock(sessionSeconds)}",
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }

    // COMPLETELY INVISIBLE right-edge pull-out gesture zone (NO icon, NO tab, NO visual clutter!)
    if (!isOpen) {
        var cumulativeLeftDrag by remember { mutableFloatStateOf(0f) }
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(30.dp)
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { cumulativeLeftDrag = 0f },
                        onDragCancel = { cumulativeLeftDrag = 0f },
                        onDragEnd = { cumulativeLeftDrag = 0f },
                        onHorizontalDrag = { change, dragAmount ->
                            if (dragAmount < 0f) {
                                cumulativeLeftDrag += -dragAmount
                                if (cumulativeLeftDrag > 36f) {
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

    // Dimmed Scrim behind the right-side drawer
    AnimatedVisibility(
        visible = isOpen,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.56f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClose
                )
        )
    }

    // Frosted Glass Right-Side Pull-Out Quick Menu Panel
    AnimatedVisibility(
        visible = isOpen,
        enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
        exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(),
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
    ) {
        val drawerShape = RoundedCornerShape(topStart = 26.dp, bottomStart = 26.dp)
        val totalSeconds = priorTotalPlaytimeSeconds + sessionSeconds
        var closeDragAccum by remember { mutableFloatStateOf(0f) }

        Column(
            modifier = Modifier
                .width(324.dp)
                .fillMaxHeight()
                .clip(drawerShape)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            palette.glassCardElevated.copy(alpha = 0.96f),
                            palette.glassNavBar.copy(alpha = 0.98f)
                        )
                    )
                )
                .border(
                    width = 1.4.dp,
                    brush = Brush.verticalGradient(
                        listOf(UNativeCyanGlow.copy(alpha = 0.7f), palette.glassBorder)
                    ),
                    shape = drawerShape
                )
                .pointerInput(Unit) {
                    // Swipe right on the drawer to dismiss it naturally
                    detectHorizontalDragGestures(
                        onDragStart = { closeDragAccum = 0f },
                        onDragEnd = { closeDragAccum = 0f },
                        onHorizontalDrag = { _, dragAmount ->
                            if (dragAmount > 0f) {
                                closeDragAccum += dragAmount
                                if (closeDragAccum > 56f) {
                                    closeDragAccum = 0f
                                    onClose()
                                }
                            }
                        }
                    )
                }
                .systemBarsPadding()
                .padding(horizontal = 18.dp, vertical = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header: Logo + Game Title
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    painter = painterResource(R.drawable.u_native_logo),
                    contentDescription = "U Native",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.height(22.dp)
                )
                ConsoleStatusPill("Quick Menu", palette.accentPrimary)
            }

            Text(
                text = titleName,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = palette.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            // Live Session Playtime + Controller Badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(13.dp))
                        .background(palette.glassCardSubtle)
                        .border(1.dp, palette.glassBorder, RoundedCornerShape(13.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.Schedule, null, tint = UNativeCyanGlow, modifier = Modifier.size(16.dp))
                    Column {
                        Text(
                            text = PlaytimeStore.formatSessionClock(sessionSeconds),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary
                        )
                        Text(
                            text = "Total ${PlaytimeStore.formatPlaytime(totalSeconds)}",
                            fontSize = 10.sp,
                            color = palette.textSecondary,
                            maxLines = 1
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(13.dp))
                        .background(palette.glassCardSubtle)
                        .border(1.dp, palette.glassBorder, RoundedCornerShape(13.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        Icons.Rounded.SportsEsports,
                        null,
                        tint = if (controllerConnected) UNativeAccentGreen else palette.accentPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Column {
                        Text(
                            text = if (controllerConnected) "Controller" else "Touch Mode",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary,
                            maxLines = 1
                        )
                        Text(
                            text = if (controllerConnected) (controllerName ?: "Active") else "On-Screen",
                            fontSize = 10.sp,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Primary Resume Button (auto-focused for controller)
            ConsolePrimaryButton(
                text = "Resume Game",
                accentStart = UNativeAccentGreen,
                accentEnd = Color(0xFF0E9F6E),
                onClick = onClose,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(resumeFocusRequester),
                leadingIcon = { Icon(Icons.Rounded.PlayArrow, null, Modifier.size(19.dp)) }
            )

            HorizontalDivider(color = palette.divider)

            // Quick Screen Mode Pills
            Text("Screen Mode", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = palette.accentPrimary)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ScreenMode.entries.forEach { mode ->
                    ConsoleSecondaryButton(
                        text = mode.shortLabel,
                        selected = screenMode == mode,
                        onClick = { onScreenModeSelected(mode) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Quick On-Screen Controls Pills
            Text("On-Screen Controls", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = palette.accentPrimary)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OverlayVisibilityMode.entries.forEach { om ->
                    ConsoleSecondaryButton(
                        text = om.shortLabel,
                        selected = overlayMode == om,
                        onClick = { onOverlayModeSelected(om) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Quick Toggles (fully controller focusable!)
            DrawerToggleRow(
                label = "Device Gyroscope",
                checked = gyroEnabled,
                onCheckedChange = onGyroToggled
            )
            DrawerToggleRow(
                label = "Performance HUD",
                checked = showPerfHud,
                onCheckedChange = onPerfHudToggled
            )

            HorizontalDivider(color = palette.divider)

            // Actions
            ConsoleSecondaryButton(
                text = "Share Diagnostics Log",
                onClick = onShareLogsClick,
                modifier = Modifier.fillMaxWidth(),
                leadingIcon = { Icon(Icons.Rounded.Share, null, Modifier.size(16.dp)) }
            )

            ConsoleSecondaryButton(
                text = "Exit to Library",
                onClick = onExitToLibraryClick,
                modifier = Modifier.fillMaxWidth(),
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.ExitToApp, null, Modifier.size(16.dp)) }
            )

            if (controllerConnected) {
                ControllerHintStrip(
                    hints = listOf("A" to "Select", "B" to "Resume"),
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
            }
        }
    }
}

@Composable
private fun DrawerToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .consoleFocusable(cornerRadius = 14.dp, scaleOnFocus = 1.02f, onClick = { onCheckedChange(!checked) })
            .background(palette.glassCardSubtle, shape)
            .border(1.dp, palette.glassBorder, shape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = palette.accentPrimary
            )
        )
    }
}
