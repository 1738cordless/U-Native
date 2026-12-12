package org.unative.app.ui.components

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Build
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeAccentGreen
import org.unative.app.ui.theme.UNativeAmber
import org.unative.app.ui.theme.UNativeCyan
import org.unative.app.ui.theme.UNativeCyanGlow
import org.unative.app.ui.theme.UNativeViolet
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
    val dateFmt = SimpleDateFormat("dd/MM", Locale.getDefault())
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

enum class MainNavTab(val index: Int, val label: String, val icon: ImageVector, val accent: Color) {
    LIBRARY(0, "Library", Icons.Rounded.ViewModule, UNativeCyan),
    BUILDS(1, "Builds", Icons.Rounded.Memory, UNativeAccentGreen),
    SETTINGS(2, "Settings", Icons.Rounded.Settings, UNativeViolet)
}

/**
 * Wii U / modern console-inspired floating status & tab chrome bar.
 * Shows live clock/date, center frosted tab capsule (on wide/landscape screens),
 * and live battery + controller indicator pill.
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
        // Left: Brand + Live Clock Pill (reference image 2 style!)
        Row(
            modifier = Modifier
                .shadow(6.dp, RoundedCornerShape(20.dp), ambientColor = Color.Black.copy(alpha = 0.12f))
                .clip(RoundedCornerShape(20.dp))
                .background(palette.pillBackground)
                .border(1.dp, palette.glassBorder, RoundedCornerShape(20.dp))
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Image(
                painter = painterResource(R.drawable.u_native_logo),
                contentDescription = "U Native",
                contentScale = ContentScale.Fit,
                modifier = Modifier.height(20.dp)
            )
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(18.dp)
                    .background(palette.divider)
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = status.timeText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary,
                    lineHeight = 14.sp
                )
                Text(
                    text = status.dateText,
                    fontSize = 9.5.sp,
                    color = palette.textSecondary,
                    lineHeight = 11.sp
                )
            }
        }

        // Center: Floating Console Tab Capsule (shown in top bar on landscape/tablet)
        if (showCenterTabs) {
            ConsoleTabCapsule(
                currentTab = currentTab,
                isBuilding = isBuilding,
                showBumperHints = controllerConnected,
                onSelectTab = onSelectTab
            )
        }

        // Right: Controller Indicator + Live Battery Pill
        Row(
            modifier = Modifier
                .shadow(6.dp, RoundedCornerShape(20.dp), ambientColor = Color.Black.copy(alpha = 0.12f))
                .clip(RoundedCornerShape(20.dp))
                .background(palette.pillBackground)
                .border(1.dp, palette.glassBorder, RoundedCornerShape(20.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (controllerConnected) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(UNativeAccentGreen)
                    )
                    Icon(
                        imageVector = Icons.Rounded.SportsEsports,
                        contentDescription = controllerName ?: "Controller Connected",
                        tint = UNativeAccentGreen,
                        modifier = Modifier.size(17.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(16.dp)
                        .background(palette.divider)
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val batteryTint = when {
                    status.isCharging -> UNativeAccentGreen
                    status.batteryPercent <= 18 -> palette.accentDanger
                    status.batteryPercent <= 35 -> UNativeAmber
                    else -> UNativeAccentGreen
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
                    color = palette.textPrimary
                )
            }
        }
    }
}

/**
 * Floating frosted console navigation capsule (used in top bar on landscape & bottom dock on portrait).
 */
