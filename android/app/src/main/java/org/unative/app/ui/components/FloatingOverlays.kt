package org.unative.app.ui.components

import android.app.Activity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeAccentGreen
import org.unative.app.ui.theme.UNativeAmber
import org.unative.app.ui.theme.UNativeCoral

/**
 * Signature floating console overlay sheet rendered inside the main Activity window.
 *
 * - Keeps the Home Library visible around the softly dimmed edges (never rips away spatial context).
 * - Pops in with a crisp spring scale + subtle vertical lift + fade animation.
 * - Because it lives inside the main Activity window (not a separate Android Dialog Window),
 *   controller B / Back / Stick / Hat events ALWAYS work reliably and never get stuck.
 */
@Composable
fun BoxScope.FloatingConsoleSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    maxWidth: Dp = 760.dp,
    maxHeightFraction: Float = 0.88f,
    fillHeight: Boolean = true,
    dismissOnScrimTap: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalUNativeColors.current
    val sheetShape = RoundedCornerShape(18.dp)

    // Smooth dimmed scrim behind the floating sheet
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(170)),
        exit = fadeOut(tween(130)),
        modifier = Modifier.fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = if (palette.isDark) 0.58f else 0.34f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { if (dismissOnScrimTap) onDismiss() }
                )
        )
    }

    // Pop-in floating ceramic sheet
    AnimatedVisibility(
        visible = visible,
        enter = scaleIn(
            initialScale = 0.93f,
            animationSpec = spring(
                dampingRatio = 0.84f,
                stiffness = Spring.StiffnessMedium
            )
        ) + slideInVertically(
            initialOffsetY = { it / 28 },
            animationSpec = spring(
                dampingRatio = 0.86f,
                stiffness = Spring.StiffnessMedium
            )
        ) + fadeIn(tween(160)),
        exit = scaleOut(
            targetScale = 0.96f,
            animationSpec = tween(120)
        ) + fadeOut(tween(110)),
        modifier = Modifier
            .align(Alignment.Center)
            .displayCutoutPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp)
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 320.dp, max = maxWidth)
                .fillMaxWidth()
                .then(
                    if (fillHeight) Modifier.fillMaxHeight(maxHeightFraction)
                    else Modifier.wrapContentHeight()
                )
                .clip(sheetShape)
                .background(palette.glassCardElevated)
                .border(1.dp, palette.glassBorder, sheetShape)
                // Absorb background clicks so tapping inside the sheet never dismisses it
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                ),
            content = content
        )
    }
}

/**
 * Clean architectural floating sheet header with title, optional trailing controls, and close (x) button.
 */
@Composable
fun FloatingSheetHeader(
    title: String,
    subtitle: String? = null,
    onClose: () -> Unit,
    trailingContent: (@Composable RowScope.() -> Unit)? = null
) {
    val palette = LocalUNativeColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                text = title,
                fontSize = 16.5.sp,
                fontWeight = FontWeight.Bold,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 11.5.sp,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (trailingContent != null) {
                trailingContent()
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .consoleFocusable(
                        cornerRadius = 10.dp,
                        scaleOnFocus = 1.04f,
                        onClick = onClose
                    )
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.glassCardSubtle)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close",
                    tint = palette.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/**
 * True floating top notification toast that slides in cleanly, fades away automatically,
 * and NEVER shifts or pushes the Library grid or top bar layout.
 */
@Composable
fun BoxScope.FloatingToastNotification(
    message: String?,
    tick: Int,
    onDismiss: () -> Unit
) {
    val palette = LocalUNativeColors.current
    var shownMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(message, tick) {
        if (!message.isNullOrBlank()) {
            shownMessage = message
            delay(3200L)
            onDismiss()
        }
    }

    val isVisible = !message.isNullOrBlank()
    val text = message ?: shownMessage.orEmpty()
    val dotColor = remember(text, palette.accentPrimary) {
        val lower = text.lowercase()
        when {
            lower.contains("failed") || lower.contains("could not") || lower.contains("error") -> UNativeCoral
            lower.contains("no .wua") || lower.contains("warning") -> UNativeAmber
            lower.contains("ready") || lower.contains("built") || lower.contains("installed") ||
                lower.contains("cleared") || lower.contains("synced") || lower.contains("set to") -> UNativeAccentGreen
            else -> palette.accentPrimary
        }
    }

    AnimatedVisibility(
        visible = isVisible,
        enter = slideInVertically(
            initialOffsetY = { -it - 24 },
            animationSpec = spring(
                dampingRatio = 0.85f,
                stiffness = Spring.StiffnessMediumLow
            )
        ) + fadeIn(tween(180)),
        exit = slideOutVertically(
            targetOffsetY = { -it - 20 },
            animationSpec = tween(190)
        ) + fadeOut(tween(170)),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .displayCutoutPadding()
            .padding(top = 10.dp, start = 24.dp, end = 24.dp)
    ) {
        val shape = RoundedCornerShape(999.dp)
        Row(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .clip(shape)
                .background(palette.glassCardElevated.copy(alpha = 0.97f))
                .border(1.dp, palette.glassBorder, shape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
                .padding(horizontal = 15.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = text,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Pure pitch-black OLED screen-off curtain during active builds.
 * Zero text, zero icons, zero pixels lit — any single tap or any button press wakes immediately.
 */
@Composable
fun BoxScope.OledBuildSleepCurtain(
    visible: Boolean,
    onWake: () -> Unit
) {
    val context = LocalContext.current

    DisposableEffect(visible) {
        val activity = context as? Activity
        val window = activity?.window
        val prevBrightness = window?.attributes?.screenBrightness ?: -1f
        if (visible && window != null) {
            val lp = window.attributes
            lp.screenBrightness = 0.01f
            window.attributes = lp
        }
        onDispose {
            if (visible && window != null) {
                val lp = window.attributes
                lp.screenBrightness = prevBrightness
                window.attributes = lp
            }
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(220)),
        exit = fadeOut(tween(150)),
        modifier = Modifier.fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { onWake() })
                }
        )
    }
}

/**
 * Clean floating crash prompt shown ONLY when an AOT build crashes or fails.
 */
@Composable
fun BuildCrashPromptContent(
    gameTitle: String,
    errorMessage: String,
    selectedButtonIndex: Int = 1,
    onShareLog: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalUNativeColors.current

    Column(modifier = Modifier.fillMaxWidth()) {
        FloatingSheetHeader(
            title = "Build Failed",
            subtitle = gameTitle,
            onClose = onDismiss
        )
        HorizontalDivider(color = palette.divider)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = UNativeCoral,
                    modifier = Modifier.size(20.dp).padding(top = 1.dp)
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "The build for $gameTitle stopped unexpectedly.",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    if (errorMessage.isNotBlank()) {
                        Text(
                            text = errorMessage,
                            fontSize = 12.sp,
                            color = palette.textSecondary,
                            lineHeight = 17.sp,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Text(
                text = "Would you like to share the diagnostic log to help investigate this issue?",
                fontSize = 12.sp,
                color = palette.textSecondary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ConsoleSecondaryButton(
                    text = "Dismiss",
                    externalFocused = selectedButtonIndex == 0,
                    onClick = onDismiss
                )
                Spacer(Modifier.width(10.dp))
                ConsolePrimaryButton(
                    text = "Share Log",
                    externalFocused = selectedButtonIndex == 1,
                    onClick = onShareLog,
                    leadingIcon = { Icon(Icons.Rounded.Share, null, Modifier.size(16.dp)) }
                )
            }
        }
    }
}
