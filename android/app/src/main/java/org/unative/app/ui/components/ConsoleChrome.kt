package org.unative.app.ui.components

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.unative.app.model.AppThemeMode
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeAccentGreen
import org.unative.app.ui.theme.UNativeAmber
import org.unative.app.ui.theme.UNativeCyan
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SystemStatusSnapshot(
    val timeText: String,
    val dateText: String,
    val batteryPercent: Int,
    val isCharging: Boolean
)

@Composable
fun rememberSystemStatus(): SystemStatusSnapshot {
    val context = LocalContext.current
    var snapshot by remember { mutableStateOf(readSystemStatus(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            snapshot = readSystemStatus(context)
            delay(15_000L)
        }
    }
    return snapshot
}

private fun readSystemStatus(context: Context): SystemStatusSnapshot {
    val now = Date()
    val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    val dateFmt = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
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
        dateText = dateFmt.format(now),
        batteryPercent = pct,
        isCharging = charging
    )
}

enum class MainNavTab(
    val index: Int,
    val label: String,
    val icon: ImageVector,
    val accentColor: Color
) {
    LIBRARY(0, "Library", Icons.Rounded.GridView, Color(0xFF0091D5)),
    BUILDS(1, "Builds", Icons.Rounded.Memory, Color(0xFF16A874)),
    SETTINGS(2, "Settings", Icons.Rounded.Settings, Color(0xFF5D6D82))
}

/**
 * Airy, uncluttered top status bar matching Reference Image 2:
 * Left floating Clock & Date pill, right floating Battery pill. Zero center crowding.
 */
@Composable
fun ConsoleTopStatusRow(
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    val status = rememberSystemStatus()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left: Clean Floating Clock & Date Pill
        Column(
            modifier = Modifier
                .widthIn(min = 96.dp)
                .shadow(4.dp, RoundedCornerShape(18.dp), ambientColor = Color.Black.copy(alpha = 0.08f))
                .clip(RoundedCornerShape(18.dp))
                .background(palette.pillBackground)
                .border(1.dp, palette.glassBorder, RoundedCornerShape(18.dp))
                .padding(horizontal = 16.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = status.timeText,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = palette.textPrimary,
                lineHeight = 17.sp
            )
            Text(
                text = status.dateText,
                fontSize = 9.5.sp,
                color = palette.textSecondary,
                lineHeight = 11.sp
            )
        }

        // Right: Clean Floating Battery Pill
        Column(
            modifier = Modifier
                .widthIn(min = 96.dp)
                .shadow(4.dp, RoundedCornerShape(18.dp), ambientColor = Color.Black.copy(alpha = 0.08f))
                .clip(RoundedCornerShape(18.dp))
                .background(palette.pillBackground)
                .border(1.dp, palette.glassBorder, RoundedCornerShape(18.dp))
                .padding(horizontal = 16.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally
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
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = "${status.batteryPercent}%",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
                lineHeight = 12.sp
            )
        }
    }
}

/**
 * Tactile 48dp rounded-square floating icon button for the left/right console rails
 * (modeled directly on the clean side-rail utility tiles in Reference Image 2).
 */
@Composable
fun ConsoleRailIconButton(
    icon: ImageVector,
    contentDescription: String,
    accentColor: Color,
    selected: Boolean = false,
    showBadgeDot: Boolean = false,
    badgeColor: Color = UNativeAccentGreen,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(16.dp)
    val bg = if (selected) {
        if (palette.isDark) accentColor.copy(alpha = 0.24f) else Color.White
    } else {
        palette.pillBackground
    }

    Box(
        modifier = modifier
            .size(48.dp)
            .consoleFocusable(
                cornerRadius = 16.dp,
                scaleOnFocus = 1.06f,
                isSelected = selected,
                onClick = onClick
            )
            .shadow(
                elevation = if (selected) 7.dp else 4.dp,
                shape = shape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = if (palette.isDark) 0.35f else 0.10f)
            )
            .background(bg, shape)
            .border(
                width = if (selected) 1.8.dp else 1.dp,
                color = if (selected) accentColor else palette.glassBorder,
                shape = shape
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (selected) accentColor else accentColor.copy(alpha = if (palette.isDark) 0.88f else 0.82f),
            modifier = Modifier.size(23.dp)
        )
        if (showBadgeDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(badgeColor)
                    .border(1.dp, palette.pillBackground, CircleShape)
            )
        }
    }
}

