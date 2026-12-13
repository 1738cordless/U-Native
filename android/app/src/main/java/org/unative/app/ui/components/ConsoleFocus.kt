package org.unative.app.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeCyan
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Single root-driven fluid cursor phase (0f..1f continuous loop) read strictly inside GPU draw passes.
 * Zero per-tile recomposition — drives the razor-sharp Switch-style flowing cyan outline.
 */
val LocalCursorBreath = staticCompositionLocalOf<State<Float>> {
    mutableFloatStateOf(0f)
}

@Composable
fun ProvideCursorBreath(content: @Composable () -> Unit) {
    val infinite = rememberInfiniteTransition(label = "fluidCursorLoop")
    val phase = infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "fluidCursorPhase"
    )
    CompositionLocalProvider(LocalCursorBreath provides phase, content = content)
}

/**
 * Switch OS-inspired crisp, fluid cyan cursor outline:
 * - ZERO bloom, ZERO fuzzy outer glow, ZERO blurry halo.
 * - Single razor-sharp 3.2dp stroke whose cyan-to-aqua color wave glides continuously around the perimeter.
 * - Optional crisp 1dp inner contrast rim so the cursor stays unmistakable over bright or dark artwork.
 */
fun ContentDrawScope.drawBreathingCyanOutline(
    cornerRadiusPx: Float,
    primaryColor: Color,
    breath: Float,
    strong: Boolean = true
) {
    val angleRad = (breath * 2.0 * PI).toFloat()
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f
    val rx = size.width * 0.68f
    val ry = size.height * 0.68f
    val dx = cos(angleRad) * rx
    val dy = sin(angleRad) * ry

    val cDeep = if (strong) Color(0xFF009CE8) else primaryColor.copy(alpha = 0.80f)
    val cMid = if (strong) Color(0xFF00D4E8) else primaryColor
    val cBright = if (strong) Color(0xFF5CF2FF) else Color(0xFF42E2F5)

    val fluidBrush = Brush.linearGradient(
        colors = listOf(cDeep, cMid, cBright, cMid, cDeep),
        start = Offset(cx - dx, cy - dy),
        end = Offset(cx + dx, cy + dy)
    )

    val strokeWidth = if (strong) 3.2.dp.toPx() else 2.6.dp.toPx()
    val inset = strokeWidth * 0.5f - 1.0.dp.toPx()
    val cr = CornerRadius((cornerRadiusPx - inset).coerceAtLeast(2f), (cornerRadiusPx - inset).coerceAtLeast(2f))

    // Razor-sharp single fluid cyan border (zero bloom!)
    drawRoundRect(
        brush = fluidBrush,
        topLeft = Offset(inset, inset),
        size = Size(size.width - inset * 2f, size.height - inset * 2f),
        cornerRadius = cr,
        style = Stroke(width = strokeWidth)
    )
}

/**
 * Explicit deterministic fluid Switch-style cursor modifier (used by Library grid, Top Bar, Setup, and Drawer).
 */
fun Modifier.explicitBreathingCursor(
    active: Boolean,
    cornerRadius: Dp = 14.dp,
    scaleWhenActive: Float = 1.028f,
    subtleSelectedOutline: Boolean = false
): Modifier = composed {
    val palette = LocalUNativeColors.current
    val breathState = LocalCursorBreath.current
    val scale by animateFloatAsState(
        targetValue = if (active) scaleWhenActive else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "explicitCursorScale"
    )

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            clip = false
        }
        .drawWithContent {
            drawContent()
            if (active) {
                drawBreathingCyanOutline(
                    cornerRadiusPx = cornerRadius.toPx(),
                    primaryColor = palette.focusRingPrimary,
                    breath = breathState.value,
                    strong = true
                )
            } else if (subtleSelectedOutline) {
                val cr = CornerRadius(cornerRadius.toPx(), cornerRadius.toPx())
                drawRoundRect(
                    color = palette.focusRingPrimary.copy(alpha = 0.42f),
                    topLeft = Offset.Zero,
                    size = size,
                    cornerRadius = cr,
                    style = Stroke(width = 1.8.dp.toPx())
                )
            }
        }
}

/**
 * Standard Compose-focusable console modifier (used in Settings, Builds, Game Page, and Dialogs).
 * Draws the crisp zero-bloom fluid cyan outline cleanly on top of content.
 */
