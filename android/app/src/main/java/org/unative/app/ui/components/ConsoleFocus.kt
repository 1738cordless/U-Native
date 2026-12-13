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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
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
 * Single root-driven breathing phase (0f..1f) read strictly inside drawWithContent.
 * Zero per-tile recomposition cost on handhelds — locked 60/120fps breathing cyan cursor.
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
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "cursorBreathPhase"
    )
    CompositionLocalProvider(LocalCursorBreath provides breath, content = content)
}

/**
 * Shared GPU draw helper that renders a clean, unmistakable breathing cyan outline ON TOP
 * of any focused tile, top-bar icon, button, or row — impossible to clip or paint over.
 */
fun ContentDrawScope.drawBreathingCyanOutline(
    cornerRadiusPx: Float,
    primaryColor: Color,
    breath: Float,
    strong: Boolean = true
) {
    val cr = CornerRadius(cornerRadiusPx, cornerRadiusPx)
    val outerSpread = (3.4f + breath * 2.8f).dp.toPx()
    val strokeColor = lerp(primaryColor, UNativeCyanGlow, breath * 0.65f)
    val outerAlpha = if (strong) 0.22f + breath * 0.20f else 0.14f + breath * 0.12f

    // Soft outer breathing cyan halo
    drawRoundRect(
        color = primaryColor.copy(alpha = outerAlpha),
        topLeft = Offset(-outerSpread, -outerSpread),
        size = Size(size.width + outerSpread * 2f, size.height + outerSpread * 2f),
        cornerRadius = CornerRadius(cr.x + outerSpread, cr.y + outerSpread),
        style = Stroke(width = (3.6f + breath * 1.4f).dp.toPx())
    )
    // Crisp primary breathing cyan outline around the perimeter
    drawRoundRect(
        color = strokeColor.copy(alpha = 0.90f + breath * 0.10f),
        topLeft = Offset(-0.6.dp.toPx(), -0.6.dp.toPx()),
        size = Size(size.width + 1.2.dp.toPx(), size.height + 1.2.dp.toPx()),
        cornerRadius = CornerRadius(cr.x + 0.6.dp.toPx(), cr.y + 0.6.dp.toPx()),
        style = Stroke(width = 3.2.dp.toPx())
    )
}

/**
 * Explicit deterministic breathing cursor modifier (used by the Library Home grid & top bar
 * where navigation state is managed deterministically with zero Android focus-search flakiness).
 */
fun Modifier.explicitBreathingCursor(
    active: Boolean,
    cornerRadius: Dp = 15.dp,
    scaleWhenActive: Float = 1.04f,
    subtleSelectedOutline: Boolean = false
): Modifier = composed {
    val palette = LocalUNativeColors.current
    val breathState = LocalCursorBreath.current
    val scale by animateFloatAsState(
        targetValue = if (active) scaleWhenActive else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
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
                    color = palette.focusRingPrimary.copy(alpha = 0.45f),
                    topLeft = Offset.Zero,
                    size = size,
                    cornerRadius = cr,
                    style = Stroke(width = 2.dp.toPx())
                )
            }
        }
}

/**
 * Standard Compose-focusable console modifier (used in Settings, Builds, Setup, and Dialogs).
 * Draws the breathing cyan outline ON TOP of content so it is never hidden or clipped.
 */
fun Modifier.consoleFocusable(
    cornerRadius: Dp = 14.dp,
    scaleOnFocus: Float = 1.028f,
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
    val showBreathing = isFocused || (breatheWhenSelected && isSelected)

    val scale by animateFloatAsState(
        targetValue = if (isFocused) scaleOnFocus else if (breatheWhenSelected && isSelected) 1.015f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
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
            if (showBreathing) {
                drawBreathingCyanOutline(
                    cornerRadiusPx = cornerRadius.toPx(),
                    primaryColor = palette.focusRingPrimary,
                    breath = breathState.value,
                    strong = isFocused
                )
            } else if (isSelected) {
                val cr = CornerRadius(cornerRadius.toPx(), cornerRadius.toPx())
                drawRoundRect(
                    color = palette.focusRingPrimary.copy(alpha = 0.65f),
                    topLeft = Offset.Zero,
                    size = size,
                    cornerRadius = cr,
                    style = Stroke(width = 2.dp.toPx())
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
 * Main-reference-faithful soft circular polka-dot ceramic backdrop with a calm, slow drift.
 * Single GPU Canvas draw — feather-light for Android handhelds.
 */
@Composable
fun HorizonBackdrop(modifier: Modifier = Modifier) {
    val palette = LocalUNativeColors.current
    val infinite = rememberInfiniteTransition(label = "softDots")
    val drift = infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 28_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "softDotDrift"
    )

    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(palette.backdropTop, palette.backdropBottom)
            )
        )

        // Signature soft circular dot pattern modeled directly on main reference
        val spacing = 22.dp.toPx()
        val radius = 5.2.dp.toPx()
        val d = drift.value
        val dx = d * spacing
        val dy = d * spacing * 0.5f

        var y = -spacing + dy
        while (y < size.height + spacing) {
            var x = -spacing + dx
            while (x < size.width + spacing) {
                drawCircle(
                    color = palette.backdropDotColor,
                    radius = radius,
                    center = Offset(x, y)
                )
                x += spacing
            }
            y += spacing
        }
    }
}

/**
 * Clean matte ceramic card with crisp 1dp border and soft shadow.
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
