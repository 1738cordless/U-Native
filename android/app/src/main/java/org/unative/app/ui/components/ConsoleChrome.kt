package org.unative.app.ui.components

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.unative.app.R
import org.unative.app.model.AppThemeMode
import org.unative.app.ui.state.AppUpdateInfo
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeAccentGreen
import org.unative.app.ui.theme.UNativeAmber
import org.unative.app.ui.theme.UNativeCyan
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SystemStatusSnapshot(
    val timeText: String,
    val batteryPercent: Int,
    val isCharging: Boolean
)

@Composable
fun rememberSystemStatus(): SystemStatusSnapshot {
    val context = LocalContext.current
    var snapshot by remember { mutableStateOf(readSystemStatus(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            snapshot = readSystemStatus(context)
        }
    }
    return snapshot
}

private fun readSystemStatus(context: Context): SystemStatusSnapshot {
    val now = Date()
    val timeFmt = SimpleDateFormat("h:mm a", Locale.getDefault())
    var pct = 100
    var charging = false
    try {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (intent != null) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (level >= 0 && scale > 0) {
                pct = ((level * 100f) / scale).toInt().coerceIn(0, 100)
            }
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
        }
    } catch (_: Exception) {
    }
    return SystemStatusSnapshot(
        timeText = timeFmt.format(now),
        batteryPercent = pct,
        isCharging = charging
    )
}

/**
 * Top bar action items modeled directly after main reference:
 * Clean, distinct, color-coded icon-only console shortcuts with generous spacing.
 */
enum class TopBarAction(
    val index: Int,
    val label: String,
    val icon: ImageVector,
    val lightColor: Color,
    val darkColor: Color
) {
    LIBRARY(0, "Library", Icons.Rounded.GridView, Color(0xFF009CE0), Color(0xFF2CC8FF)),
    BUILDS(1, "Builds", Icons.Rounded.Memory, Color(0xFF17A573), Color(0xFF28CF92)),
    FILTER(2, "Filter", Icons.Rounded.Tune, Color(0xFF2B6CEE), Color(0xFF6096FF)),
    SETTINGS(3, "Settings", Icons.Rounded.Settings, Color(0xFF525D6E), Color(0xFFB3C0D4))
}

/**
 * Main-reference-faithful open top console header:
 * - Far left: Circular U Native emblem medallion
 * - Left-aligned row: Clean color-coded icon-only actions (Library, Builds, Filter, Settings)
 * - Far right: Clean open Clock + Battery + Controller indicator directly on the canvas
 */
@Composable
fun ConsoleMainTopBar(
    currentTab: Int,
    focusedTopBarIndex: Int?,
    isBuilding: Boolean,
    hasActiveFilter: Boolean,
    controllerConnected: Boolean,
    availableUpdate: AppUpdateInfo? = null,
    onUpdatePillClick: () -> Unit = {},
    onActionClick: (TopBarAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    val status = rememberSystemStatus()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left: U Native Circular Medallion + Spacious Color-Coded Icon Row
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Circular U Native Emblem (crisp border, zero heavy shadow lag)
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(palette.glassCard)
                    .border(1.5.dp, palette.glassBorder, CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onActionClick(TopBarAction.LIBRARY) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_launcher_art),
                    contentDescription = "U Native",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Spacer(Modifier.width(4.dp))

            val visibleActions = remember(currentTab) {
                if (currentTab == 0) TopBarAction.entries
                else TopBarAction.entries.filter { it != TopBarAction.FILTER }
            }

            visibleActions.forEach { action ->
                val isActiveTab = when (action) {
                    TopBarAction.LIBRARY -> currentTab == 0
                    TopBarAction.BUILDS -> currentTab == 1
                    TopBarAction.SETTINGS -> currentTab == 2
                    TopBarAction.FILTER -> hasActiveFilter
                }
                val isCursorFocused = focusedTopBarIndex == action.index
                val tint = if (palette.isDark) action.darkColor else action.lightColor
                val showDot = (action == TopBarAction.BUILDS && isBuilding) ||
                    (action == TopBarAction.FILTER && hasActiveFilter)

                TopBarIconItem(
                    action = action,
                    tint = tint,
                    isActiveTab = isActiveTab,
                    isCursorFocused = isCursorFocused,
                    showBadgeDot = showDot,
                    badgeColor = if (action == TopBarAction.BUILDS) UNativeAccentGreen else UNativeCyan,
                    onClick = { onActionClick(action) }
                )
            }
        }

            // Right: Optional Update Available Pill + Tactile Ceramic Status Capsule
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (availableUpdate != null) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        UNativeCyan.copy(alpha = if (palette.isDark) 0.24f else 0.14f),
                                        UNativeAccentGreen.copy(alpha = if (palette.isDark) 0.22f else 0.14f)
                                    )
                                )
                            )
                            .border(
                                1.dp,
                                UNativeCyan.copy(alpha = if (palette.isDark) 0.65f else 0.50f),
                                RoundedCornerShape(999.dp)
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onUpdatePillClick
                            )
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(UNativeAccentGreen)
                        )
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdateAlt,
                            contentDescription = "Update Available",
                            tint = if (palette.isDark) UNativeCyan else Color(0xFF0077A8),
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "Update Available",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary,
                            maxLines = 1
                        )
                    }
                }

                // Tactile Ceramic Status Capsule (Controller + Battery + Clock)
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(palette.pillBackground.copy(alpha = 0.88f))
                        .border(1.dp, palette.glassBorder, RoundedCornerShape(999.dp))
                        .padding(horizontal = 13.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(11.dp)
                ) {
                    if (controllerConnected) {
                        ConsoleGlyphs.GamepadBadge(
                            color = palette.accentSuccess,
                            size = 18.dp
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        val batteryTint = when {
                            status.isCharging -> palette.accentSuccess
                            status.batteryPercent <= 18 -> palette.accentDanger
                            status.batteryPercent <= 35 -> UNativeAmber
                            else -> palette.accentSuccess
                        }
                        Icon(
                            imageVector = when {
                                status.isCharging -> Icons.Rounded.BatteryChargingFull
                                status.batteryPercent >= 85 -> Icons.Rounded.BatteryFull
                                else -> Icons.Rounded.BatteryStd
                            },
                            contentDescription = "Battery",
                            tint = batteryTint,
                            modifier = Modifier.size(17.dp)
                        )
                        Text(
                            text = "${status.batteryPercent}%",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textSecondary
                        )
                    }

                    Text(
                        text = status.timeText,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                }
            }
    }
}

