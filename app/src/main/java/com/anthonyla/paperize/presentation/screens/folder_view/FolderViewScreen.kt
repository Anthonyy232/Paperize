package com.anthonyla.paperize.presentation.screens.folder_view

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import com.anthonyla.paperize.R
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.presentation.common.components.BackTopAppBar
import com.anthonyla.paperize.presentation.common.components.EmptyCollection
import com.anthonyla.paperize.presentation.common.components.SnackbarMessageEffect
import com.anthonyla.paperize.presentation.common.components.SortBottomSheet
import com.anthonyla.paperize.presentation.common.components.WallpaperGrid
import com.anthonyla.paperize.presentation.common.components.isEmpty
import com.anthonyla.paperize.presentation.common.components.wallpaperItems
import com.anthonyla.paperize.presentation.common.displayName
import com.anthonyla.paperize.presentation.common.theme.AppSpacing

private const val REMOVED_HEADER_KEY = "removed"

@Composable
fun FolderViewScreen(
    onNavigateBack: () -> Unit,
    onNavigateToWallpaperView: (Wallpaper) -> Unit,
    onOpenAlbum: (() -> Unit)? = null,
    viewModel: FolderViewViewModel = hiltViewModel(),
) {
    val folder by viewModel.folder.collectAsStateWithLifecycle()
    val wallpapers = viewModel.wallpapers.collectAsLazyPagingItems()
    val removedWallpapers = viewModel.removedWallpapers.collectAsLazyPagingItems()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    SnackbarMessageEffect(message, snackbarHostState, viewModel::dismissMessage)

    var showSortSheet by rememberSaveable { mutableStateOf(false) }
    val sortOption by viewModel.sortOption.collectAsStateWithLifecycle()

    val loading =
        wallpapers.loadState.refresh is LoadState.Loading || removedWallpapers.loadState.refresh is LoadState.Loading

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            BackTopAppBar(title = folder?.displayName ?: "", onNavigateBack = onNavigateBack) {
                if (onOpenAlbum != null) {
                    IconButton(onClick = onOpenAlbum) {
                        Icon(
                            Icons.Default.Folder,
                            contentDescription = stringResource(R.string.currently_selected_album),
                        )
                    }
                }
                IconButton(
                    onClick = {
                        wallpapers.retry()
                        removedWallpapers.retry()
                        viewModel.refresh()
                    },
                    enabled = !isRefreshing,
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.refresh_folder))
                }
                IconButton(onClick = { showSortSheet = true }) {
                    Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = stringResource(R.string.sort))
                }
            }
        },
    ) { paddingValues ->
        Box(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
            if (folder != null && wallpapers.isEmpty && removedWallpapers.isEmpty) {
                EmptyCollection(
                    title = stringResource(R.string.folder_empty_title),
                    hint = stringResource(R.string.folder_empty_hint),
                )
            } else {
                WallpaperGrid {
                    wallpaperItems(wallpapers, onNavigateToWallpaperView)
                    if (removedWallpapers.itemCount > 0) {
                        item(key = REMOVED_HEADER_KEY, span = { GridItemSpan(maxLineSpan) }) {
                            Column(modifier = Modifier.padding(top = AppSpacing.large)) {
                                Text(
                                    stringResource(R.string.removed_wallpapers),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    stringResource(R.string.removed_wallpapers_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    wallpaperItems(removedWallpapers, viewModel::restore, removed = true)
                }
            }
            if (isRefreshing || loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }

    if (showSortSheet) {
        SortBottomSheet(
            selectedOption = sortOption,
            onSortSelected = { viewModel.sortOption.value = it },
            onDismiss = { showSortSheet = false },
        )
    }
}