@Composable
fun ConsoleTabCapsule(
    currentTab: Int,
    isBuilding: Boolean,
    showBumperHints: Boolean,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    val pulseAlpha = if (isBuilding) {
        val inf = rememberInfiniteTransition(label = "buildDot")
        val a by inf.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "buildDotAlpha"
        )
        a
    } else 1f

    Row(
        modifier = modifier
            .shadow(10.dp, RoundedCornerShape(24.dp), ambientColor = Color.Black.copy(alpha = 0.16f))
            .clip(RoundedCornerShape(24.dp))
            .background(palette.glassNavBar)
            .border(1.2.dp, palette.glassBorder, RoundedCornerShape(24.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (showBumperHints) {
            BumperHintTag("L1")
        }

        MainNavTab.entries.forEach { tab ->
            val selected = currentTab == tab.index
            val pillShape = RoundedCornerShape(18.dp)
            Row(
                modifier = Modifier
                    .consoleFocusable(
                        cornerRadius = 18.dp,
                        scaleOnFocus = 1.05f,
                        isSelected = selected,
                        onClick = { onSelectTab(tab.index) }
                    )
                    .background(
                        brush = if (selected) {
                            Brush.horizontalGradient(
                                listOf(
                                    tab.accent.copy(alpha = if (palette.isDark) 0.34f else 0.18f),
                                    UNativeCyanGlow.copy(alpha = if (palette.isDark) 0.24f else 0.12f)
                                )
                            )
                        } else {
                            Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                        },
                        shape = pillShape
                    )
                    .border(
                        width = if (selected) 1.dp else 0.dp,
                        color = if (selected) tab.accent.copy(alpha = 0.65f) else Color.Transparent,
                        shape = pillShape
                    )
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Box {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = if (selected) tab.accent else palette.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                    if (tab == MainNavTab.BUILDS && isBuilding) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 3.dp, y = (-2).dp)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(UNativeCyanGlow.copy(alpha = pulseAlpha))
                        )
                    }
                }
                Text(
                    text = tab.label,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) palette.textPrimary else palette.textSecondary,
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
            .clip(RoundedCornerShape(8.dp))
            .background(palette.textMuted.copy(alpha = 0.16f))
            .border(1.dp, palette.glassBorder, RoundedCornerShape(8.dp))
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

/**
 * Compact controller glyph bar at the bottom of the screen (shows relevant shortcuts).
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
            .background(palette.pillBackground.copy(alpha = 0.9f))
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
                        .clip(RoundedCornerShape(6.dp))
                        .background(palette.accentPrimary.copy(alpha = 0.18f))
                        .border(1.dp, palette.accentPrimary.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = glyph,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = palette.accentPrimary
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
 * Clean, compact miniature console theme preview card (Classic Pearl Light vs Midnight Horizon Dark).
 * Used in both First-Launch Setup Wizard and Settings -> Appearance.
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
    val shape = RoundedCornerShape(20.dp)

    Column(
        modifier = modifier
            .consoleFocusable(
                cornerRadius = 20.dp,
                scaleOnFocus = 1.03f,
                isSelected = selected,
                onClick = onClick
            )
            .background(palette.glassCard, shape)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) palette.accentPrimary else palette.glassBorder,
                shape = shape
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Compact miniature console screen preview (16:9 ratio, tasteful height)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(92.dp)
                .clip(RoundedCornerShape(14.dp))
                .border(
                    width = 1.dp,
                    color = if (previewDark) Color(0x4435D0FF) else Color(0x330084C2),
                    shape = RoundedCornerShape(14.dp)
                )
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val bgTop = if (previewDark) Color(0xFF0B1322) else Color(0xFFF6FAFE)
                val bgBottom = if (previewDark) Color(0xFF132238) else Color(0xFFE3EEF8)
                drawRect(Brush.verticalGradient(listOf(bgTop, bgBottom)))

                // Mini top clock & battery pills
                val pillFill = if (previewDark) Color(0xCC1B2B44) else Color(0xEFFFFFFF)
                drawRoundRect(
                    color = pillFill,
                    topLeft = Offset(size.width * 0.05f, size.height * 0.08f),
                    size = Size(size.width * 0.22f, size.height * 0.15f),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                )
                drawRoundRect(
                    color = pillFill,
                    topLeft = Offset(size.width * 0.74f, size.height * 0.08f),
                    size = Size(size.width * 0.21f, size.height * 0.15f),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                )

                // Mini 4x2 glossy tile grid with 1st tile highlighted in cyan
                val tileColors = listOf(
                    Color(0xFF00A8E8), Color(0xFF22C58B), Color(0xFFF5A524), Color(0xFF7B74FF),
                    Color(0xFFEF5A6F), Color(0xFF38BDF8), Color(0xFF34D399), Color(0xFFA78BFA)
                )
                val cols = 4
                val rows = 2
                val padX = size.width * 0.08f
                val gapX = size.width * 0.035f
                val tileW = (size.width - padX * 2f - gapX * (cols - 1)) / cols
                val tileH = size.height * 0.23f
                val startY = size.height * 0.30f
                val gapY = size.height * 0.08f

                for (r in 0 until rows) {
                    for (c in 0 until cols) {
                        val idx = r * cols + c
                        val left = padX + c * (tileW + gapX)
                        val top = startY + r * (tileH + gapY)
                        val isFirst = idx == 0
                        val tileBg = if (previewDark) Color(0xFF1D2E48) else Color.White
                        drawRoundRect(
                            color = tileBg,
                            topLeft = Offset(left, top),
                            size = Size(tileW, tileH),
                            cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
                        )
                        // Mini cover swatch inside tile
                        drawRoundRect(
                            color = tileColors[idx].copy(alpha = if (previewDark) 0.85f else 0.78f),
                            topLeft = Offset(left + 2.dp.toPx(), top + 2.dp.toPx()),
                            size = Size(tileW - 4.dp.toPx(), tileH - 4.dp.toPx()),
                            cornerRadius = CornerRadius(3.5.dp.toPx(), 3.5.dp.toPx())
                        )
                        if (isFirst) {
                            drawRoundRect(
                                color = Color(0xFF28C8FF),
                                topLeft = Offset(left - 1.5.dp.toPx(), top - 1.5.dp.toPx()),
                                size = Size(tileW + 3.dp.toPx(), tileH + 3.dp.toPx()),
                                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.8.dp.toPx())
                            )
                        }
                    }
                }

                // Mini bottom selected title pill
                drawRoundRect(
                    color = pillFill,
                    topLeft = Offset(size.width * 0.28f, size.height * 0.85f),
                    size = Size(size.width * 0.44f, size.height * 0.10f),
                    cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
                )
            }
        }

        // Caption + selected checkmark
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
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
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
