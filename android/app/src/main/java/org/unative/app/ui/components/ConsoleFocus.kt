package org.unative.app.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.lerp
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
 * - Single razor-sharp 3.2dp stroke whose cyan-to-aqua wave glides seamlessly around the perimeter.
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
    val cBright = if (strong) Color(0xFF66F4FF) else Color(0xFF42E2F5)

    val fluidBrush = Brush.linearGradient(
        colors = listOf(cDeep, cMid, cBright, cMid, cDeep),
        start = Offset(cx - dx, cy - dy),
        end = Offset(cx + dx, cy + dy)
    )

    val strokeWidth = if (strong) 3.2.dp.toPx() else 2.6.dp.toPx()
    val inset = strokeWidth * 0.5f - 1.0.dp.toPx()
    val cr = CornerRadius((cornerRadiusPx - inset).coerceAtLeast(2f), (cornerRadiusPx - inset).coerceAtLeast(2f))

    drawRoundRect(
        brush = fluidBrush,
        topLeft = Offset(inset, inset),
        size = Size(size.width - inset * 2f, size.height - inset * 2f),
        cornerRadius = cr,
        style = Stroke(width = strokeWidth)
    )
}

/**
 * Explicit deterministic fluid Switch-style cursor modifier (used by Library grid, Top Bar, Setup, Game Menu, Drawer).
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
 * Standard Compose-focusable console modifier (used in Settings, Builds, and Dialogs).
 */
