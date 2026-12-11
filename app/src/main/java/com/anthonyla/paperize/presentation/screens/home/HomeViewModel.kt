package com.anthonyla.paperize.presentation.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.AlbumSummary
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.platform.WallpaperActions
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.domain.usecase.CreateAlbumUseCase
import com.anthonyla.paperize.domain.usecase.ImportWallpapersUseCase
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.presentation.common.ImportProgress
import com.anthonyla.paperize.presentation.common.launchImport
import com.anthonyla.paperize.presentation.common.launchWrite
import com.anthonyla.paperize.presentation.common.stateWhileSubscribed
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.launch

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val albumRepository: AlbumRepository,
    settingsRepository: SettingsRepository,
    private val wallpaperRepository: WallpaperRepository,
    private val createAlbumUseCase: CreateAlbumUseCase,
    private val importWallpapersUseCase: ImportWallpapersUseCase,
    private val coordinator: SettingsCoordinator,
    private val actions: WallpaperActions
) : ViewModel() {

    val albums: StateFlow<List<AlbumSummary>> =
        albumRepository.getAlbumSummariesFlow().stateWhileSubscribed(viewModelScope, emptyList())

    val scheduleSettings: StateFlow<ScheduleSettings> =
        settingsRepository.getScheduleSettingsFlow().stateWhileSubscribed(viewModelScope, ScheduleSettings())

    val wallpaperMode: StateFlow<WallpaperMode?> =
        settingsRepository.getWallpaperModeFlow().stateWhileSubscribed(viewModelScope, null)

    /** Last applied source image: reading the wallpaper back needs a storage permission. */
    val currentHomeWallpaper: StateFlow<Wallpaper?> = currentWallpaper(ScreenType.HOME) { it.homeAlbumId }

    val currentLockWallpaper: StateFlow<Wallpaper?> = currentWallpaper(ScreenType.LOCK) { it.lockAlbumId }

    private val _removedWallpaper = MutableStateFlow<Wallpaper?>(null)
    val removedWallpaper: StateFlow<Wallpaper?> = _removedWallpaper.asStateFlow()

    private val _message = MutableStateFlow<Int?>(null)
    val message: StateFlow<Int?> = _message.asStateFlow()

    private val _importProgress = MutableStateFlow<ImportProgress>(ImportProgress.Idle)
    val importProgress: StateFlow<ImportProgress> = _importProgress.asStateFlow()
    private var importJob: Job? = null

    private val _showLiveWallpaperPrompt = MutableStateFlow(false)
    val showLiveWallpaperPrompt: StateFlow<Boolean> = _showLiveWallpaperPrompt.asStateFlow()

    init {
        launchWrite { coordinator.reconcileOnOpen() }
    }

    fun dismissLiveWallpaperPrompt() {
        _showLiveWallpaperPrompt.value = false
    }

    suspend fun createAlbum(name: String): Int? = runCatchingCancellable { createAlbumUseCase(name) }.fold(
        onSuccess = { created -> if (created) null else R.string.album_name_exists_error },
        onFailure = { R.string.album_create_failed }
    )

    fun addSubfolderAlbums(uri: String) {
        if (importJob?.isCompleted == false) return
        _message.value = null
        _importProgress.value = ImportProgress.Scanning(0)
        importJob = launchImport(_importProgress, _message, R.string.import_no_new_subfolders) {
            importWallpapersUseCase.addSubfolderAlbums(
                uri,
                onScanning = { _importProgress.value = ImportProgress.Scanning(it) },
                onSaving = { saved, total -> _importProgress.value = ImportProgress.Saving(saved, total) }
            )
        }
    }

    fun cancelImport() { importJob?.cancel() }

    fun selectAlbum(screen: ScreenType, album: AlbumSummary?) =
        launchWrite { coordinator.selectAlbum(screen, album?.id) }

    fun setChangerEnabled(enabled: Boolean) {
        launchWrite {
            if (coordinator.setChangerEnabled(enabled)) _showLiveWallpaperPrompt.value = true
        }
    }

    fun updateScheduleSettings(edit: (ScheduleSettings) -> ScheduleSettings) =
        launchWrite { coordinator.updateScheduleSettings(edit) }

    fun changeWallpaperNow() = actions.change()

    fun removeCurrentWallpaper(wallpaper: Wallpaper) {
        val home = currentHomeWallpaper.value?.id == wallpaper.id
        val lock = currentLockWallpaper.value?.id == wallpaper.id
        viewModelScope.launch {
            runCatchingCancellable { albumRepository.removeWallpaper(wallpaper.id) }
                .onSuccess { removed ->
                    if (removed == null) return@onSuccess
                    _removedWallpaper.value = removed
                    actions.change(
                        if (home && lock) ScreenType.BOTH else if (lock) ScreenType.LOCK else ScreenType.HOME
                    )
                }
                .onFailure { _message.value = R.string.remove_wallpaper_failed }
        }
    }

    fun restoreWallpaper(wallpaper: Wallpaper) {
        _removedWallpaper.value = null
        viewModelScope.launch {
            runCatchingCancellable { albumRepository.restoreWallpaper(wallpaper) }
                .onFailure { _message.value = R.string.restore_wallpaper_failed }
        }
    }

    fun dismissRemovedWallpaper() { _removedWallpaper.value = null }

    fun dismissMessage() { _message.value = null }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun currentWallpaper(screen: ScreenType, albumId: (ScheduleSettings) -> String?): StateFlow<Wallpaper?> =
        scheduleSettings
            .map(albumId)
            .distinctUntilChanged()
            .flatMapLatest { id -> if (id == null) flowOf(null) else currentWallpaperFlow(id, screen) }
            .stateWhileSubscribed(viewModelScope, null)

    private fun currentWallpaperFlow(albumId: String, screen: ScreenType): Flow<Wallpaper?> =
        wallpaperRepository.getCurrentWallpaperFlow(albumId, screen)
            .scan(null as Wallpaper?) { last, current -> current ?: last }
}
