package com.anthonyla.paperize.presentation.common.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import com.anthonyla.paperize.R
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.presentation.common.displayFileName
import com.anthonyla.paperize.presentation.common.theme.AppGrid
import com.anthonyla.paperize.presentation.common.theme.AppSpacing

private const val WALLPAPER_ASPECT_RATIO = 9f / 16f
private const val PLACEMENT_DURATION_MS = 800
private const val REMOVED_ALPHA = 0.5f

@Composable
fun WallpaperGrid(modifier: Modifier = Modifier, content: LazyGridScope.() -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(AppGrid.itemMinSize),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(AppSpacing.small),
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.gridSpacing),
        verticalArrangement = Arrangement.spacedBy(AppSpacing.gridSpacing),
        content = content,
    )
}

val LazyPagingItems<Wallpaper>.isEmpty: Boolean
    get() = itemCount == 0 && loadState.refresh is LoadState.NotLoading

fun LazyGridScope.wallpaperItems(
    photos: LazyPagingItems<Wallpaper>,
    onClick: (Wallpaper) -> Unit,
    removed: Boolean = false,
    selected: Set<String> = emptySet(),
    isSelectionMode: Boolean = false,
    onLongClick: ((String) -> Unit)? = null,
) {
    if (photos.loadState.hasError) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Text(stringResource(R.string.folder_refresh_failed))
                TextButton(onClick = photos::retry) { Text(stringResource(R.string.refresh_folder)) }
            }
        }
    }
    val prefix = if (removed) "removed" else "wallpaper"
    items(
        count = photos.itemCount,
        key = { index -> photos.peek(index)?.let { "$prefix-${it.id}" } ?: "pending-$prefix-$index" },
    ) { index ->
        val photo = photos[index]
        val item = Modifier.wallpaperGridItem(this)
        if (photo == null) {
            Box(item)
        } else {
            WallpaperItem(
                wallpaperUri = photo.uri,
                wallpaperName = photo.displayFileName,
                onClick = { onClick(photo) },
                isSelected = photo.id in selected,
                isSelectionMode = isSelectionMode,
                onLongClick = onLongClick?.let { toggle -> { toggle(photo.id) } },
                modifier = if (removed) item.alpha(REMOVED_ALPHA) else item,
            )
        }
    }
}

fun Modifier.wallpaperGridItem(scope: LazyGridItemScope): Modifier =
    with(scope) {
        fillMaxWidth()
            .aspectRatio(WALLPAPER_ASPECT_RATIO)
            .animateItem(
                placementSpec =
                    tween(
                        durationMillis = PLACEMENT_DURATION_MS,
                        easing = FastOutSlowInEasing,
                    )
            )
    }