fun Modifier.consoleFocusable(
    cornerRadius: Dp = 13.dp,
    scaleOnFocus: Float = 1.018f,
    enabled: Boolean = true,
    isSelected: Boolean = false,
    breatheWhenSelected: Boolean = false,
    externalFocused: Boolean = false,
    onFocused: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null
): Modifier = composed {
    val palette = LocalUNativeColors.current
    val breathState = LocalCursorBreath.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val effectiveFocused = isFocused || externalFocused
    val showFluidCursor = effectiveFocused || (breatheWhenSelected && isSelected)

    val scale by animateFloatAsState(
        targetValue = if (effectiveFocused) scaleOnFocus else 1f,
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
                    strong = effectiveFocused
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
 * Studio-lit Wii / Wii U porcelain-ceramic canvas backdrop (locked 60/120fps, zero lag):
 * 1. Crisp porcelain/obsidian studio gradient + soft daylight corner wash.
 * 2. Pre-baked GPU BitmapShader micro-dot pattern (1 textured quad draw call).
 * 3. Two serene, silky Wii / Wii U architectural horizon ribbons with crisp hairline crest highlights.
 */
@Composable
fun HorizonBackdrop(modifier: Modifier = Modifier) {
    val palette = LocalUNativeColors.current
    val density = LocalDensity.current

    val dotShaderBrush = remember(palette.isDark, palette.backdropDotColor, density.density) {
        val tilePx = with(density) { 20.dp.toPx() }.roundToInt().coerceAtLeast(16)
        val dotRadiusPx = with(density) { 4.2.dp.toPx() }
        val bmp = Bitmap.createBitmap(tilePx, tilePx, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.backdropDotColor.toArgb()
            style = Paint.Style.FILL
        }
        canvas.drawCircle(tilePx * 0.5f, tilePx * 0.5f, dotRadiusPx, paint)
        ShaderBrush(BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT))
    }

    val infinite = rememberInfiniteTransition(label = "wiiuHorizonStudio")
    val wavePhase = infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 18_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "horizonStudioPhase"
    )

    val waveFill1 = remember { Path() }
    val waveCrest1 = remember { Path() }
    val waveFill2 = remember { Path() }
    val waveCrest2 = remember { Path() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val baseBrush = Brush.verticalGradient(
                    colors = listOf(palette.backdropTop, palette.backdropBottom)
                )
                val topLightWash = Brush.radialGradient(
                    colors = if (palette.isDark) {
                        listOf(Color(0x1E18AEE8), Color.Transparent)
                    } else {
                        listOf(Color(0x1C00A8EE), Color.Transparent)
                    },
                    center = Offset(size.width * 0.14f, size.height * 0.06f),
                    radius = size.maxDimension * 0.55f
                )
                val bandBrush1 = Brush.verticalGradient(
                    colors = if (palette.isDark) {
                        listOf(Color(0x1820B4F0), Color(0x060E1826))
                    } else {
                        listOf(Color(0x16009EE4), Color(0x05D8ECF9))
                    },
                    startY = size.height * 0.68f,
                    endY = size.height
                )
                val bandBrush2 = Brush.verticalGradient(
                    colors = if (palette.isDark) {
                        listOf(Color(0x1242D4FF), Color(0x040B121D))
                    } else {
                        listOf(Color(0x1450C8F5), Color(0x05EBF5FC))
                    },
                    startY = size.height * 0.76f,
                    endY = size.height
                )
                val crestColor1 = if (palette.isDark) Color(0x2834C8FF) else Color(0x3000A8EB)
                val crestColor2 = if (palette.isDark) Color(0x2068E2FF) else Color(0x38FFFFFF)
                val crestStroke = Stroke(width = 1.25.dp.toPx())

                onDrawBehind {
                    drawRect(brush = baseBrush)
                    drawRect(brush = dotShaderBrush)
                    drawRect(brush = topLightWash)

                    val p = wavePhase.value * (2.0 * PI)
                    val w = size.width
                    val h = size.height
                    val amp1 = h * 0.030f
                    val amp2 = h * 0.022f
                    val y1 = h * 0.76f
                    val y2 = h * 0.84f

                    val s1a = sin(p).toFloat() * amp1
                    val s1b = sin(p + 1.9).toFloat() * amp1
                    waveCrest1.reset()
                    waveCrest1.moveTo(0f, y1 + s1a)
                    waveCrest1.cubicTo(
                        w * 0.32f, y1 - s1b * 1.15f,
                        w * 0.68f, y1 + s1b * 1.15f,
                        w, y1 + s1a
                    )
                    waveFill1.reset()
                    waveFill1.addPath(waveCrest1)
                    waveFill1.lineTo(w, h)
                    waveFill1.lineTo(0f, h)
                    waveFill1.close()
                    drawPath(path = waveFill1, brush = bandBrush1)
                    drawPath(path = waveCrest1, color = crestColor1, style = crestStroke)

                    val s2a = sin(p + 2.5).toFloat() * amp2
                    val s2b = sin(p + 4.3).toFloat() * amp2
                    waveCrest2.reset()
                    waveCrest2.moveTo(0f, y2 + s2a)
                    waveCrest2.cubicTo(
                        w * 0.36f, y2 + s2b * 1.2f,
                        w * 0.70f, y2 - s2b * 1.1f,
                        w, y2 + s2a
                    )
                    waveFill2.reset()
                    waveFill2.addPath(waveCrest2)
                    waveFill2.lineTo(w, h)
                    waveFill2.lineTo(0f, h)
                    waveFill2.close()
                    drawPath(path = waveFill2, brush = bandBrush2)
                    drawPath(path = waveCrest2, color = crestColor2, style = crestStroke)
                }
            }
    )
}

/**
 * Tactile matte ceramic console panel with crisp hairline bevel and subtle top sheen.
 */
@Composable
fun ConsoleGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 16.dp,
    elevated: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(cornerRadius)
    val bgTop = if (elevated) palette.glassCardElevated else palette.glassCard
    val bgBottom = if (palette.isDark) {
        lerp(bgTop, Color.Black, 0.08f)
    } else {
        lerp(bgTop, Color(0xFFEAF0F7), 0.22f)
    }

    Column(
        modifier = modifier
            .clip(shape)
            .background(Brush.verticalGradient(listOf(bgTop, bgBottom)))
            .border(width = 1.dp, color = palette.glassBorder, shape = shape)
            .padding(contentPadding),
        content = content
    )
}

