package com.anthonyla.paperize.presentation.screens.wallpaper_view

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.core.net.toUri
import coil3.compose.AsyncImage
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.drop

private val MaxFrameHeight = 240.dp
private const val OUTSIDE_FRAME_ALPHA = 0.6f

@Composable
internal fun WallpaperFrame(
    wallpaperUri: String,
    wallpaperName: String,
    imageAspectRatio: Float,
    screenAspectRatio: Float,
    horizontalBias: Float,
    onHorizontalBiasChange: (Float) -> Unit
) {
    // Right-to-left would count the scroll from the right edge
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val height = min(MaxFrameHeight, maxWidth / screenAspectRatio)
            val frameWidth = height * screenAspectRatio
            val imageWidth = height * imageAspectRatio
            val margin = (maxWidth - frameWidth) / 2
            val overflow = with(LocalDensity.current) { (imageWidth - frameWidth).toPx() }
            val scroll = remember(overflow) { ScrollState((overflow * horizontalBias).roundToInt()) }
            val onChange by rememberUpdatedState(onHorizontalBiasChange)
            LaunchedEffect(scroll) {
                // Only a drag reports, so an untouched framing stays exact
                snapshotFlow { scroll.value }.drop(1).collect { onChange(it.toFloat() / scroll.maxValue) }
            }

            AsyncImage(
                model = wallpaperUri.toUri(),
                contentDescription = wallpaperName,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .horizontalScroll(scroll)
                    .padding(horizontal = margin)
                    .size(imageWidth, height)
            )
            val outside = Modifier
                .size(margin, height)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = OUTSIDE_FRAME_ALPHA))
            Box(modifier = Modifier.align(AbsoluteAlignment.CenterLeft).then(outside))
            Box(modifier = Modifier.align(AbsoluteAlignment.CenterRight).then(outside))
        }
    }
}
