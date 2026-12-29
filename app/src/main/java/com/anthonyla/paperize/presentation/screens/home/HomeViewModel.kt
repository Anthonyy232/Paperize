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
import com.anthonyla.paperize.domain.repository.FolderAlbumPlan
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.domain.usecase.ImportWallpapersUseCase
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.presentation.common.ImportProgress
import com.anthonyla.paperize.presentation.common.LibraryImport
import com.anthonyla.paperize.presentation.common.launchWrite
import com.anthonyla.paperize.presentation.common.stateWhileSubscribed
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.launch

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val albumRepository: AlbumRepository,
    settingsRepository: SettingsRepository,
    private val wallpaperRepository: WallpaperRepository,
    private val coordinator: SettingsCoordinator,
    private val actions: WallpaperActions,
    private val imports: ImportWallpapersUseCase
) : ViewModel() {

    val scheduleSettings: StateFlow<ScheduleSettings> =
        settingsRepository.getScheduleSettingsFlow().stateWhileSubscribed(viewModelScope, ScheduleSettings())

    val wallpaperMode: StateFlow<WallpaperMode?> =
        settingsRepository.getWallpaperModeFlow().stateWhileSubscribed(viewModelScope, null)

    /** Last applied source image: reading the wallpaper back needs a storage permission. */
    val currentHomeWallpaper = currentWallpaper(ScreenType.HOME, WallpaperMode.STATIC)

    val currentLockWallpaper = currentWallpaper(ScreenType.LOCK, WallpaperMode.STATIC)

    val currentLiveWallpaper = currentWallpaper(ScreenType.LIVE, WallpaperMode.LIVE)

    private val _removedWallpaper = MutableStateFlow<Wallpaper?>(null)
    val removedWallpaper: StateFlow<Wallpaper?> = _removedWallpaper.asStateFlow()

    private val _message = MutableStateFlow<Int?>(null)
    val message: StateFlow<Int?> = _message.asStateFlow()

    private val _showLiveWallpaperPrompt = MutableStateFlow(false)
    val showLiveWallpaperPrompt: StateFlow<Boolean> = _showLiveWallpaperPrompt.asStateFlow()

    init {
        launchWrite { coordinator.reconcileOnOpen() }
    }

    private val importer = LibraryImport(viewModelScope) { _message.value = it }
    val importProgress = importer.progress

    @OptIn(ExperimentalCoroutinesApi::class)
    val albums: StateFlow<List<AlbumSummary>> = importProgress
        .map { it == ImportProgress.Idle }
        .distinctUntilChanged()
        .flatMapLatest { idle -> if (idle) albumRepository.getAlbumSummariesFlow() else emptyFlow() }
        .stateWhileSubscribed(viewModelScope, emptyList())

    private val _subfolders = MutableStateFlow<FolderAlbumPlan?>(null)
    val subfolders = _subfolders.asStateFlow()

    fun previewSubfolders(uri: String) {
        importer.start(ImportProgress.Scanning(0), R.string.no_albums_found) {
            val plan = imports.newSubfolders(uri).takeIf { it.children.isNotEmpty() }
            _subfolders.value = plan
            plan != null
        }
    }

    fun dismissSubfolders() { _subfolders.value = null }

    fun addSubfolders() {
        val plan = _subfolders.value ?: return
        dismissSubfolders()
        importer.start(ImportProgress.Scanning(0), R.string.no_albums_found) {
            imports.addSubfolders(plan, importer::scanning, importer::saving)
        }
    }

    fun cancelImport() = importer.cancel()

    fun dismissLiveWallpaperPrompt() {
        _showLiveWallpaperPrompt.value = false
    }

    suspend fun singleFolderId(albumId: String) = albumRepository.singleFolderId(albumId)

    suspend fun createAlbum(name: String): Int? = runCatchingCancellable { albumRepository.createAlbum(name) }.fold(
        onSuccess = { created -> if (created) null else R.string.album_name_exists_error },
        onFailure = { R.string.album_create_failed }
    )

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

    fun removeCurrentWallpaper(wallpaper: Wallpaper, mode: WallpaperMode) {
        fun target(afterRemoval: Boolean): ScreenType? {
            if (mode != wallpaperMode.value) return null
            val settings = scheduleSettings.value
            return when (mode) {
                WallpaperMode.LIVE -> {
                    val live = currentLiveWallpaper.value
                    ScreenType.LIVE.takeIf {
                        settings.liveAlbumId == wallpaper.albumId &&
                            (live?.id == wallpaper.id || afterRemoval && live == null)
                    }
                }
                WallpaperMode.STATIC -> settings.activeStaticTarget(
                    home = currentHomeWallpaper.value?.id == wallpaper.id && settings.homeAlbumId == wallpaper.albumId,
                    lock = currentLockWallpaper.value?.id == wallpaper.id && settings.lockAlbumId == wallpaper.albumId
                )
            }
        }
        if (target(afterRemoval = false) == null) return
        viewModelScope.launch {
            runCatchingCancellable { albumRepository.removeWallpaper(wallpaper.id) }
                .onSuccess { removed ->
                    if (removed == null) return@onSuccess
                    _removedWallpaper.value = removed
                    target(afterRemoval = true)?.let(actions::change)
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
    private fun currentWallpaper(screen: ScreenType, mode: WallpaperMode): StateFlow<Wallpaper?> =
        combine(scheduleSettings, wallpaperMode) { settings, activeMode ->
            settings.albumId(screen).takeIf { activeMode == mode }
        }.distinctUntilChanged()
            .flatMapLatest { id -> if (id == null) flowOf(null) else currentWallpaperFlow(id, screen) }
            .stateWhileSubscribed(viewModelScope, null)

    private fun currentWallpaperFlow(albumId: String, screen: ScreenType): Flow<Wallpaper?> {
        val current = wallpaperRepository.getCurrentWallpaperFlow(albumId, screen)
        return if (screen == ScreenType.LIVE) current.onStart { emit(null) }
        else current.scan(null as Wallpaper?) { last, next -> next ?: last }
    }
}
