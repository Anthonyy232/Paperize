package com.anthonyla.paperize.presentation.screens.wallpaper.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.model.WallpaperFrame
import com.anthonyla.paperize.domain.model.frame
import com.anthonyla.paperize.presentation.common.alignment
import com.anthonyla.paperize.presentation.common.components.rememberThumbnailRequest
import com.anthonyla.paperize.presentation.common.contentScale
import com.anthonyla.paperize.presentation.common.displayFileName
import com.anthonyla.paperize.presentation.common.theme.AppSpacing
import kotlin.math.max
import kotlin.math.min

private val PreviewHeight = 240.dp
private const val PREVIEW_THUMBNAIL_WIDTH = 600
private const val PREVIEW_THUMBNAIL_HEIGHT = 1200

@Composable
fun CurrentWallpaperPreview(
    homeWallpaper: Wallpaper?,
    lockWallpaper: Wallpaper?,
    liveWallpaper: Wallpaper?,
    settings: ScheduleSettings,
    animate: Boolean,
    onView: (Wallpaper) -> Unit,
    onRemove: (Wallpaper) -> Unit,
) {
    if (homeWallpaper == null && lockWallpaper == null && liveWallpaper == null) return
    val fill = settings.scalingType == ScalingType.FILL
    val windowSize = LocalWindowInfo.current.containerSize

    val screenAspectRatio =
        remember(windowSize) {
            min(windowSize.width, windowSize.height).toFloat() / max(windowSize.width, windowSize.height)
        }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Column(modifier = Modifier.padding(AppSpacing.large)) {
            Text(
                text = stringResource(R.string.current_wallpapers),
                style = MaterialTheme.typography.titleSmall,
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = AppSpacing.medium),
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.large, Alignment.CenterHorizontally),
            ) {
                if (liveWallpaper != null) {
                    WallpaperPreviewBox(
                        wallpaperUri = liveWallpaper.uri,
                        frame =
                            if (settings.liveScalingType == ScalingType.FILL) liveWallpaper.frame else WallpaperFrame(),
                        aspectRatio = screenAspectRatio,
                        label = stringResource(R.string.mode_live_wallpaper),
                        contentDescription = liveWallpaper.displayFileName,
                        removeDescription = stringResource(R.string.remove_selected_title, 1),
                        onView = { onView(liveWallpaper) },
                        onRemove = { onRemove(liveWallpaper) },
                        animate = animate,
                    )
                }
                if (lockWallpaper != null) {
                    WallpaperPreviewBox(
                        wallpaperUri = lockWallpaper.uri,
                        frame = if (fill) lockWallpaper.frame else WallpaperFrame(),
                        aspectRatio = screenAspectRatio,
                        label = stringResource(R.string.lock),
                        contentDescription = stringResource(R.string.content_desc_current_lock_wallpaper),
                        removeDescription = stringResource(R.string.content_desc_remove_lock_wallpaper),
                        onView = { onView(lockWallpaper) },
                        onRemove = { onRemove(lockWallpaper) },
                        animate = animate,
                    )
                }
                if (homeWallpaper != null) {
                    WallpaperPreviewBox(
                        wallpaperUri = homeWallpaper.uri,
                        frame = if (fill && !settings.scrollsHome) homeWallpaper.frame else WallpaperFrame(),
                        aspectRatio = screenAspectRatio,
                        label = stringResource(R.string.home),
                        contentDescription = stringResource(R.string.content_desc_current_home_wallpaper),
                        removeDescription = stringResource(R.string.content_desc_remove_home_wallpaper),
                        onView = { onView(homeWallpaper) },
                        onRemove = { onRemove(homeWallpaper) },
                        animate = animate,
                    )
                }
            }
        }
    }
}

@Composable
private fun WallpaperPreviewBox(
    wallpaperUri: String,
    frame: WallpaperFrame,
    aspectRatio: Float,
    label: String,
    contentDescription: String,
    removeDescription: String,
    onView: () -> Unit,
    onRemove: () -> Unit,
    animate: Boolean,
) {

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(AppSpacing.small),
    ) {
        Box(
            modifier =
                Modifier.height(PreviewHeight)
                    .aspectRatio(aspectRatio)
                    .border(width = 3.dp, color = Color.Black, shape = MaterialTheme.shapes.medium)
                    .clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
        ) {
            AsyncImage(
                model =
                    rememberThumbnailRequest(wallpaperUri, PREVIEW_THUMBNAIL_WIDTH, PREVIEW_THUMBNAIL_HEIGHT, animate),
                contentDescription = contentDescription,
                contentScale = frame.contentScale,
                alignment = frame.alignment,
                modifier = Modifier.matchParentSize().clickable(onClick = onView),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = label, style = MaterialTheme.typography.labelLarge)
            IconButton(onClick = onRemove) {
                Icon(Icons.Default.Delete, contentDescription = removeDescription)
            }
        }
    }
}
