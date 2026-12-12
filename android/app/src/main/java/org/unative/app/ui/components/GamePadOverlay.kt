package org.unative.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.unative.app.model.VpadButtons
import org.unative.app.ui.theme.UNativeCyanGlow
import kotlin.math.hypot

// Peanuts Native / Eden-inspired clean floating Wii U GamePad touch overlay.
// Features real draggable dual analog thumbsticks, D-Pad, ABXY, L/R/ZL/ZR, -/HOME/+,
// customizable opacity & scale, and optional haptic feedback.
@Composable
fun GamePadOverlay(
    opacity: Float,
    scale: Float,
    hapticsEnabled: Boolean,
    onButtonChanged: (bit: Int, pressed: Boolean) -> Unit,
    onLeftStickChanged: (x: Float, y: Float) -> Unit,
    onRightStickChanged: (x: Float, y: Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val s = scale.coerceIn(0.75f, 1.35f)
    val haptics = LocalHapticFeedback.current

    fun fireHaptic() {
        if (hapticsEnabled) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .alpha(opacity.coerceIn(0.2f, 1.0f))
            .padding(horizontal = 20.dp, vertical = 14.dp)
    ) {
        // Top shoulders: ZL / L on left, R / ZR on right
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ShoulderPill("ZL", s, ::fireHaptic) { onButtonChanged(VpadButtons.ZL, it) }
                ShoulderPill("L", s, ::fireHaptic) { onButtonChanged(VpadButtons.L, it) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ShoulderPill("R", s, ::fireHaptic) { onButtonChanged(VpadButtons.R, it) }
                ShoulderPill("ZR", s, ::fireHaptic) { onButtonChanged(VpadButtons.ZR, it) }
            }
        }

        // Left side: Virtual Left Analog Stick + D-Pad below/beside
        Row(
            modifier = Modifier.align(Alignment.BottomStart),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                VirtualThumbstick(
                    size = (104 * s).dp,
                    label = "L",
                    onMoved = onLeftStickChanged
                )
                Spacer(Modifier.height(10.dp))
                // Compact D-Pad
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    RoundActionButton("▲", (38 * s).dp, ::fireHaptic) { onButtonChanged(VpadButtons.UP, it) }
                    Row(horizontalArrangement = Arrangement.spacedBy((32 * s).dp)) {
                        RoundActionButton("◀", (38 * s).dp, ::fireHaptic) { onButtonChanged(VpadButtons.LEFT, it) }
                        RoundActionButton("▶", (38 * s).dp, ::fireHaptic) { onButtonChanged(VpadButtons.RIGHT, it) }
                    }
                    RoundActionButton("▼", (38 * s).dp, ::fireHaptic) { onButtonChanged(VpadButtons.DOWN, it) }
                }
            }
        }

        // Bottom center: MINUS / HOME / PLUS
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ShoulderPill("−", s, ::fireHaptic) { onButtonChanged(VpadButtons.MINUS, it) }
            ShoulderPill("HOME", s, ::fireHaptic) { onButtonChanged(VpadButtons.HOME, it) }
            ShoulderPill("+", s, ::fireHaptic) { onButtonChanged(VpadButtons.PLUS, it) }
        }

        // Right side: ABXY diamond + Right Analog Stick
        Row(
            modifier = Modifier.align(Alignment.BottomEnd),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            VirtualThumbstick(
                size = (96 * s).dp,
                label = "R",
                onMoved = onRightStickChanged
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                RoundActionButton("X", (46 * s).dp, ::fireHaptic) { onButtonChanged(VpadButtons.X, it) }
                Row(horizontalArrangement = Arrangement.spacedBy((38 * s).dp)) {
                    RoundActionButton("Y", (46 * s).dp, ::fireHaptic) { onButtonChanged(VpadButtons.Y, it) }
                    RoundActionButton("A", (46 * s).dp, ::fireHaptic) { onButtonChanged(VpadButtons.A, it) }
                }
                RoundActionButton("B", (46 * s).dp, ::fireHaptic) { onButtonChanged(VpadButtons.B, it) }
            }
        }
    }
}

@Composable
private fun VirtualThumbstick(
    size: Dp,
    label: String,
    onMoved: (x: Float, y: Float) -> Unit
) {
    val maxRadiusPx = with(LocalDensity.current) { (size * 0.34f).toPx() }
    var knobOffset by remember { mutableStateOf(Offset.Zero) }
    var active by remember { mutableStateOf(false) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size)
            .pointerInput(maxRadiusPx) {
                detectDragGestures(
                    onDragStart = { active = true },
                    onDragEnd = {
                        active = false
                        knobOffset = Offset.Zero
                        onMoved(0f, 0f)
                    },
                    onDragCancel = {
                        active = false
                        knobOffset = Offset.Zero
                        onMoved(0f, 0f)
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        val raw = knobOffset + dragAmount
                        val dist = hypot(raw.x, raw.y)
                        val clamped = if (dist > maxRadiusPx && dist > 0f) {
                            Offset(raw.x / dist * maxRadiusPx, raw.y / dist * maxRadiusPx)
                        } else raw
                        knobOffset = clamped
                        onMoved(
                            (clamped.x / maxRadiusPx).coerceIn(-1f, 1f),
                            (-clamped.y / maxRadiusPx).coerceIn(-1f, 1f)
                        )
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val outerR = this.size.minDimension * 0.46f
            val innerR = this.size.minDimension * 0.21f
            // Translucent outer ring
            drawCircle(
                color = Color.Black.copy(alpha = 0.35f),
                radius = outerR,
                center = center
            )
            drawCircle(
                color = if (active) UNativeCyanGlow.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.38f),
                radius = outerR,
                center = center,
                style = Stroke(width = 2.dp.toPx())
            )
            // Draggable inner thumbstick cap
            val knobCenter = center + knobOffset
            drawCircle(
                color = if (active) UNativeCyanGlow.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.30f),
                radius = innerR,
                center = knobCenter
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.75f),
                radius = innerR,
                center = knobCenter,
                style = Stroke(width = 1.5.dp.toPx())
            )
        }
        if (!active) {
            Text(label, color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun RoundActionButton(
    label: String,
    size: Dp,
    onHaptic: () -> Unit,
    onPressed: (Boolean) -> Unit
) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(if (pressed) UNativeCyanGlow.copy(alpha = 0.70f) else Color.Black.copy(alpha = 0.38f))
            .border(
                width = if (pressed) 2.dp else 1.5.dp,
                color = if (pressed) Color.White else Color.White.copy(alpha = 0.48f),
                shape = CircleShape
            )
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        onHaptic()
                        onPressed(true)
                        tryAwaitRelease()
                        pressed = false
                        onPressed(false)
                    }
                )
            }
    ) {
        Text(label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}

@Composable
private fun ShoulderPill(
    label: String,
    scale: Float,
    onHaptic: () -> Unit,
    onPressed: (Boolean) -> Unit
) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .height((34 * scale).dp)
            .widthIn(min = (52 * scale).dp)
            .clip(RoundedCornerShape(18.dp))
            .background(if (pressed) UNativeCyanGlow.copy(alpha = 0.72f) else Color.Black.copy(alpha = 0.40f))
            .border(
                width = 1.25.dp,
                color = if (pressed) Color.White else Color.White.copy(alpha = 0.45f),
                shape = RoundedCornerShape(18.dp)
            )
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        onHaptic()
                        onPressed(true)
                        tryAwaitRelease()
                        pressed = false
                        onPressed(false)
                    }
                )
            }
            .padding(horizontal = 12.dp)
    ) {
        Text(label, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
    }
}
