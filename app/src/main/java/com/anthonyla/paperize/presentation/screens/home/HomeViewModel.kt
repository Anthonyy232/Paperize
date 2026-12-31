package com.anthonyla.paperize.presentation.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.StaticScreen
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
class HomeViewModel
@Inject
constructor(
    private val albumRepository: AlbumRepository,
    settingsRepository: SettingsRepository,
    private val wallpaperRepository: WallpaperRepository,
    private val coordinator: SettingsCoordinator,
    private val actions: WallpaperActions,
    private val imports: ImportWallpapersUseCase,
) : ViewModel() {

    val scheduleSettings: StateFlow<ScheduleSettings> =
        settingsRepository.getScheduleSettingsFlow().stateWhileSubscribed(viewModelScope, ScheduleSettings())

    val wallpaperMode: StateFlow<WallpaperMode?> =
        settingsRepository.getWallpaperModeFlow().stateWhileSubscribed(viewModelScope, null)

    /** Last applied source image: reading the wallpaper back needs a storage permission. */
    val currentHomeWallpaper = currentStaticWallpaper(StaticScreen.HOME)

    val currentLockWallpaper = currentStaticWallpaper(StaticScreen.LOCK)

    @OptIn(ExperimentalCoroutinesApi::class)
    val currentLiveWallpaper =
        combine(scheduleSettings, wallpaperMode) { settings, mode ->
                settings.liveAlbumId.takeIf { mode == WallpaperMode.LIVE }
            }
            .distinctUntilChanged()
            .flatMapLatest { id ->
                if (id == null) flowOf(null)
                else wallpaperRepository.getCurrentWallpaperFlow(id, ScreenType.LIVE).onStart { emit(null) }
            }
            .stateWhileSubscribed(viewModelScope, null)

    private val replacingWallpaperIds = MutableStateFlow(emptySet<String>())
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
    val albums: StateFlow<List<AlbumSummary>> =
        importProgress
            .map { it == ImportProgress.Idle }
            .distinctUntilChanged()
            .flatMapLatest { idle -> if (idle) albumRepository.getAlbumSummariesFlow() else emptyFlow() }
            .stateWhileSubscribed(viewModelScope, emptyList())

    private val subfolderPlan = MutableStateFlow<FolderAlbumPlan?>(null)
    val subfolders = subfolderPlan.map { it?.children }

    fun previewSubfolders(uri: String) {
        importer.start(ImportProgress.Scanning(0), R.string.no_albums_found) {
            val plan = imports.newSubfolders(uri).takeIf { it.children.isNotEmpty() }
            subfolderPlan.value = plan
            plan != null
        }
    }

    fun dismissSubfolders() {
        subfolderPlan.value = null
    }

    fun addSubfolders() {
        val plan = subfolderPlan.value ?: return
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

    suspend fun createAlbum(name: String): Int? = runCatchingCancellable {
        albumRepository.createAlbum(name)
    }
        .fold(
            onSuccess = { created -> if (created) null else R.string.album_name_exists_error },
            onFailure = { R.string.album_create_failed },
        )

    fun selectAlbum(screen: ScreenType, album: AlbumSummary?) = launchWrite {
        coordinator.selectAlbum(screen, album?.id)
    }

    fun setChangerEnabled(enabled: Boolean) {
        launchWrite {
            if (coordinator.setChangerEnabled(enabled)) _showLiveWallpaperPrompt.value = true
        }
    }

    fun updateScheduleSettings(edit: (ScheduleSettings) -> ScheduleSettings) = launchWrite {
        coordinator.updateScheduleSettings(edit)
    }

    fun changeWallpaperNow() = actions.change()

    fun removeCurrentWallpaper(wallpaper: Wallpaper, mode: WallpaperMode) {
        if (mode != wallpaperMode.value) return
        fun shownAtHome() = currentHomeWallpaper.value?.id == wallpaper.id
        fun shownOnLock() = currentLockWallpaper.value?.id == wallpaper.id
        when (mode) {
            WallpaperMode.STATIC -> if (!shownAtHome() && !shownOnLock()) return
            WallpaperMode.LIVE -> {
                if (
                    currentLiveWallpaper.value?.id != wallpaper.id ||
                        scheduleSettings.value.liveAlbumId != wallpaper.albumId
                )
                    return
            }
        }
        viewModelScope.launch {
            if (mode == WallpaperMode.STATIC) replacingWallpaperIds.value += wallpaper.id
            val removed = runCatchingCancellable {
                albumRepository.removeWallpaper(wallpaper.id)
            }
                .onFailure { _message.value = R.string.remove_wallpaper_failed }
                .getOrNull()
            if (removed == null) {
                replacingWallpaperIds.value -= wallpaper.id
                return@launch
            }
            _removedWallpaper.value?.let { previous ->
                if (previous.id != removed.id) replacingWallpaperIds.value -= previous.id
            }
            _removedWallpaper.value = removed
            if (mode != wallpaperMode.value) return@launch
            val settings = scheduleSettings.value
            val target =
                when (mode) {
                    WallpaperMode.STATIC -> settings.activeStaticTarget(shownAtHome(), shownOnLock())
                    WallpaperMode.LIVE ->
                        ScreenType.LIVE.takeIf {
                            val current = currentLiveWallpaper.value
                            settings.liveAlbumId == wallpaper.albumId && (current == null || current.id == wallpaper.id)
                        }
                }
            target?.let(actions::change)
        }
    }

    fun restoreWallpaper(wallpaper: Wallpaper) {
        dismissRemovedWallpaper()
        viewModelScope.launch {
            runCatchingCancellable { albumRepository.restoreWallpaper(wallpaper) }
                .onFailure { _message.value = R.string.restore_wallpaper_failed }
        }
    }

    fun dismissRemovedWallpaper() {
        _removedWallpaper.value?.let { replacingWallpaperIds.value -= it.id }
        _removedWallpaper.value = null
    }

    fun dismissMessage() {
        _message.value = null
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun currentStaticWallpaper(screen: StaticScreen): StateFlow<Wallpaper?> =
        combine(scheduleSettings, wallpaperMode) { settings, mode ->
                if (mode == WallpaperMode.STATIC) settings.albumId(screen.screenType) != null else null
            }
            .distinctUntilChanged()
            .flatMapLatest { hasSchedule ->
                if (hasSchedule == null) return@flatMapLatest flowOf(null)
                val displayed = wallpaperRepository.displayedWallpaper(screen)
                if (!hasSchedule) return@flatMapLatest displayed
                displayed.combine(replacingWallpaperIds, ::Pair).scan(null as Wallpaper?) { last, (next, replacing) ->
                    next ?: last?.takeIf { it.id in replacing }
                }
            }
            .stateWhileSubscribed(viewModelScope, null)
}
