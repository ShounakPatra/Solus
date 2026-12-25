package com.shounak.localmeshai.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.shounak.localmeshai.BuildConfig
import com.shounak.localmeshai.ui.viewmodels.MainViewModel
import com.shounak.localmeshai.utils.AppUpdateManager
import com.shounak.localmeshai.utils.LiquidGlassButton
import com.shounak.localmeshai.utils.glassEffect
import dev.chrisbanes.haze.HazeState

/**
 * Full-featured Aurora Glass update menu displaying GitHub release notes with full Markdown/HTML,
 * clickable links, shields.io badges, and HTTPS image previews over a blurred backdrop.
 */
@Composable
fun UpdateAvailableDialog(
    updateInfo: AppUpdateManager.UpdateInfo,
    downloadStatus: MainViewModel.UpdateDownloadStatus,
    hazeState: HazeState,
    onDownloadAndInstall: () -> Unit,
    onCancelDownload: () -> Unit,
    onLater: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val dialogShape = RoundedCornerShape(28.dp)
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val maxDialogHeight = (screenHeight - 48.dp).coerceAtLeast(360.dp)
    val isDownloading = downloadStatus is MainViewModel.UpdateDownloadStatus.Downloading
    val canInstallInApp = BuildConfig.ALLOW_IN_APP_APK_INSTALL && !updateInfo.downloadUrl.isNullOrBlank()

    SolusDialog(
        onDismissRequest = onLater,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        dimAmount = 0.48f,
        blurBehindRadiusPx = 56
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = maxDialogHeight)
                .clip(dialogShape)
                .glassEffect(
                    hazeState = hazeState,
                    shape = dialogShape,
                    blurRadius = 28.dp,
                    tintColor = colors.surfaceContainerHigh.copy(alpha = 0.80f),
                    borderAlpha = 0.48f
                )
        ) {
            // Subtle Aurora sheen across the top of the glass sheet.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                colors.primary.copy(alpha = 0.16f),
                                Color.Transparent
                            )
                        )
                    )
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = colors.primary.copy(alpha = 0.18f),
                        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.45f)),
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                AppIcons.RocketLaunch,
                                contentDescription = null,
                                tint = colors.primary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Update Available",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = colors.primary.copy(alpha = 0.16f),
                                border = BorderStroke(0.8.dp, colors.primary.copy(alpha = 0.40f))
                            ) {
                                Text(
                                    text = "v${BuildConfig.VERSION_NAME} → v${updateInfo.latestVersion}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.primary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    LiquidGlassButton(
                        onClick = onLater,
                        hazeState = hazeState,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.size(36.dp),
                        tintColor = colors.surfaceContainerHighest.copy(alpha = 0.30f),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Icon(
                            AppIcons.Close,
                            contentDescription = "Close",
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))

                // Scrollable Markdown release notes body
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(min = 120.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.Black.copy(alpha = 0.14f))
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    ReleaseNotesMarkdownView(
                        rawMarkdown = updateInfo.releaseNotes.ifBlank { "No release notes provided." },
                        hazeState = hazeState
                    )
                }

                // Live download / install progress feedback
                when (downloadStatus) {
                    is MainViewModel.UpdateDownloadStatus.Downloading -> {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Downloading update…",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.primary
                                )
                                Text(
                                    text = "${(downloadStatus.progress * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = colors.primary
                                )
                            }
                            LinearProgressIndicator(
                                progress = { downloadStatus.progress.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                                color = colors.primary,
                                trackColor = colors.primary.copy(alpha = 0.18f)
                            )
                        }
                    }
                    MainViewModel.UpdateDownloadStatus.Installing -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = colors.primary)
                            Text(
                                text = "Opening Android installer…",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.primary
                            )
                        }
                    }
                    is MainViewModel.UpdateDownloadStatus.Error -> {
                        Text(
                            text = downloadStatus.message,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.error
                        )
                    }
                    else -> {}
                }

                // Footer Actions
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LiquidGlassButton(
                        onClick = {
                            when {
                                isDownloading -> onCancelDownload()
                                canInstallInApp -> onDownloadAndInstall()
                                else -> openReleaseNotesUrl(context, updateInfo.downloadUrl ?: updateInfo.htmlUrl)
                            }
                        },
                        hazeState = hazeState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp),
                        shape = RoundedCornerShape(14.dp),
                        tintColor = if (isDownloading) colors.error.copy(alpha = 0.24f) else colors.primary.copy(alpha = 0.30f),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            if (isDownloading) AppIcons.Close else AppIcons.Download,
                            contentDescription = null,
                            tint = if (isDownloading) colors.error else colors.primary,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = when {
                                isDownloading -> "Cancel Download"
                                canInstallInApp -> "Download & Install"
                                else -> "Download APK"
                            },
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = if (isDownloading) colors.error else colors.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LiquidGlassButton(
                            onClick = { openReleaseNotesUrl(context, updateInfo.htmlUrl) },
                            hazeState = hazeState,
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp),
                            shape = RoundedCornerShape(12.dp),
                            tintColor = colors.surfaceContainerHighest.copy(alpha = 0.28f),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(AppIcons.Link, contentDescription = null, tint = colors.onSurface, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "GitHub Release",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        LiquidGlassButton(
                            onClick = onLater,
                            hazeState = hazeState,
                            modifier = Modifier
                                .weight(0.75f)
                                .height(42.dp),
                            shape = RoundedCornerShape(12.dp),
                            tintColor = colors.surfaceContainerHighest.copy(alpha = 0.20f),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = "Later",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
