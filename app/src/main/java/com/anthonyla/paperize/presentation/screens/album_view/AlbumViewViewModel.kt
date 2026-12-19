package com.anthonyla.paperize.presentation.screens.album_view

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.SortOption
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.usecase.ImportWallpapersUseCase
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.presentation.common.launchBusy
import com.anthonyla.paperize.presentation.common.navigation.AlbumRoute
import com.anthonyla.paperize.presentation.common.sortedContents
import com.anthonyla.paperize.presentation.common.stateWhileSubscribed
import com.anthonyla.paperize.presentation.common.wallpaperPages
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class AlbumViewViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val albumRepository: AlbumRepository,
    private val importWallpapersUseCase: ImportWallpapersUseCase,
    private val coordinator: SettingsCoordinator
) : ViewModel() {

    private val albumId = savedStateHandle.toRoute<AlbumRoute>().albumId

    val sortOption = savedStateHandle.getMutableStateFlow("sortOption", SortOption.DATE_ADDED_DESC)
    private val contents = sortOption.sortedContents(viewModelScope) { albumRepository.albumContents(albumId, it) }
    val album = contents.map { it.album }.stateWhileSubscribed(viewModelScope, null)
    val wallpapers = contents.map { it.wallpapers }.wallpaperPages(viewModelScope)

    private val _selectedWallpapers = MutableStateFlow(Selection())
    val selectedWallpapers: StateFlow<Set<String>> = _selectedWallpapers.asStateFlow()

    private val _selectedFolders = MutableStateFlow(Selection())
    val selectedFolders: StateFlow<Set<String>> = _selectedFolders.asStateFlow()

    private val _importProgress = MutableStateFlow<ImportProgress>(ImportProgress.Idle)
    val importProgress: StateFlow<ImportProgress> = _importProgress.asStateFlow()

    private val _message = MutableStateFlow<Int?>(null)
    val message = _message.asStateFlow()
    private val _isDeleting = MutableStateFlow(false)
    val isDeleting = _isDeleting.asStateFlow()
    private val _albumDeleted = MutableStateFlow(false)
    val albumDeleted = _albumDeleted.asStateFlow()
    private var importJob: Job? = null
    private var selectAllJob: Job? = null

    fun dismissMessage() { _message.value = null }

    fun addWallpapers(uris: List<String>) {
        if (uris.isEmpty()) return
        import(ImportProgress.Saving(0, uris.size)) {
            importWallpapersUseCase.addImages(albumId, uris) { saved, total ->
                _importProgress.value = ImportProgress.Saving(saved, total)
            }
        }
    }

    fun addFolder(uri: String) {
        import(ImportProgress.Scanning(0)) {
            importWallpapersUseCase.addFolder(
                albumId, uri,
                onScanning = { _importProgress.value = ImportProgress.Scanning(it) },
                onSaving = { saved, total -> _importProgress.value = ImportProgress.Saving(saved, total) }
            )
        }
    }

    private fun import(initialProgress: ImportProgress, block: suspend () -> Boolean) {
        if (importJob?.isCompleted == false || _isDeleting.value) return
        _message.value = null
        _importProgress.value = initialProgress
        importJob = viewModelScope.launch {
            runCatchingCancellable { block() }
                .onSuccess { added -> if (!added) _message.value = R.string.import_already_added }
                .onFailure { e ->
                    Log.e(TAG, "Import failed", e)
                    _message.value = if (e is SecurityException) {
                        R.string.import_permission_error
                    } else {
                        R.string.import_failed
                    }
                }
        }.also { job ->
            job.invokeOnCompletion { _importProgress.value = ImportProgress.Idle }
        }
    }

    fun cancelImport() { importJob?.cancel() }

    fun deleteAlbum() {
        if (_isDeleting.value || importJob?.isCompleted == false) return
        _message.value = null
        launchBusy(_isDeleting) {
            runCatchingCancellable { coordinator.deleteAlbum(albumId) }
                .onSuccess { _albumDeleted.value = true }
                .onFailure { e ->
                    Log.e(TAG, "Error deleting album", e)
                    _message.value = R.string.delete_album_failed
                }
        }
    }

    fun toggleWallpaperSelection(wallpaperId: String) = toggle(_selectedWallpapers, wallpaperId)

    fun toggleFolderSelection(folderId: String) = toggle(_selectedFolders, folderId)

    private fun toggle(selection: MutableStateFlow<Selection>, id: String) {
        if (_isDeleting.value) return
        selectAllJob?.cancel()
        selection.update { it.toggle(id) }
    }

    fun selectAll() {
        if (_isDeleting.value || selectAllJob?.isActive == true) return
        val folders = album.value?.folders.orEmpty()
        selectAllJob = viewModelScope.launch {
            runCatchingCancellable { albumRepository.getDirectWallpaperIds(albumId) }
                .onSuccess { ids ->
                    _selectedWallpapers.value = Selection(ids)
                    _selectedFolders.value = Selection(folders.mapTo(mutableSetOf()) { it.id })
                }
                .onFailure { _message.value = R.string.folder_refresh_failed }
        }
    }

    fun clearSelection() {
        if (_isDeleting.value) return
        selectAllJob?.cancel()
        _selectedWallpapers.value = Selection()
        _selectedFolders.value = Selection()
    }

    fun deleteSelected() {
        if (_isDeleting.value || importJob?.isCompleted == false) return
        selectAllJob?.cancel()
        _message.value = null
        val wallpaperIds = _selectedWallpapers.value
        val folderIds = _selectedFolders.value
        if (wallpaperIds.isEmpty() && folderIds.isEmpty()) return
        launchBusy(_isDeleting) {
            if (wallpaperIds.isNotEmpty()) {
                runCatchingCancellable { albumRepository.removeWallpapersFromAlbum(albumId, wallpaperIds) }
                    .onSuccess { _selectedWallpapers.value = Selection() }
                    .onFailure { _message.value = R.string.delete_items_failed }
            }
            if (folderIds.isNotEmpty()) {
                runCatchingCancellable { albumRepository.removeFoldersFromAlbum(albumId, folderIds) }
                    .onSuccess { _selectedFolders.value = Selection() }
                    .onFailure { _message.value = R.string.delete_items_failed }
            }
        }
    }

    private companion object {
        const val TAG = "AlbumViewViewModel"
    }
}

private class Selection(
    private val initial: Set<String> = emptySet(),
    private val added: Set<String> = emptySet(),
    private val removed: Set<String> = emptySet()
) : AbstractSet<String>() {
    override val size get() = initial.size + added.size - removed.size

    override fun contains(element: String) = element in added || (element in initial && element !in removed)

    override fun iterator() = when {
        initial.isEmpty() -> added.iterator()
        removed.isEmpty() && added.isEmpty() -> initial.iterator()
        else -> (initial.asSequence().filterNot(removed::contains) + added).iterator()
    }

    fun toggle(id: String) = if (id in initial) Selection(initial, added, removed.toggleId(id))
        else Selection(initial, added.toggleId(id), removed)

    private fun Set<String>.toggleId(id: String) = if (id in this) this - id else this + id
}