/**
 * Tactile Wii / Wii U-inspired primary console button with subtle physical tonal depth & upper bevel.
 */
@Composable
fun ConsolePrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    externalFocused: Boolean = false,
    accentStart: Color = UNativeCyan,
    accentEnd: Color = UNativeCyan,
    leadingIcon: (@Composable () -> Unit)? = null
) {
    val shape = RoundedCornerShape(13.dp)
    val topTone = if (enabled) lerp(accentStart, Color.White, 0.14f) else Color.Gray.copy(alpha = 0.45f)
    val bottomTone = if (enabled) lerp(accentEnd, Color.Black, 0.14f) else Color.Gray.copy(alpha = 0.45f)

    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 42.dp)
            .consoleFocusable(
                cornerRadius = 13.dp,
                scaleOnFocus = 1.024f,
                enabled = enabled,
                externalFocused = externalFocused,
                onClick = onClick
            )
            .clip(shape)
            .background(Brush.verticalGradient(listOf(topTone, bottomTone)))
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.30f), Color.Black.copy(alpha = 0.16f))
                ),
                shape = shape
            )
            .padding(horizontal = 17.dp, vertical = 9.dp),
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

/**
 * Tactile porcelain/obsidian secondary console button with crisp physical depth.
 */
@Composable
fun ConsoleSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    externalFocused: Boolean = false,
    leadingIcon: (@Composable () -> Unit)? = null
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(12.dp)
    val bgBrush = if (selected) {
        Brush.verticalGradient(
            listOf(
                palette.accentPrimary.copy(alpha = if (palette.isDark) 0.28f else 0.16f),
                palette.accentPrimary.copy(alpha = if (palette.isDark) 0.18f else 0.09f)
            )
        )
    } else {
        Brush.verticalGradient(
            listOf(
                palette.glassCardElevated,
                if (palette.isDark) lerp(palette.glassCard, Color.Black, 0.12f)
                else lerp(palette.glassCard, Color(0xFFE6ECF4), 0.35f)
            )
        )
    }
    val contentColor = if (selected) palette.accentPrimary else palette.textPrimary

    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 39.dp)
            .consoleFocusable(
                cornerRadius = 12.dp,
                scaleOnFocus = 1.022f,
                enabled = enabled,
                isSelected = selected,
                externalFocused = externalFocused,
                onClick = onClick
            )
            .clip(shape)
            .background(bgBrush)
            .border(
                width = 1.dp,
                color = if (selected) palette.accentPrimary.copy(alpha = 0.75f) else palette.glassBorder,
                shape = shape
            )
            .padding(horizontal = if (text.isEmpty()) 11.dp else 14.dp, vertical = 8.dp),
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

/**
 * Bespoke smooth console toggle switch (never steals Compose focus, crisp spring thumb).
 */
@Composable
fun ConsoleToggleSwitch(
    checked: Boolean,
    modifier: Modifier = Modifier
) {
    val palette = LocalUNativeColors.current
    val trackColor by animateColorAsState(
        targetValue = if (checked) palette.accentPrimary else palette.glassBorder,
        animationSpec = tween(160),
        label = "consoleToggleTrack"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 20.dp else 2.dp,
        animationSpec = spring(dampingRatio = 0.80f, stiffness = Spring.StiffnessMedium),
        label = "consoleToggleThumb"
    )

    Box(
        modifier = modifier
            .width(42.dp)
            .height(24.dp)
            .clip(CircleShape)
            .background(trackColor)
            .border(
                width = 1.dp,
                color = if (checked) palette.accentPrimary else palette.glassHighlightTop.copy(alpha = 0.35f),
                shape = CircleShape
            ),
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

@Composable
fun ConsoleStatusPill(
    text: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(7.dp)
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(accentColor.copy(alpha = 0.12f))
            .border(1.dp, accentColor.copy(alpha = 0.30f), shape)
            .padding(horizontal = 8.dp, vertical = 2.5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = accentColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}
