package com.anthonyla.paperize.presentation.common.components

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import coil3.compose.AsyncImage
import com.anthonyla.paperize.presentation.common.theme.AppThumbnails

@Composable
fun WallpaperItem(
    wallpaperUri: String,
    wallpaperName: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isSelected: Boolean = false,
    isSelectionMode: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    SelectableGridCard(
        isSelected = isSelected,
        isSelectionMode = isSelectionMode,
        onClick = onClick,
        onLongClick = onLongClick,
        modifier =
            modifier.semantics {
                contentDescription = wallpaperName
                role = Role.Button
            },
    ) {
        AsyncImage(
            model = rememberThumbnailRequest(wallpaperUri, AppThumbnails.GRID_WIDTH, AppThumbnails.GRID_HEIGHT),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
            alpha = if (isSelected) 0.7f else 1f,
        )
    }
}