fun Modifier.consoleFocusable(
    cornerRadius: Dp = 12.dp,
    scaleOnFocus: Float = 1.018f,
    enabled: Boolean = true,
    isSelected: Boolean = false,
    breatheWhenSelected: Boolean = false,
    onFocused: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null
): Modifier = composed {
    val palette = LocalUNativeColors.current
    val breathState = LocalCursorBreath.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val showFluidCursor = isFocused || (breatheWhenSelected && isSelected)

    val scale by animateFloatAsState(
        targetValue = if (isFocused) scaleOnFocus else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "consoleFocusScale"
    )

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            clip = false
        }
        .onFocusChanged { state ->
            if (state.isFocused) onFocused?.invoke()
        }
        .onPreviewKeyEvent { ev ->
            if (!enabled || onClick == null) return@onPreviewKeyEvent false
            if (ev.type == KeyEventType.KeyUp && (
                    ev.key == Key.DirectionCenter ||
                        ev.key == Key.Enter ||
                        ev.key == Key.NumPadEnter ||
                        ev.key == Key.ButtonA ||
                        ev.key == Key.Spacebar
                    )
            ) {
                onClick()
                true
            } else {
                false
            }
        }
        .drawWithContent {
            drawContent()
            if (showFluidCursor) {
                drawBreathingCyanOutline(
                    cornerRadiusPx = cornerRadius.toPx(),
                    primaryColor = palette.focusRingPrimary,
                    breath = breathState.value,
                    strong = isFocused
                )
            } else if (isSelected) {
                val cr = CornerRadius(cornerRadius.toPx(), cornerRadius.toPx())
                drawRoundRect(
                    color = palette.accentPrimary.copy(alpha = 0.55f),
                    topLeft = Offset.Zero,
                    size = size,
                    cornerRadius = cr,
                    style = Stroke(width = 1.6.dp.toPx())
                )
            }
        }
        .then(
            if (onClick != null) {
                Modifier.clickable(
                    enabled = enabled,
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick
                )
            } else {
                Modifier.focusable(enabled = enabled, interactionSource = interactionSource)
            }
        )
}

/**
 * Zero-lag authentic Wii / Wii U ceramic canvas backdrop:
 * - Pre-bakes a single tiny 24dp x 24dp micro-dot tile ONCE into a repeating GPU BitmapShader
 *   (1 single textured quad draw call instead of 2,500 drawCircle() calls per frame!).
 * - Layers 2 calm, ultra-smooth Wii U-inspired ceramic horizon arcs gently drifting at 60/120fps
 *   with near-zero CPU/GPU overhead.
 */
