package org.unative.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeCyan
import org.unative.app.ui.theme.UNativeCyanGlow

/**
 * Single shared breathing phase (0f..1f) driven once at the root and read ONLY in the GPU draw phase.
 * Gives a silky 60/120fps breathing cyan cursor outline with zero per-tile recomposition cost on handhelds.
 */
val LocalCursorBreath = staticCompositionLocalOf<State<Float>> {
    mutableFloatStateOf(0.5f)
}

@Composable
fun ProvideCursorBreath(content: @Composable () -> Unit) {
    val infinite = rememberInfiniteTransition(label = "sharedCursorBreath")
    val breath = infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1550, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "cursorBreathPhase"
    )
    CompositionLocalProvider(LocalCursorBreath provides breath, content = content)
}

/**
 * Handheld-optimized console focus modifier with a clean breathing cyan outline
 * and GPU-accelerated spring lift (`graphicsLayer`). Zero layout thrashing on focus changes.
 */
fun Modifier.consoleFocusable(
    cornerRadius: Dp = 14.dp,
    scaleOnFocus: Float = 1.03f,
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
    val showBreathingCursor = isFocused || (breatheWhenSelected && isSelected)

    val scale by animateFloatAsState(
        targetValue = if (isFocused) scaleOnFocus else if (breatheWhenSelected && isSelected) 1.018f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "consoleFocusScale"
    )

    val shape = RoundedCornerShape(cornerRadius)

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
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
        .drawBehind {
            val cr = CornerRadius(cornerRadius.toPx(), cornerRadius.toPx())
            if (showBreathingCursor) {
                // Read shared breath phase strictly inside drawBehind (zero recomposition!)
                val b = breathState.value
                val outerSpread = (3.5f + b * 2.8f).dp.toPx()
                val midSpread = (1.6f + b * 1.1f).dp.toPx()
                val strokeColor = lerp(palette.focusRingPrimary, UNativeCyanGlow, b * 0.65f)
                val outerAlpha = if (isFocused) 0.20f + b * 0.18f else 0.14f + b * 0.12f

                // Soft outer breathing cyan aura (Reference Image 2 style)
                drawRoundRect(
                    color = palette.focusRingPrimary.copy(alpha = outerAlpha),
                    topLeft = Offset(-outerSpread, -outerSpread),
                    size = Size(size.width + outerSpread * 2f, size.height + outerSpread * 2f),
                    cornerRadius = CornerRadius(cr.x + outerSpread, cr.y + outerSpread)
                )
                // Secondary tight soft bloom
                drawRoundRect(
                    color = strokeColor.copy(alpha = 0.34f + b * 0.18f),
                    topLeft = Offset(-midSpread, -midSpread),
                    size = Size(size.width + midSpread * 2f, size.height + midSpread * 2f),
                    cornerRadius = CornerRadius(cr.x + midSpread, cr.y + midSpread),
                    style = Stroke(width = 2.dp.toPx())
                )
                // Crisp breathing cyan inner ring
                drawRoundRect(
                    color = strokeColor.copy(alpha = 0.85f + b * 0.15f),
                    topLeft = Offset(-1.2.dp.toPx(), -1.2.dp.toPx()),
                    size = Size(size.width + 2.4.dp.toPx(), size.height + 2.4.dp.toPx()),
                    cornerRadius = CornerRadius(cr.x + 1.2.dp.toPx(), cr.y + 1.2.dp.toPx()),
                    style = Stroke(width = 2.6.dp.toPx())
                )
            } else if (isSelected) {
                drawRoundRect(
                    color = palette.focusRingPrimary.copy(alpha = 0.78f),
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
 * Calm, handheld-optimized slow-drifting dot backdrop.
 * Single GPU canvas pass with zero blur shaders or heavy allocations.
 */
@Composable
fun HorizonBackdrop(modifier: Modifier = Modifier) {
    val palette = LocalUNativeColors.current
    val infinite = rememberInfiniteTransition(label = "chillDots")
    val drift = infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 24_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "dotDrift"
    )

    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(palette.backdropTop, palette.backdropBottom)
            )
        )

        val step = 28.dp.toPx()
        val dotRadius = 1.25.dp.toPx()
        val d = drift.value
        val offsetX = d * step
        val offsetY = d * step * 0.5f

        var y = -step + offsetY
        while (y < size.height + step) {
            var x = -step + offsetX
            while (x < size.width + step) {
                drawCircle(
                    color = palette.backdropDotColor,
                    radius = dotRadius,
                    center = Offset(x, y)
                )
                x += step
            }
            y += step
        }
    }
}

/**
 * Clean matte ceramic surface card with subtle elevation and 1dp hairline border.
 */
@Composable
fun ConsoleGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 18.dp,
    elevated: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(18.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalUNativeColors.current
    val shape = RoundedCornerShape(cornerRadius)
    val bgColor = if (elevated) palette.glassCardElevated else palette.glassCard

    Column(
        modifier = modifier
            .shadow(
                elevation = if (palette.isDark) 4.dp else 5.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = if (palette.isDark) 0.35f else 0.08f),
                spotColor = Color.Black.copy(alpha = if (palette.isDark) 0.35f else 0.08f)
            )
            .clip(shape)
            .background(bgColor)
            .border(width = 1.dp, color = palette.glassBorder, shape = shape)
            .padding(contentPadding),
        content = content
    )
}

/**
 * Crisp solid primary action button with guaranteed minimum height.
 */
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
    val shape = RoundedCornerShape(12.dp)
    val fill = if (enabled) accentStart else Color.Gray.copy(alpha = 0.45f)

    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 42.dp)
            .consoleFocusable(
                cornerRadius = 12.dp,
                scaleOnFocus = 1.03f,
                enabled = enabled,
                onClick = onClick
            )
            .background(fill, shape)
            .padding(horizontal = 18.dp, vertical = 10.dp),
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
 * Clean secondary surface button with matching height and hairline border.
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
    val shape = RoundedCornerShape(12.dp)
    val bg = if (selected) {
        palette.accentPrimary.copy(alpha = if (palette.isDark) 0.22f else 0.12f)
    } else {
        palette.pillBackground
    }
    val contentColor = if (selected) palette.accentPrimary else palette.textPrimary

    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 40.dp)
            .consoleFocusable(
                cornerRadius = 12.dp,
                scaleOnFocus = 1.03f,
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
 * Compact status pill for build readiness, updates, DLC, or version tags.
 */
@Composable
fun ConsoleStatusPill(
    text: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(8.dp)
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(accentColor.copy(alpha = 0.13f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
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
