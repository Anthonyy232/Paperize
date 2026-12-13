package com.anthonyla.paperize.presentation.screens.library

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.anthonyla.paperize.R
import com.anthonyla.paperize.domain.model.AlbumSummary
import com.anthonyla.paperize.presentation.common.ImportProgress
import com.anthonyla.paperize.presentation.common.components.AddAlbumDialog
import com.anthonyla.paperize.presentation.common.components.EmptyCollection
import com.anthonyla.paperize.presentation.common.components.ImportProgressDialog
import com.anthonyla.paperize.presentation.common.theme.AppGrid
import com.anthonyla.paperize.presentation.common.theme.AppSpacing
import com.anthonyla.paperize.presentation.screens.library.components.AlbumItem
import kotlinx.coroutines.launch

@Composable
fun LibraryScreen(
    albums: List<AlbumSummary>,
    importProgress: ImportProgress,
    onNavigateToAlbum: (String) -> Unit,
    onCreateAlbum: suspend (String) -> Int?,
    onAddSubfolderAlbums: (String) -> Unit,
    onCancelImport: () -> Unit
) {
    var showAddAlbumDialog by rememberSaveable { mutableStateOf(false) }
    var albumNameError by rememberSaveable { mutableStateOf<Int?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        uri?.let { onAddSubfolderAlbums(it.toString()) }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        floatingActionButton = {
            FloatingActionButton(onClick = { showAddAlbumDialog = true }) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.add_album))
            }
        }
    ) { paddingValues ->
        if (albums.isEmpty()) {
            EmptyCollection(
                title = stringResource(R.string.no_albums_found),
                hint = stringResource(R.string.create_first_album_hint),
                modifier = Modifier.padding(paddingValues)
            )
        } else {
            LazyVerticalGrid(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                columns = GridCells.Adaptive(AppGrid.itemMinSize),
                contentPadding = PaddingValues(AppSpacing.medium),
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.medium),
                verticalArrangement = Arrangement.spacedBy(AppSpacing.medium)
            ) {
                items(albums, key = { album -> album.id }) { album ->
                    AlbumItem(
                        album = album,
                        onClick = { onNavigateToAlbum(album.id) }
                    )
                }
            }
        }
    }

    ImportProgressDialog(progress = importProgress, onCancel = onCancelImport)

    if (showAddAlbumDialog) {
        val dismiss = {
            showAddAlbumDialog = false
            albumNameError = null
        }
        AddAlbumDialog(
            onDismiss = dismiss,
            onConfirm = { name ->
                isSaving = true
                albumNameError = null
                scope.launch {
                    try {
                        albumNameError = onCreateAlbum(name)
                        if (albumNameError == null) showAddAlbumDialog = false
                    } finally {
                        isSaving = false
                    }
                }
            },
            onAddSubfolders = {
                dismiss()
                folderPickerLauncher.launch(null)
            },
            errorMessage = albumNameError?.let { stringResource(it) },
            isSaving = isSaving
        )
    }
}
