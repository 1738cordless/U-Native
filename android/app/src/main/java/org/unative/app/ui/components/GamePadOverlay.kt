package org.unative.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.unative.app.model.VpadButtons
import org.unative.app.ui.theme.UNativeCyan

@Composable
fun GamePadOverlay(
    onButtonChanged: (bit: Int, pressed: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 18.dp)
    ) {
        // Top shoulder buttons (L/ZL left, R/ZR right)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ShoulderButton("ZL") { onButtonChanged(VpadButtons.ZL, it) }
                ShoulderButton("L") { onButtonChanged(VpadButtons.L, it) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ShoulderButton("R") { onButtonChanged(VpadButtons.R, it) }
                ShoulderButton("ZR") { onButtonChanged(VpadButtons.ZR, it) }
            }
        }

        // Left D-Pad cluster
        Column(
            modifier = Modifier.align(Alignment.BottomStart),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            PadButton("▲", 46.dp) { onButtonChanged(VpadButtons.UP, it) }
            Row(horizontalArrangement = Arrangement.spacedBy(38.dp)) {
                PadButton("◀", 46.dp) { onButtonChanged(VpadButtons.LEFT, it) }
                PadButton("▶", 46.dp) { onButtonChanged(VpadButtons.RIGHT, it) }
            }
            PadButton("▼", 46.dp) { onButtonChanged(VpadButtons.DOWN, it) }
        }

        // Bottom center MINUS / HOME / PLUS
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            ShoulderButton("-") { onButtonChanged(VpadButtons.MINUS, it) }
            ShoulderButton("HOME") { onButtonChanged(VpadButtons.HOME, it) }
            ShoulderButton("+") { onButtonChanged(VpadButtons.PLUS, it) }
        }

        // Right ABXY cluster (Wii U layout: X top, Y left, A right, B bottom)
        Column(
            modifier = Modifier.align(Alignment.BottomEnd),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            PadButton("X", 50.dp) { onButtonChanged(VpadButtons.X, it) }
            Row(horizontalArrangement = Arrangement.spacedBy(42.dp)) {
                PadButton("Y", 50.dp) { onButtonChanged(VpadButtons.Y, it) }
                PadButton("A", 50.dp) { onButtonChanged(VpadButtons.A, it) }
            }
            PadButton("B", 50.dp) { onButtonChanged(VpadButtons.B, it) }
        }
    }
}

@Composable
private fun PadButton(label: String, size: Dp, onPressed: (Boolean) -> Unit) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(if (pressed) UNativeCyan.copy(alpha = 0.65f) else Color.Black.copy(alpha = 0.42f))
            .border(1.5.dp, Color.White.copy(alpha = 0.45f), CircleShape)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        onPressed(true)
                        tryAwaitRelease()
                        pressed = false
                        onPressed(false)
                    }
                )
            }
    ) {
        Text(label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}

@Composable
private fun ShoulderButton(label: String, onPressed: (Boolean) -> Unit) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .height(36.dp)
            .widthIn(min = 56.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (pressed) UNativeCyan.copy(alpha = 0.65f) else Color.Black.copy(alpha = 0.45f))
            .border(1.dp, Color.White.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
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
