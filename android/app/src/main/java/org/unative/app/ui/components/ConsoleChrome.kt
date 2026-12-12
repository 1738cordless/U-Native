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
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.ViewModule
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

enum class MainNavTab(val index: Int, val label: String, val icon: ImageVector) {
    LIBRARY(0, "Library", Icons.Rounded.ViewModule),
    BUILDS(1, "Builds", Icons.Rounded.Memory),
    SETTINGS(2, "Settings", Icons.Rounded.Settings)
}

/**
 * Clean, minimal console status & navigation header modeled after the user's handheld reference:
 * Left floating clock/date pill, center segmented tab bar, right battery/controller pill.
 */
@Composable
fun ConsoleTopBar(
    currentTab: Int,
    isBuilding: Boolean,
    controllerConnected: Boolean,
    controllerName: String?,
    showCenterTabs: Boolean,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    val status = rememberSystemStatus()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left: Clean Clock & Date Pill
        Column(
            modifier = Modifier
                .shadow(4.dp, RoundedCornerShape(16.dp), ambientColor = Color.Black.copy(alpha = 0.08f))
                .clip(RoundedCornerShape(16.dp))
                .background(palette.pillBackground)
                .border(1.dp, palette.glassBorder, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = status.timeText,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = palette.textPrimary,
                lineHeight = 16.sp
            )
            Text(
                text = status.dateText,
                fontSize = 9.5.sp,
                color = palette.textSecondary,
                lineHeight = 11.sp
            )
        }

        // Center: Clean Segmented Navigation Capsule (landscape / tablet)
        if (showCenterTabs) {
            ConsoleTabCapsule(
                currentTab = currentTab,
                isBuilding = isBuilding,
                showBumperHints = controllerConnected,
                onSelectTab = onSelectTab
            )
        }

        // Right: Battery & Controller Status Pill
        Row(
            modifier = Modifier
                .shadow(4.dp, RoundedCornerShape(16.dp), ambientColor = Color.Black.copy(alpha = 0.08f))
                .clip(RoundedCornerShape(16.dp))
                .background(palette.pillBackground)
                .border(1.dp, palette.glassBorder, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (controllerConnected) {
                Icon(
                    imageVector = Icons.Rounded.SportsEsports,
                    contentDescription = controllerName ?: "Controller Connected",
                    tint = palette.accentSuccess,
                    modifier = Modifier.size(18.dp)
                )
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(14.dp)
                        .background(palette.divider)
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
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
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary
                )
            }
        }
    }
}

@Composable
fun ConsoleTabCapsule(
    currentTab: Int,
    isBuilding: Boolean,
    showBumperHints: Boolean,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current

    Row(
        modifier = modifier
            .shadow(4.dp, RoundedCornerShape(18.dp), ambientColor = Color.Black.copy(alpha = 0.08f))
            .clip(RoundedCornerShape(18.dp))
            .background(palette.glassNavBar)
            .border(1.dp, palette.glassBorder, RoundedCornerShape(18.dp))
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (showBumperHints) {
            BumperHintTag("L1")
        }

        MainNavTab.entries.forEach { tab ->
            val selected = currentTab == tab.index
            val pillShape = RoundedCornerShape(13.dp)
            Row(
                modifier = Modifier
                    .consoleFocusable(
                        cornerRadius = 13.dp,
                        scaleOnFocus = 1.03f,
                        isSelected = selected,
                        onClick = { onSelectTab(tab.index) }
                    )
                    .background(
                        color = if (selected) {
                            palette.accentPrimary.copy(alpha = if (palette.isDark) 0.22f else 0.12f)
                        } else Color.Transparent,
                        shape = pillShape
                    )
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = if (selected) palette.accentPrimary else palette.textSecondary,
                        modifier = Modifier.size(17.dp)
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
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) palette.accentPrimary else palette.textSecondary,
                    maxLines = 1
                )
            }
        }

        if (showBumperHints) {
            BumperHintTag("R1")
        }
    }
}

@Composable
private fun BumperHintTag(label: String) {
    val palette = LocalUNativeColors.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(palette.glassCardSubtle)
            .border(1.dp, palette.glassBorder, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = palette.textSecondary
        )
    }
}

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
 * Tasteful proportions that fit comfortably on both landscape handhelds and phones.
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
        // Compact 16:9 miniature screen preview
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
                // Mini clock & battery pills
                drawRoundRect(
                    color = pill,
                    topLeft = Offset(size.width * 0.05f, size.height * 0.08f),
                    size = Size(size.width * 0.20f, size.height * 0.15f),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                )
                drawRoundRect(
                    color = pill,
                    topLeft = Offset(size.width * 0.75f, size.height * 0.08f),
                    size = Size(size.width * 0.20f, size.height * 0.15f),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                )

                // Clean 4x2 neutral tile grid with 1st tile highlighted in sky blue
                val cols = 4
                val rows = 2
                val padX = size.width * 0.10f
                val gapX = size.width * 0.04f
                val tileW = (size.width - padX * 2f - gapX * (cols - 1)) / cols
                val tileH = size.height * 0.22f
                val startY = size.height * 0.30f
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
                            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                        )
                        drawRoundRect(
                            color = if (isFirst) UNativeCyan.copy(alpha = 0.28f) else innerColor,
                            topLeft = Offset(left + 2.dp.toPx(), top + 2.dp.toPx()),
                            size = Size(tileW - 4.dp.toPx(), tileH - 4.dp.toPx()),
                            cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())
                        )
                        if (isFirst) {
                            drawRoundRect(
                                color = UNativeCyan,
                                topLeft = Offset(left - 1.dp.toPx(), top - 1.dp.toPx()),
                                size = Size(tileW + 2.dp.toPx(), tileH + 2.dp.toPx()),
                                cornerRadius = CornerRadius(4.5.dp.toPx(), 4.5.dp.toPx()),
                                style = Stroke(width = 1.5.dp.toPx())
                            )
                        }
                    }
                }

                // Mini bottom title bar
                drawRoundRect(
                    color = pill,
                    topLeft = Offset(size.width * 0.30f, size.height * 0.85f),
                    size = Size(size.width * 0.40f, size.height * 0.09f),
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
