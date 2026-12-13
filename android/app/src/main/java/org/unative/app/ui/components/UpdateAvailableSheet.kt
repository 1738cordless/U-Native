package org.unative.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.unative.app.ui.state.AppUpdateChecker
import org.unative.app.ui.state.AppUpdateDownloadState
import org.unative.app.ui.state.AppUpdateInfo
import org.unative.app.ui.theme.LocalUNativeColors
import org.unative.app.ui.theme.UNativeAccentGreen
import org.unative.app.ui.theme.UNativeCoral
import org.unative.app.ui.theme.UNativeCyan

private data class ParsedReleaseLine(
    val text: String,
    val isHeading: Boolean,
    val isBullet: Boolean
)

private fun parseReleaseNotes(raw: String): List<ParsedReleaseLine> {
    if (raw.isBlank()) return emptyList()
    val out = mutableListOf<ParsedReleaseLine>()
    raw.lineSequence().forEach { line ->
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return@forEach
        // Skip the top "# U Native v..." title and "## Download" footer since we show them natively
        if (trimmed.startsWith("# ")) return@forEach
        if (trimmed.equals("## Download", ignoreCase = true)) return@forEach
        if (trimmed.startsWith("Install ") && trimmed.contains(".apk")) return@forEach

        when {
            trimmed.startsWith("## ") || trimmed.startsWith("### ") -> {
                val clean = trimmed.trimStart('#').trim().replace("**", "")
                if (clean.isNotBlank()) out.add(ParsedReleaseLine(clean, isHeading = true, isBullet = false))
            }
            trimmed.startsWith("* ") || trimmed.startsWith("- ") -> {
                val clean = trimmed.drop(2).trim()
                    .replace("**", "")
                    .replace("`", "")
                if (clean.isNotBlank()) out.add(ParsedReleaseLine(clean, isHeading = false, isBullet = true))
            }
            else -> {
                val clean = trimmed.replace("**", "").replace("`", "")
                if (clean.isNotBlank()) out.add(ParsedReleaseLine(clean, isHeading = false, isBullet = false))
            }
        }
    }
    return out
}

/**
 * Polished Wii/Wii U porcelain & Horizon-themed floating Update Available sheet.
 * Supports full controller navigation (focusedButtonIndex: 0 = Later, 1 = Download/Install).
 */