@Composable
fun HorizonBackdrop(modifier: Modifier = Modifier) {
    val palette = LocalUNativeColors.current
    val density = LocalDensity.current

    // Pre-bake static repeating soft circular dot tile ONCE per theme/density
    val dotShaderBrush = remember(palette.isDark, palette.backdropDotColor, density.density) {
        val tilePx = with(density) { 22.dp.toPx() }.roundToInt().coerceAtLeast(16)
        val dotRadiusPx = with(density) { 4.8.dp.toPx() }
        val bmp = Bitmap.createBitmap(tilePx, tilePx, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.backdropDotColor.toArgb()
            style = Paint.Style.FILL
        }
        canvas.drawCircle(tilePx * 0.5f, tilePx * 0.5f, dotRadiusPx, paint)
        ShaderBrush(BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT))
    }

    val infinite = rememberInfiniteTransition(label = "wiiuHorizonWave")
    val wavePhase = infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 16_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "horizonPhase"
    )

    val wavePath1 = remember { Path() }
    val wavePath2 = remember { Path() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val baseBrush = Brush.verticalGradient(
                    colors = listOf(palette.backdropTop, palette.backdropBottom)
                )
                val bandColor1 = if (palette.isDark) {
                    Color(0x14209CE0)
                } else {
                    Color(0x12009CE0)
                }
                val bandColor2 = if (palette.isDark) {
                    Color(0x0E38C8F0)
                } else {
                    Color(0x0C6CC8F2)
                }

                onDrawBehind {
                    // 1. Clean ceramic base gradient
                    drawRect(brush = baseBrush)
                    // 2. Single-quad GPU repeating soft circular dot pattern (main reference)
                    drawRect(brush = dotShaderBrush)

                    // 3. Calm, silky Wii / Wii U architectural horizon ribbon (only 2 smooth Bezier paths!)
                    val p = wavePhase.value * (2.0 * PI)
                    val w = size.width
                    val h = size.height
                    val amp1 = h * 0.032f
                    val amp2 = h * 0.024f
                    val baseY1 = h * 0.78f
                    val baseY2 = h * 0.85f

                    val s1a = sin(p).toFloat() * amp1
                    val s1b = sin(p + 1.8).toFloat() * amp1
                    wavePath1.reset()
                    wavePath1.moveTo(0f, baseY1 + s1a)
                    wavePath1.cubicTo(
                        w * 0.33f, baseY1 - s1b * 1.15f,
                        w * 0.66f, baseY1 + s1b * 1.15f,
                        w, baseY1 + s1a
                    )
                    wavePath1.lineTo(w, h)
                    wavePath1.lineTo(0f, h)
                    wavePath1.close()
                    drawPath(path = wavePath1, color = bandColor1)

                    val s2a = sin(p + 2.4).toFloat() * amp2
                    val s2b = sin(p + 4.2).toFloat() * amp2
                    wavePath2.reset()
                    wavePath2.moveTo(0f, baseY2 + s2a)
                    wavePath2.cubicTo(
                        w * 0.35f, baseY2 + s2b * 1.2f,
                        w * 0.70f, baseY2 - s2b * 1.1f,
                        w, baseY2 + s2a
                    )
                    wavePath2.lineTo(w, h)
                    wavePath2.lineTo(0f, h)
                    wavePath2.close()
                    drawPath(path = wavePath2, color = bandColor2)
                }
            }
    )
}

/**
 * Clean matte ceramic panel with crisp 1dp border — zero heavy Skia shadow tessellation lag.
 */
@Composable
fun ConsoleGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 14.dp,
    elevated: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(cornerRadius)
    val bgColor = if (elevated) palette.glassCardElevated else palette.glassCard

    Column(
        modifier = modifier
            .clip(shape)
            .background(bgColor)
            .border(width = 1.dp, color = palette.glassBorder, shape = shape)
            .padding(contentPadding),
        content = content
    )
}

@Composable
fun ConsolePrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accentStart: Color = UNativeCyan,
    accentEnd: Color = UNativeCyan,
    leadingIcon: (@Composable () -> Unit)? = null
) {
    val shape = RoundedCornerShape(10.dp)
    val fill = if (enabled) accentStart else Color.Gray.copy(alpha = 0.45f)

    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 40.dp)
            .consoleFocusable(
                cornerRadius = 10.dp,
                scaleOnFocus = 1.022f,
                enabled = enabled,
                onClick = onClick
            )
            .background(fill, shape)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            if (leadingIcon != null) {
                leadingIcon()
                if (text.isNotEmpty()) Spacer(Modifier.width(7.dp))
            }
            if (text.isNotEmpty()) {
                Text(
                    text = text,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun ConsoleSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    leadingIcon: (@Composable () -> Unit)? = null
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(10.dp)
    val bg = if (selected) {
        palette.accentPrimary.copy(alpha = if (palette.isDark) 0.22f else 0.12f)
    } else {
        palette.pillBackground
    }
    val contentColor = if (selected) palette.accentPrimary else palette.textPrimary

    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 38.dp)
            .consoleFocusable(
                cornerRadius = 10.dp,
                scaleOnFocus = 1.022f,
                enabled = enabled,
                isSelected = selected,
                onClick = onClick
            )
            .background(bg, shape)
            .border(
                width = 1.dp,
                color = if (selected) palette.accentPrimary.copy(alpha = 0.72f) else palette.glassBorder,
                shape = shape
            )
            .padding(horizontal = if (text.isEmpty()) 10.dp else 13.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            if (leadingIcon != null) {
                leadingIcon()
                if (text.isNotEmpty()) Spacer(Modifier.width(6.dp))
            }
            if (text.isNotEmpty()) {
                Text(
                    text = text,
                    color = contentColor,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun ConsoleStatusPill(
    text: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(6.dp)
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(accentColor.copy(alpha = 0.11f))
            .border(1.dp, accentColor.copy(alpha = 0.28f), shape)
            .padding(horizontal = 7.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = accentColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}
