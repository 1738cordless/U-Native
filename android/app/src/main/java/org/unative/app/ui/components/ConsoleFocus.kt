package org.unative.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeAzure
import org.unative.app.ui.theme.UNativeCyan
import org.unative.app.ui.theme.UNativeCyanGlow

/**
 * Console-grade focusable modifier with tactile spring lift + Wii U-inspired glowing cyan ring.
 * Works uniformly with touch, D-Pad, Left Stick, and physical controller A/Enter confirmation.
 */
fun Modifier.consoleFocusable(
    cornerRadius: Dp = 18.dp,
    scaleOnFocus: Float = 1.035f,
    enabled: Boolean = true,
    isSelected: Boolean = false,
    onFocused: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null
): Modifier = composed {
    val palette = LocalUNativeColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isFocused) scaleOnFocus else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "consoleFocusScale"
    )

    val pulseAlpha = if (isFocused) {
        val infinite = rememberInfiniteTransition(label = "focusPulse")
        val anim by infinite.animateFloat(
            initialValue = 0.55f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "focusPulseAlpha"
        )
        anim
    } else 0f

    val shape = RoundedCornerShape(cornerRadius)

    this
        .scale(scale)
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
        .drawBehind {
            val cr = CornerRadius(cornerRadius.toPx(), cornerRadius.toPx())
            if (isFocused) {
                val glowPad = 5.dp.toPx()
                drawRoundRect(
                    color = palette.focusRingOuterGlow.copy(alpha = 0.48f * pulseAlpha),
                    topLeft = Offset(-glowPad, -glowPad),
                    size = Size(size.width + glowPad * 2f, size.height + glowPad * 2f),
                    cornerRadius = CornerRadius(cr.x + glowPad, cr.y + glowPad)
                )
                drawRoundRect(
                    color = palette.focusRingPrimary.copy(alpha = 0.95f),
                    topLeft = Offset(-1.5.dp.toPx(), -1.5.dp.toPx()),
                    size = Size(size.width + 3.dp.toPx(), size.height + 3.dp.toPx()),
                    cornerRadius = CornerRadius(cr.x + 1.5.dp.toPx(), cr.y + 1.5.dp.toPx()),
                    style = Stroke(width = 2.8.dp.toPx())
                )
            } else if (isSelected) {
                drawRoundRect(
                    color = palette.focusRingPrimary.copy(alpha = 0.65f),
                    topLeft = Offset(-1.dp.toPx(), -1.dp.toPx()),
                    size = Size(size.width + 2.dp.toPx(), size.height + 2.dp.toPx()),
                    cornerRadius = CornerRadius(cr.x + 1.dp.toPx(), cr.y + 1.dp.toPx()),
                    style = Stroke(width = 2.dp.toPx())
                )
            }
        }
        .clip(shape)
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
 * Procedural Wii / Wii U-inspired "Horizon Ceramic Glass" backdrop.
 * Subtle geometric dot texture, soft ambient glass shapes, and a luminous horizon curve.
 * 100% original clean-room Compose Canvas artwork — zero copyrighted assets.
 */
@Composable
fun HorizonBackdrop(modifier: Modifier = Modifier) {
    val palette = LocalUNativeColors.current
    Canvas(modifier = modifier.fillMaxSize()) {
        // Base smooth vertical atmosphere gradient
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(palette.backdropTop, palette.backdropBottom)
            )
        )

        // Subtle soft ambient geometric light spheres (clean depth like classic console home menus)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(palette.backdropOrbColor, Color.Transparent),
                center = Offset(size.width * 0.16f, size.height * 0.22f),
                radius = size.minDimension * 0.45f
            ),
            radius = size.minDimension * 0.45f,
            center = Offset(size.width * 0.16f, size.height * 0.22f)
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(palette.backdropOrbColor.copy(alpha = palette.backdropOrbColor.alpha * 0.85f), Color.Transparent),
                center = Offset(size.width * 0.86f, size.height * 0.72f),
                radius = size.minDimension * 0.52f
            ),
            radius = size.minDimension * 0.52f,
            center = Offset(size.width * 0.86f, size.height * 0.72f)
        )

        // Subtle architectural dot grid texture (inspired by modern console launchers)
        val step = 28.dp.toPx()
        val dotRadius = 1.35.dp.toPx()
        var y = step * 0.5f
        while (y < size.height) {
            var x = step * 0.5f
            while (x < size.width) {
                drawCircle(
                    color = palette.backdropDotColor,
                    radius = dotRadius,
                    center = Offset(x, y)
                )
                x += step
            }
            y += step
        }

        // Signature luminous Horizon curve along the bottom edge
        val horizonY = size.height * 0.935f
        drawOval(
            brush = Brush.radialGradient(
                colors = listOf(palette.horizonGlow.copy(alpha = 0.24f), Color.Transparent),
                center = Offset(size.width * 0.5f, horizonY + 14.dp.toPx()),
                radius = size.width * 0.55f
            ),
            topLeft = Offset(-size.width * 0.1f, horizonY - 26.dp.toPx()),
            size = Size(size.width * 1.2f, 90.dp.toPx())
        )
        drawArc(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color.Transparent,
                    palette.horizonGlow.copy(alpha = 0.55f),
                    palette.focusRingPrimary.copy(alpha = 0.85f),
                    palette.horizonGlow.copy(alpha = 0.55f),
                    Color.Transparent
                )
            ),
            startAngle = 192f,
            sweepAngle = 156f,
            useCenter = false,
            topLeft = Offset(-size.width * 0.22f, horizonY),
            size = Size(size.width * 1.44f, size.height * 0.36f),
            style = Stroke(width = 2.dp.toPx())
        )
    }
}