@Composable
private fun TopBarIconItem(
    action: TopBarAction,
    tint: Color,
    isActiveTab: Boolean,
    isCursorFocused: Boolean,
    showBadgeDot: Boolean,
    badgeColor: Color,
    onClick: () -> Unit
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(13.dp)
    val isActiveNavTab = isActiveTab && action != TopBarAction.FILTER
    val ceramicBg = if (isActiveNavTab) {
        Brush.verticalGradient(
            listOf(
                palette.glassCardElevated,
                if (palette.isDark) lerp(palette.glassCard, Color.Black, 0.14f)
                else lerp(palette.glassCard, Color(0xFFE7EEF6), 0.35f)
            )
        )
    } else {
        Brush.verticalGradient(
            listOf(
                palette.glassCard.copy(alpha = if (palette.isDark) 0.55f else 0.72f),
                palette.glassCardSubtle.copy(alpha = if (palette.isDark) 0.45f else 0.58f)
            )
        )
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .explicitBreathingCursor(
                    active = isCursorFocused,
                    cornerRadius = 13.dp,
                    scaleWhenActive = 1.06f
                )
                .clip(shape)
                .background(ceramicBg)
                .border(
                    width = 1.dp,
                    color = if (isActiveNavTab) tint.copy(alpha = 0.55f) else palette.glassBorder.copy(alpha = 0.85f),
                    shape = shape
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick
                ),
            contentAlignment = Alignment.Center
        ) {
            when (action) {
                TopBarAction.LIBRARY -> ConsoleGlyphs.LibraryGrid(color = tint, size = 21.dp)
                TopBarAction.BUILDS -> ConsoleGlyphs.CompilerCore(color = tint, size = 22.dp)
                TopBarAction.FILTER -> ConsoleGlyphs.FilterSliders(color = tint, size = 21.dp)
                TopBarAction.SETTINGS -> ConsoleGlyphs.ConsoleGear(color = tint, size = 22.dp)
            }
            if (showBadgeDot) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(badgeColor)
                )
            }
        }

        // Crisp razor-thin active tab anchor
        Box(
            modifier = Modifier
                .width(if (isActiveNavTab) 18.dp else 0.dp)
                .height(3.dp)
                .clip(CircleShape)
                .background(tint)
        )
    }
}

/**
 * Optional controller hint strip — OFF by default; toggleable in Settings -> Appearance.
 */