/**
 * Floating left-side vertical navigation rail for landscape / handheld displays.
 * Includes the Library Filter button cleanly when on Library so the right edge stays completely clear.
 */
@Composable
fun ConsoleSideNavRail(
    currentTab: Int,
    isBuilding: Boolean,
    showFilterButton: Boolean = false,
    hasActiveFilter: Boolean = false,
    onSelectTab: (Int) -> Unit,
    onFilterClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    Column(
        modifier = modifier.padding(start = 16.dp, end = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        MainNavTab.entries.forEach { tab ->
            ConsoleRailIconButton(
                icon = tab.icon,
                contentDescription = tab.label,
                accentColor = tab.accentColor,
                selected = currentTab == tab.index,
                showBadgeDot = tab == MainNavTab.BUILDS && isBuilding,
                badgeColor = UNativeAccentGreen,
                onClick = { onSelectTab(tab.index) }
            )
        }
        if (showFilterButton) {
            Box(
                modifier = Modifier
                    .width(24.dp)
                    .height(1.dp)
                    .background(palette.divider)
            )
            ConsoleRailIconButton(
                icon = Icons.Rounded.Tune,
                contentDescription = "Filter and Sort",
                accentColor = UNativeCyan,
                selected = hasActiveFilter,
                showBadgeDot = hasActiveFilter,
                badgeColor = UNativeCyan,
                onClick = onFilterClick
            )
        }
    }
}

/**
 * Clean, roomy bottom navigation dock for portrait phones.
 */
@Composable
fun ConsoleBottomNavDock(
    currentTab: Int,
    isBuilding: Boolean,
    showFilterButton: Boolean = false,
    hasActiveFilter: Boolean = false,
    onSelectTab: (Int) -> Unit,
    onFilterClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    Row(
        modifier = modifier
            .shadow(6.dp, RoundedCornerShape(22.dp), ambientColor = Color.Black.copy(alpha = 0.10f))
            .clip(RoundedCornerShape(22.dp))
            .background(palette.glassNavBar)
            .border(1.dp, palette.glassBorder, RoundedCornerShape(22.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MainNavTab.entries.forEach { tab ->
            val selected = currentTab == tab.index
            val pillShape = RoundedCornerShape(14.dp)
            Row(
                modifier = Modifier
                    .consoleFocusable(
                        cornerRadius = 14.dp,
                        scaleOnFocus = 1.04f,
                        isSelected = selected,
                        onClick = { onSelectTab(tab.index) }
                    )
                    .background(
                        color = if (selected) tab.accentColor.copy(alpha = if (palette.isDark) 0.22f else 0.12f)
                        else Color.Transparent,
                        shape = pillShape
                    )
                    .padding(horizontal = 13.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = if (selected) tab.accentColor else palette.textSecondary,
                        modifier = Modifier.size(19.dp)
                    )
                    if (tab == MainNavTab.BUILDS && isBuilding) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 3.dp, y = (-2).dp)
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(UNativeAccentGreen)
                        )
                    }
                }
                Text(
                    text = tab.label,
                    fontSize = 12.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) tab.accentColor else palette.textSecondary
                )
            }
        }
        if (showFilterButton) {
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(22.dp)
                    .background(palette.divider)
            )
            Box(
                modifier = Modifier
                    .consoleFocusable(
                        cornerRadius = 12.dp,
                        scaleOnFocus = 1.05f,
                        isSelected = hasActiveFilter,
                        onClick = onFilterClick
                    )
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = "Filter and Sort",
                    tint = if (hasActiveFilter) UNativeCyan else palette.textSecondary,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

/**
 * Optional controller hint strip — only displayed when the user enables "Show Controller Hints"
 * in Settings -> Appearance.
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
 * Compact, refined miniature Light / Dark console UI preview card.
 */
@Composable
fun ThemePreviewCard(
    mode: AppThemeMode,
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    val previewDark = mode == AppThemeMode.DARK
    val shape = RoundedCornerShape(16.dp)

    Column(
        modifier = modifier
            .consoleFocusable(
                cornerRadius = 16.dp,
                scaleOnFocus = 1.02f,
                isSelected = selected,
                onClick = onClick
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
                .height(74.dp)
                .clip(RoundedCornerShape(10.dp))
                .border(
                    width = 1.dp,
                    color = if (previewDark) Color(0xFF2B3547) else Color(0xFFD6E0EC),
                    shape = RoundedCornerShape(10.dp)
                )
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val bg = if (previewDark) Color(0xFF121720) else Color(0xFFF0F4F9)
                drawRect(bg)

                val pill = if (previewDark) Color(0xFF1F2735) else Color.White
                // Top-left clock & top-right battery pills
                drawRoundRect(
                    color = pill,
                    topLeft = Offset(size.width * 0.04f, size.height * 0.08f),
                    size = Size(size.width * 0.18f, size.height * 0.14f),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                )
                drawRoundRect(
                    color = pill,
                    topLeft = Offset(size.width * 0.78f, size.height * 0.08f),
                    size = Size(size.width * 0.18f, size.height * 0.14f),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                )

                // Mini side rail dots
                for (i in 0 until 3) {
                    val ry = size.height * (0.31f + i * 0.16f)
                    drawRoundRect(
                        color = pill,
                        topLeft = Offset(size.width * 0.04f, ry),
                        size = Size(size.width * 0.07f, size.height * 0.12f),
                        cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())
                    )
                    drawRoundRect(
                        color = pill,
                        topLeft = Offset(size.width * 0.89f, ry),
                        size = Size(size.width * 0.07f, size.height * 0.12f),
                        cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())
                    )
                }

                // Clean 5x2 center tile grid with 1st tile highlighted
                val cols = 5
                val rows = 2
                val padX = size.width * 0.15f
                val gapX = size.width * 0.025f
                val tileW = (size.width - padX * 2f - gapX * (cols - 1)) / cols
                val tileH = size.height * 0.22f
                val startY = size.height * 0.29f
                val gapY = size.height * 0.08f
                val tileColor = if (previewDark) Color(0xFF232C3C) else Color.White
                val innerColor = if (previewDark) Color(0xFF2E3A4F) else Color(0xFFE3EBF4)

                for (r in 0 until rows) {
                    for (c in 0 until cols) {
                        val left = padX + c * (tileW + gapX)
                        val top = startY + r * (tileH + gapY)
                        val isFirst = r == 0 && c == 0
                        drawRoundRect(
                            color = tileColor,
                            topLeft = Offset(left, top),
                            size = Size(tileW, tileH),
                            cornerRadius = CornerRadius(3.5.dp.toPx(), 3.5.dp.toPx())
                        )
                        drawRoundRect(
                            color = if (isFirst) UNativeCyan.copy(alpha = 0.28f) else innerColor,
                            topLeft = Offset(left + 1.5.dp.toPx(), top + 1.5.dp.toPx()),
                            size = Size(tileW - 3.dp.toPx(), tileH - 3.dp.toPx()),
                            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                        )
                        if (isFirst) {
                            drawRoundRect(
                                color = UNativeCyan,
                                topLeft = Offset(left - 1.dp.toPx(), top - 1.dp.toPx()),
                                size = Size(tileW + 2.dp.toPx(), tileH + 2.dp.toPx()),
                                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                                style = Stroke(width = 1.4.dp.toPx())
                            )
                        }
                    }
                }

                // Bottom centered title pill
                drawRoundRect(
                    color = pill,
                    topLeft = Offset(size.width * 0.30f, size.height * 0.84f),
                    size = Size(size.width * 0.40f, size.height * 0.10f),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                )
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
