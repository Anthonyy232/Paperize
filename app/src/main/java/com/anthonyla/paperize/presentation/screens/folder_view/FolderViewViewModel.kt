package com.anthonyla.paperize.presentation.screens.folder_view

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.SortOption
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.usecase.RefreshFolderUseCase
import com.anthonyla.paperize.presentation.common.launchBusy
import com.anthonyla.paperize.presentation.common.navigation.FolderRoute
import com.anthonyla.paperize.presentation.common.sortedContents
import com.anthonyla.paperize.presentation.common.stateWhileSubscribed
import com.anthonyla.paperize.presentation.common.wallpaperPages
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@HiltViewModel
class FolderViewViewModel
@Inject
constructor(
    savedStateHandle: SavedStateHandle,
    private val albumRepository: AlbumRepository,
    private val refreshFolderUseCase: RefreshFolderUseCase,
) : ViewModel() {

    private val folderId = savedStateHandle.toRoute<FolderRoute>().folderId

    val sortOption = savedStateHandle.getMutableStateFlow("sortOption", SortOption.DATE_ADDED_DESC)
    private val contents = sortOption.sortedContents(viewModelScope) { albumRepository.folderContents(folderId, it) }
    val folder = contents.map { it.folder }.stateWhileSubscribed(viewModelScope, null)
    val wallpapers = contents.map { it.wallpapers }.wallpaperPages(viewModelScope)
    val removedWallpapers = contents.map { it.removed }.wallpaperPages(viewModelScope)

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing = _isRefreshing.asStateFlow()
    private val _message = MutableStateFlow<Int?>(null)
    val message = _message.asStateFlow()

    fun dismissMessage() {
        _message.value = null
    }

    fun refresh() {
        if (_isRefreshing.value) return
        _message.value = null
        launchBusy(_isRefreshing) {
            _message.value =
                if (runCatchingCancellable { refreshFolderUseCase(folderId) }.isSuccess) {
                    R.string.folder_refreshed
                } else {
                    R.string.folder_refresh_failed
                }
        }
    }

    fun restore(wallpaper: Wallpaper) {
        viewModelScope.launch {
            runCatchingCancellable { albumRepository.restoreWallpaper(wallpaper) }
                .onFailure { _message.value = R.string.restore_wallpaper_failed }
        }
    }
}
