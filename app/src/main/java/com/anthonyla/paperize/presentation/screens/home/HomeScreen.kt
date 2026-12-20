package com.anthonyla.paperize.presentation.screens.home

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anthonyla.paperize.R
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.presentation.common.components.SnackbarMessageEffect
import com.anthonyla.paperize.presentation.common.startFirstAvailable
import com.anthonyla.paperize.presentation.common.theme.AppSpacing
import com.anthonyla.paperize.presentation.screens.album_view.components.ImportProgressDialog
import com.anthonyla.paperize.presentation.screens.library.LibraryScreen
import com.anthonyla.paperize.presentation.screens.wallpaper.WallpaperScreen
import com.anthonyla.paperize.service.livewallpaper.PaperizeLiveWallpaperService
import kotlinx.coroutines.launch

private class HomeTab(
    @StringRes val title: Int,
    val icon: ImageVector,
    val selectedIcon: ImageVector
)

private val homeTabs = listOf(
    HomeTab(R.string.wallpaper, Icons.Outlined.Image, Icons.Filled.Image),
    HomeTab(R.string.library, Icons.Outlined.PhotoLibrary, Icons.Filled.PhotoLibrary)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    animate: Boolean,
    onNavigateToSettings: () -> Unit,
    onNavigateToAlbum: (String, String?) -> Unit,
    onNavigateToWallpaperView: (Wallpaper) -> Unit,
    viewModel: HomeViewModel = hiltViewModel()
) {
    val albums by viewModel.albums.collectAsStateWithLifecycle()
    val scheduleSettings by viewModel.scheduleSettings.collectAsStateWithLifecycle()
    val wallpaperMode by viewModel.wallpaperMode.collectAsStateWithLifecycle()
    val showLiveWallpaperPrompt by viewModel.showLiveWallpaperPrompt.collectAsStateWithLifecycle()
    val currentHomeWallpaper by viewModel.currentHomeWallpaper.collectAsStateWithLifecycle()
    val currentLockWallpaper by viewModel.currentLockWallpaper.collectAsStateWithLifecycle()
    val removedWallpaper by viewModel.removedWallpaper.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    SnackbarMessageEffect(message, snackbarHostState, viewModel::dismissMessage)
    val removedText = stringResource(R.string.wallpaper_removed)
    val undoText = stringResource(R.string.undo)
    LaunchedEffect(removedWallpaper) {
        val wallpaper = removedWallpaper ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(removedText, undoText, duration = SnackbarDuration.Long)
        if (result == SnackbarResult.ActionPerformed) viewModel.restoreWallpaper(wallpaper)
        else viewModel.dismissRemovedWallpaper()
    }
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current

    val pagerState = rememberPagerState { homeTabs.size }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    IconButton(onClick = onNavigateToSettings) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = stringResource(R.string.settings_screen)
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        Column(modifier = Modifier.padding(paddingValues).consumeWindowInsets(paddingValues)) {
            PrimaryTabRow(
                selectedTabIndex = pagerState.currentPage
            ) {
                homeTabs.forEachIndexed { index, tab ->
                    val selected = index == pagerState.currentPage
                    val title = stringResource(tab.title)
                    Tab(
                        selected = selected,
                        onClick = {
                            coroutineScope.launch {
                                pagerState.animateScrollToPage(index)
                            }
                        },
                        text = { Text(text = title) },
                        icon = {
                            Icon(
                                imageVector = if (selected) tab.selectedIcon else tab.icon,
                                contentDescription = title
                            )
                        }
                    )
                }
            }
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1
            ) { index ->
                when (index) {
                    0 -> {
                        val mode = wallpaperMode
                        if (mode == null) {
                            Box(modifier = Modifier.fillMaxSize())
                        } else {
                            WallpaperScreen(
                                albums = albums,
                                scheduleSettings = scheduleSettings,
                                animate = animate,
                                wallpaperMode = mode,
                                onToggleChanger = viewModel::setChangerEnabled,
                                onSelectAlbum = viewModel::selectAlbum,
                                onUpdateScheduleSettings = viewModel::updateScheduleSettings,
                                onChangeWallpaperNow = viewModel::changeWallpaperNow,
                                homeWallpaper = currentHomeWallpaper,
                                lockWallpaper = currentLockWallpaper,
                                onNavigateToWallpaperView = onNavigateToWallpaperView,
                                onRemoveWallpaper = viewModel::removeCurrentWallpaper
                            )
                        }
                    }
                    else -> LibraryScreen(
                        albums = albums,
                        onNavigateToAlbum = { albumId ->
                            coroutineScope.launch {
                                onNavigateToAlbum(albumId, viewModel.singleFolderId(albumId))
                            }
                        },
                        onAddSubfolders = viewModel::previewSubfolders,
                        onCreateAlbum = viewModel::createAlbum
                    )
                }
            }
        }
    }

    val subfolders by viewModel.subfolders.collectAsStateWithLifecycle()
    if (subfolders.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = viewModel::dismissSubfolders,
            title = { Text(stringResource(R.string.add_album)) },
            text = {
                LazyColumn {
                    items(subfolders, key = { it.uri }) { child ->
                        Text(child.name, modifier = Modifier.padding(vertical = AppSpacing.small))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::addSubfolders) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissSubfolders) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    val importProgress by viewModel.importProgress.collectAsStateWithLifecycle()
    ImportProgressDialog(progress = importProgress, onCancel = viewModel::cancelImport)

    if (showLiveWallpaperPrompt) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissLiveWallpaperPrompt() },
            title = {
                Text(
                    text = stringResource(R.string.select_live_wallpaper),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column {
                    Text(
                        text = stringResource(R.string.select_live_wallpaper_instruction),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = stringResource(R.string.open_wallpaper_picker_instruction_newline),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.dismissLiveWallpaperPrompt()
                        openLiveWallpaperPicker(context)
                    }
                ) {
                    Text(stringResource(R.string.open_wallpaper_picker))
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissLiveWallpaperPrompt() }) {
                    Text(stringResource(R.string.later))
                }
            }
        )
    }
}

private fun openLiveWallpaperPicker(context: Context) {
    context.startFirstAvailable(
        Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(
            WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
            ComponentName(context, PaperizeLiveWallpaperService::class.java)
        ),
        Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER),
        Intent(Settings.ACTION_SETTINGS)
    )
}
