package org.unative.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Hand-crafted, crisp geometric console UI icons (100% original, IP-safe, Wii / Wii U inspired).
 * Replaces generic stock icons on top-level chrome so U Native feels like a real first-party OS.
 */
object ConsoleGlyphs {

    /** 2x2 rounded ceramic channel-grid icon for Library */
    @Composable
    fun LibraryGrid(
        color: Color,
        modifier: Modifier = Modifier,
        size: Dp = 22.dp
    ) {
        Canvas(modifier = modifier.size(size)) {
            val w = this.size.width
            val pad = w * 0.08f
            val gap = w * 0.12f
            val cell = (w - pad * 2f - gap) / 2f
            val cr = CornerRadius(cell * 0.30f, cell * 0.30f)

            drawRoundRect(color, Offset(pad, pad), Size(cell, cell), cr)
            drawRoundRect(color.copy(alpha = 0.78f), Offset(pad + cell + gap, pad), Size(cell, cell), cr)
            drawRoundRect(color.copy(alpha = 0.78f), Offset(pad, pad + cell + gap), Size(cell, cell), cr)
            drawRoundRect(color, Offset(pad + cell + gap, pad + cell + gap), Size(cell, cell), cr)
        }
    }

    /** Sleek AOT Compiler core/layers icon for Builds */
    @Composable
    fun CompilerCore(
        color: Color,
        modifier: Modifier = Modifier,
        size: Dp = 22.dp
    ) {
        Canvas(modifier = modifier.size(size)) {
            val w = this.size.width
            val h = this.size.height
            val stroke = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)

            // Precision outer processor housing
            val boxPad = w * 0.22f
            val boxSize = w - boxPad * 2f
            drawRoundRect(
                color = color,
                topLeft = Offset(boxPad, boxPad),
                size = Size(boxSize, boxSize),
                cornerRadius = CornerRadius(w * 0.16f, w * 0.16f),
                style = stroke
            )
            // Solid inner native core
            val corePad = w * 0.36f
            val coreSize = w - corePad * 2f
            drawRoundRect(
                color = color,
                topLeft = Offset(corePad, corePad),
                size = Size(coreSize, coreSize),
                cornerRadius = CornerRadius(w * 0.09f, w * 0.09f)
            )
            // Clean architectural pin leads (2 per side)
            val pins = listOf(w * 0.38f, w * 0.62f)
            val pinLen = w * 0.13f
            val pinW = w * 0.085f
            pins.forEach { p ->
                drawLine(color, Offset(p, w * 0.06f), Offset(p, w * 0.06f + pinLen), pinW, StrokeCap.Round)
                drawLine(color, Offset(p, h - w * 0.06f - pinLen), Offset(p, h - w * 0.06f), pinW, StrokeCap.Round)
                drawLine(color, Offset(w * 0.06f, p), Offset(w * 0.06f + pinLen, p), pinW, StrokeCap.Round)
                drawLine(color, Offset(w - w * 0.06f - pinLen, p), Offset(w - w * 0.06f, p), pinW, StrokeCap.Round)
            }
        }
    }

    /** Precision 3-rail console filter sliders icon */
    @Composable
    fun FilterSliders(
        color: Color,
        modifier: Modifier = Modifier,
        size: Dp = 22.dp
    ) {
        Canvas(modifier = modifier.size(size)) {
            val w = this.size.width
            val h = this.size.height
            val trackW = w * 0.095f
            val knobR = w * 0.115f
            val ys = listOf(h * 0.24f, h * 0.50f, h * 0.76f)
            val knobXs = listOf(w * 0.34f, w * 0.68f, w * 0.44f)

            ys.forEachIndexed { idx, y ->
                val kx = knobXs[idx]
                drawLine(color.copy(alpha = 0.45f), Offset(w * 0.10f, y), Offset(w * 0.90f, y), trackW, StrokeCap.Round)
                drawLine(color, Offset(w * 0.10f, y), Offset(kx, y), trackW, StrokeCap.Round)
                drawCircle(color, radius = knobR, center = Offset(kx, y))
            }
        }
    }

    /** Machined 8-tooth precision console settings gear */
    @Composable
    fun ConsoleGear(
        color: Color,
        modifier: Modifier = Modifier,
        size: Dp = 22.dp
    ) {
        Canvas(modifier = modifier.size(size)) {
            val w = this.size.width
            val cx = w * 0.5f
            val cy = this.size.height * 0.5f
            val outerR = w * 0.44f
            val baseR = w * 0.32f
            val innerR = w * 0.15f
            val teeth = 8

            val path = Path()
            val step = (2.0 * PI) / (teeth * 4)
            for (i in 0 until teeth * 4) {
                val angle = i * step - PI / 2.0
                val mod = i % 4
                val r = if (mod == 0 || mod == 1) outerR else baseR
                val x = cx + (cos(angle) * r).toFloat()
                val y = cy + (sin(angle) * r).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path, color = color)

            // Crisp aperture ring cut visually via stroke
            drawCircle(
                color = color,
                radius = baseR * 0.96f,
                center = Offset(cx, cy)
            )
            // Center cutout rendered cleanly as hollow circle ring by drawing an inner ring
            drawCircle(
                color = Color.White.copy(alpha = 0.92f),
                radius = innerR,
                center = Offset(cx, cy)
            )
        }
    }

    /** Clean sleek handheld controller silhouette */
    @Composable
    fun GamepadBadge(
        color: Color,
        modifier: Modifier = Modifier,
        size: Dp = 18.dp
    ) {
        Canvas(modifier = modifier.size(size)) {
            val w = this.size.width
            val h = this.size.height
            val stroke = Stroke(width = w * 0.10f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.08f, h * 0.24f),
                size = Size(w * 0.84f, h * 0.52f),
                cornerRadius = CornerRadius(h * 0.26f, h * 0.26f),
                style = stroke
            )
            // Left D-pad cross
            val lx = w * 0.31f
            val cy = h * 0.50f
            drawLine(color, Offset(lx - w * 0.08f, cy), Offset(lx + w * 0.08f, cy), w * 0.085f, StrokeCap.Round)
            drawLine(color, Offset(lx, cy - w * 0.08f), Offset(lx, cy + w * 0.08f), w * 0.085f, StrokeCap.Round)
            // Right twin face buttons
            drawCircle(color, radius = w * 0.055f, center = Offset(w * 0.65f, h * 0.55f))
            drawCircle(color, radius = w * 0.055f, center = Offset(w * 0.74f, h * 0.45f))
        }
    }
}