@Composable
fun UpdateAvailableSheetContent(
    update: AppUpdateInfo,
    currentVersion: String,
    downloadState: AppUpdateDownloadState,
    focusedButtonIndex: Int,
    onDismiss: () -> Unit,
    onDownloadAndInstall: () -> Unit,
    onOpenInBrowser: () -> Unit
) {
    val palette = LocalUNativeColors.current
    val parsedNotes = remember(update.releaseNotes) { parseReleaseNotes(update.releaseNotes) }
    val scrollState = rememberScrollState()
    val animatedProgress by animateFloatAsState(
        targetValue = downloadState.progressFraction,
        animationSpec = tween(140),
        label = "updateDownloadProgress"
    )
    val isDownloaded = !downloadState.downloadedApkPath.isNullOrBlank() && !downloadState.isDownloading
    val hasDirectApk = !update.apkDownloadUrl.isNullOrBlank()
    val sizeLabel = remember(update.apkSizeBytes) { AppUpdateChecker.formatSizeMb(update.apkSizeBytes) }

    Column(modifier = Modifier.fillMaxWidth()) {
        FloatingSheetHeader(
            title = "Update Available",
            subtitle = "A new version of U Native is ready to install",
            onClose = onDismiss,
            trailingContent = {
                if (sizeLabel.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(palette.glassCardSubtle)
                            .border(1.dp, palette.glassBorder, RoundedCornerShape(999.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = sizeLabel,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textSecondary
                        )
                    }
                }
            }
        )

        HorizontalDivider(color = palette.divider)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Version Transition Hero Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                UNativeCyan.copy(alpha = if (palette.isDark) 0.16f else 0.11f),
                                UNativeAccentGreen.copy(alpha = if (palette.isDark) 0.14f else 0.09f)
                            )
                        )
                    )
                    .border(
                        1.dp,
                        UNativeCyan.copy(alpha = if (palette.isDark) 0.36f else 0.28f),
                        RoundedCornerShape(14.dp)
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(UNativeCyan.copy(alpha = if (palette.isDark) 0.22f else 0.16f))
                            .border(1.dp, UNativeCyan.copy(alpha = 0.45f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isDownloaded) Icons.Rounded.CheckCircle else Icons.Rounded.SystemUpdateAlt,
                            contentDescription = null,
                            tint = if (isDownloaded) UNativeAccentGreen else UNativeCyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = update.releaseTitle,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "v$currentVersion",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = palette.textSecondary
                            )
                            Icon(
                                imageVector = Icons.Rounded.ArrowForward,
                                contentDescription = null,
                                tint = UNativeCyan,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = update.displayVersion,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (palette.isDark) UNativeAccentGreen else UNativeCyan
                            )
                        }
                    }
                }
            }

            // Scrollable What's New Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 84.dp, max = 210.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.glassCardSubtle)
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(14.dp))
                    .verticalScroll(scrollState)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (parsedNotes.isEmpty()) {
                    Text(
                        text = "Includes engine optimizations, compatibility improvements, and stability fixes.",
                        fontSize = 12.5.sp,
                        color = palette.textSecondary,
                        lineHeight = 18.sp
                    )
                } else {
                    parsedNotes.forEach { item ->
                        when {
                            item.isHeading -> {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = item.text,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.accentPrimary
                                )
                            }
                            item.isBullet -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .padding(top = 6.dp)
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(UNativeCyan)
                                    )
                                    Text(
                                        text = item.text,
                                        fontSize = 12.sp,
                                        color = palette.textPrimary,
                                        lineHeight = 17.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            else -> {
                                Text(
                                    text = item.text,
                                    fontSize = 12.sp,
                                    color = palette.textSecondary,
                                    lineHeight = 17.sp
                                )
                            }
                        }
                    }
                }
            }

            // Live Download Progress or Error
            AnimatedVisibility(visible = downloadState.isDownloading || isDownloaded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.glassCardSubtle)
                        .border(1.dp, palette.glassBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isDownloaded) {
                                "Ready to install ${update.apkFileName}"
                            } else {
                                "Downloading ${update.apkFileName}..."
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        val pct = if (isDownloaded) 100 else (animatedProgress * 100f).toInt().coerceIn(0, 100)
                        val dlMb = AppUpdateChecker.formatSizeMb(downloadState.downloadedBytes)
                        val totMb = AppUpdateChecker.formatSizeMb(downloadState.totalBytes)
                        Text(
                            text = if (isDownloaded) "100%" else if (totMb.isNotBlank()) "$dlMb / $totMb ($pct%)" else "$pct%",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isDownloaded) UNativeAccentGreen else UNativeCyan
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(palette.divider)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(if (isDownloaded) 1f else animatedProgress.coerceAtLeast(0.03f))
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(UNativeCyan, UNativeAccentGreen)
                                    )
                                )
                        )
                    }
                }
            }

            if (!downloadState.errorMessage.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(UNativeCoral.copy(alpha = 0.12f))
                        .border(1.dp, UNativeCoral.copy(alpha = 0.35f), RoundedCornerShape(11.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = UNativeCoral, modifier = Modifier.size(16.dp))
                    Text(
                        text = downloadState.errorMessage,
                        fontSize = 11.5.sp,
                        color = palette.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ConsoleSecondaryButton(
                    text = "Later",
                    onClick = onDismiss,
                    enabled = !downloadState.isDownloading,
                    modifier = Modifier
                        .weight(1f)
                        .explicitBreathingCursor(
                            active = focusedButtonIndex == 0,
                            cornerRadius = 10.dp,
                            scaleWhenActive = 1.02f
                        )
                )
                ConsolePrimaryButton(
                    text = when {
                        downloadState.isDownloading -> "Downloading..."
                        isDownloaded -> "Install Update"
                        hasDirectApk -> "Update Now"
                        else -> "Open Release"
                    },
                    onClick = {
                        if (hasDirectApk || isDownloaded) onDownloadAndInstall() else onOpenInBrowser()
                    },
                    enabled = !downloadState.isDownloading,
                    leadingIcon = {
                        Icon(
                            imageVector = when {
                                isDownloaded -> Icons.Rounded.InstallMobile
                                hasDirectApk -> Icons.Rounded.CloudDownload
                                else -> Icons.Rounded.OpenInNew
                            },
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    modifier = Modifier
                        .weight(1.45f)
                        .explicitBreathingCursor(
                            active = focusedButtonIndex == 1,
                            cornerRadius = 10.dp,
                            scaleWhenActive = 1.02f
                        )
                )
            }
        }
    }
}