/**
 * Tactile sculpted ceramic-glass card with soft shadow, frosted surface, and top specular bevel.
 */
@Composable
fun ConsoleGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 22.dp,
    elevated: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(18.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(cornerRadius)
    val bgColor = if (elevated) palette.glassCardElevated else palette.glassCard
    val topBevel = Brush.verticalGradient(
        colors = listOf(
            palette.glassHighlightTop.copy(alpha = if (palette.isDark) 0.14f else 0.9f),
            palette.glassBorder
        )
    )

    Column(
        modifier = modifier
            .shadow(
                elevation = if (palette.isDark) 10.dp else 8.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = if (palette.isDark) 0.45f else 0.12f),
                spotColor = UNativeCyan.copy(alpha = if (palette.isDark) 0.16f else 0.10f)
            )
            .clip(shape)
            .background(bgColor)
            .border(width = 1.2.dp, brush = topBevel, shape = shape)
            .padding(contentPadding),
        content = content
    )
}

/**
 * Primary glossy console button with gradient depth, specular rim, and controller focus halo.
 */
@Composable
fun ConsolePrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accentStart: Color = UNativeCyanGlow,
    accentEnd: Color = UNativeAzure,
    leadingIcon: (@Composable () -> Unit)? = null
) {
    val shape = RoundedCornerShape(16.dp)
    val gradient = if (enabled) {
        Brush.verticalGradient(listOf(accentStart, accentEnd))
    } else {
        Brush.verticalGradient(listOf(Color.Gray.copy(alpha = 0.4f), Color.Gray.copy(alpha = 0.5f)))
    }

    Row(
        modifier = modifier
            .consoleFocusable(
                cornerRadius = 16.dp,
                scaleOnFocus = 1.04f,
                enabled = enabled,
                onClick = onClick
            )
            .background(gradient, shape)
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.55f), Color.Transparent)
                ),
                shape = shape
            )
            .padding(horizontal = 18.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            if (leadingIcon != null) {
                leadingIcon()
                Spacer(Modifier.width(7.dp))
            }
            Text(
                text = text,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 13.5.sp
            )
        }
    }
}

/**
 * Secondary frosted glass pill button with controller focus halo.
 */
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
    val shape = RoundedCornerShape(15.dp)
    val bg = if (selected) {
        palette.accentPrimary.copy(alpha = if (palette.isDark) 0.24f else 0.16f)
    } else {
        palette.pillBackground
    }
    val contentColor = if (selected) palette.accentPrimary else palette.textPrimary

    Row(
        modifier = modifier
            .consoleFocusable(
                cornerRadius = 15.dp,
                scaleOnFocus = 1.04f,
                enabled = enabled,
                isSelected = selected,
                onClick = onClick
            )
            .background(bg, shape)
            .border(
                width = 1.dp,
                color = if (selected) palette.accentPrimary.copy(alpha = 0.7f) else palette.glassBorder,
                shape = shape
            )
            .padding(horizontal = 14.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            if (leadingIcon != null) {
                leadingIcon()
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = text,
                color = contentColor,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                fontSize = 13.sp
            )
        }
    }
}

/**
 * Small frosted badge/pill used for status tags, playtime, updates, and DLC indicators.
 */
@Composable
fun ConsoleStatusPill(
    text: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(999.dp)
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(accentColor.copy(alpha = 0.15f))
            .border(1.dp, accentColor.copy(alpha = 0.45f), shape)
            .padding(horizontal = 9.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = accentColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
    }
}