@Composable
fun ControllerHintStrip(
    hints: List<Pair<String, String>>,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(palette.pillBackground)
            .border(1.dp, palette.glassBorder, RoundedCornerShape(999.dp))
            .padding(horizontal = 14.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        hints.forEach { (glyph, label) ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(palette.glassCardSubtle)
                        .border(1.dp, palette.glassBorder, RoundedCornerShape(5.dp))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = glyph,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                }
                Text(
                    text = label,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Compact miniature Light / Dark console UI preview card matching main reference layout:
 * Soft dot backdrop, top icon bar, 5x3 ceramic tiles with peeking next column, and page dots.
 */
@Composable
fun ThemePreviewCard(
    mode: AppThemeMode,
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    externalFocusControlled: Boolean = false
) {
    val palette = LocalUNativeColors.current
    val previewDark = mode == AppThemeMode.DARK
    val shape = RoundedCornerShape(16.dp)

    Column(
        modifier = modifier
            .then(
                if (externalFocusControlled) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClick
                    )
                } else {
                    Modifier.consoleFocusable(
                        cornerRadius = 16.dp,
                        scaleOnFocus = 1.02f,
                        isSelected = selected,
                        onClick = onClick
                    )
                }
            )
            .background(palette.glassCard, shape)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) palette.accentPrimary else palette.glassBorder,
                shape = shape
            )
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(78.dp)
                .clip(RoundedCornerShape(10.dp))
                .border(
                    width = 1.dp,
                    color = if (previewDark) Color(0xFF2B3547) else Color(0xFFD6DCE6),
                    shape = RoundedCornerShape(10.dp)
                )
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val bg = if (previewDark) Color(0xFF141820) else Color(0xFFF6F7F9)
                drawRect(bg)

                // Top-left circular emblem + 4 colored top icons + right clock
                drawCircle(
                    color = if (previewDark) Color(0xFF252E3F) else Color.White,
                    radius = 4.5.dp.toPx(),
                    center = Offset(size.width * 0.06f, size.height * 0.13f)
                )
                val iconColors = listOf(
                    Color(0xFF009CE0), Color(0xFF17A573), Color(0xFF2B6CEE), Color(0xFF6B778C)
                )
                iconColors.forEachIndexed { i, c ->
                    drawRoundRect(
                        color = c,
                        topLeft = Offset(size.width * (0.14f + i * 0.085f), size.height * 0.085f),
                        size = Size(5.5.dp.toPx(), 5.5.dp.toPx()),
                        cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
                    )
                }
                drawRoundRect(
                    color = if (previewDark) Color(0xFF6E7D94) else Color(0xFF9AA5B4),
                    topLeft = Offset(size.width * 0.80f, size.height * 0.10f),
                    size = Size(size.width * 0.14f, 3.5.dp.toPx()),
                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                )

                // 5x3 ceramic tile grid + peeking 6th column on right edge
                val cols = 5
                val rows = 3
                val padX = size.width * 0.08f
                val gapX = size.width * 0.025f
                val tileW = (size.width * 0.78f - gapX * (cols - 1)) / cols
                val tileH = size.height * 0.19f
                val startY = size.height * 0.25f
                val gapY = size.height * 0.045f
                val frameColor = if (previewDark) Color(0xFF273042) else Color(0xFFE5E8EE)
                val artColor = if (previewDark) Color(0xFF34415A) else Color(0xFFD5DCE8)

                for (r in 0 until rows) {
                    for (c in 0..cols) { // includes peeking column!
                        val left = padX + c * (tileW + gapX) + if (c == cols) size.width * 0.03f else 0f
                        val top = startY + r * (tileH + gapY)
                        val isFirst = r == 0 && c == 0
                        val alpha = if (c == cols) 0.55f else 1f
                        drawRoundRect(
                            color = frameColor.copy(alpha = alpha),
                            topLeft = Offset(left, top),
                            size = Size(tileW, tileH),
                            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                        )
                        drawRoundRect(
                            color = if (isFirst) UNativeCyan.copy(alpha = 0.35f) else artColor.copy(alpha = alpha),
                            topLeft = Offset(left + 1.5.dp.toPx(), top + 1.5.dp.toPx()),
                            size = Size(tileW - 3.dp.toPx(), tileH - 3.dp.toPx()),
                            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                        )
                        if (isFirst) {
                            drawRoundRect(
                                color = UNativeCyan,
                                topLeft = Offset(left - 0.8.dp.toPx(), top - 0.8.dp.toPx()),
                                size = Size(tileW + 1.6.dp.toPx(), tileH + 1.6.dp.toPx()),
                                cornerRadius = CornerRadius(3.5.dp.toPx(), 3.5.dp.toPx()),
                                style = Stroke(width = 1.4.dp.toPx())
                            )
                        }
                    }
                }

                // Bottom 3 rounded-square page indicator dots
                val dotW = 3.5.dp.toPx()
                val dotGap = 3.dp.toPx()
                val totalDotsW = dotW * 3 + dotGap * 2
                val dotStartX = (size.width - totalDotsW) / 2f
                val dotY = size.height * 0.91f
                for (i in 0 until 3) {
                    drawRoundRect(
                        color = if (i == 0) UNativeCyan else (if (previewDark) Color(0xFF475569) else Color(0xFFB4BDC9)),
                        topLeft = Offset(dotStartX + i * (dotW + dotGap), dotY),
                        size = Size(dotW, dotW),
                        cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx())
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    maxLines = 1
                )
                Text(
                    text = subtitle,
                    fontSize = 11.sp,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Selected",
                    tint = palette.accentPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
