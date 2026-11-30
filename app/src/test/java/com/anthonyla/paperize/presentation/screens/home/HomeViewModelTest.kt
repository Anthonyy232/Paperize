package com.anthonyla.paperize.presentation.screens.home

import com.anthonyla.paperize.testAlbumSummary
import com.anthonyla.paperize.testWallpaper
import android.util.Log
import androidx.lifecycle.ViewModelStore
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.Album
import com.anthonyla.paperize.domain.model.AlbumSummary
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.domain.usecase.CreateAlbumUseCase
import com.anthonyla.paperize.presentation.ViewModelTestRule
import com.anthonyla.paperize.service.SettingsCoordinator
import com.anthonyla.paperize.service.worker.WallpaperScheduler
import io.mockk.*
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    private val settings = mockk<SettingsRepository>()
    private val albums = mockk<AlbumRepository>()
    private val wallpapers = mockk<WallpaperRepository>(relaxed = true)
    private val scheduler = mockk<WallpaperScheduler>(relaxed = true)
    private val createAlbum = mockk<CreateAlbumUseCase>()
    private val summaries = MutableStateFlow(emptyList<AlbumSummary>())
    private val stored = MutableStateFlow(ScheduleSettings(homeEnabled = true, homeAlbumId = "old"))
    private val store = ViewModelStore()
    private lateinit var viewModel: HomeViewModel

    @get:Rule val viewModelRule = ViewModelTestRule()

    @Before fun setUp() {
        every { albums.getAlbumSummariesFlow() } returns summaries
        every { settings.getScheduleSettingsFlow() } returns stored
        every { settings.getWallpaperModeFlow() } returns flowOf(WallpaperMode.STATIC)
        coEvery { settings.getWallpaperMode() } returns WallpaperMode.STATIC
        coEvery { settings.getScheduleSettings() } answers { stored.value }
        coEvery { settings.updateScheduleSettings(any<(ScheduleSettings) -> ScheduleSettings>()) } answers {
            stored.value = firstArg<(ScheduleSettings) -> ScheduleSettings>()(stored.value)
            stored.value
        }
        every { wallpapers.getCurrentWallpaperFlow(any(), any()) } returns flowOf(null)
        val coordinator = SettingsCoordinator(mockk(relaxed = true), settings, wallpapers, albums, scheduler)
        viewModel = HomeViewModel(albums, settings, wallpapers, createAlbum, coordinator)
        store.put("home", viewModel)
    }

    @After fun tearDown() {
        store.clear()
    }

    @Test fun `back-to-back edits all persist`() = runTest {
        viewModel.updateScheduleSettings { it.copy(homeEffects = it.homeEffects.copy(blurPercentage = 60)) }
        viewModel.updateScheduleSettings { it.copy(shuffleEnabled = true) }
        viewModel.selectAlbum(ScreenType.HOME, testAlbumSummary("new"))
        advanceUntilIdle()

        assertEquals("new", stored.value.homeAlbumId)
        assertEquals(60, stored.value.homeEffects.blurPercentage)
        assertTrue(stored.value.shuffleEnabled)
    }

    @Test fun `disabling one screen clears only its current selection`() = runTest {
        stored.value = stored.value.copy(lockEnabled = true, lockAlbumId = "lock")
        viewModel.updateScheduleSettings { it.copy(homeEnabled = false) }
        advanceUntilIdle()
        assertNull(stored.value.homeAlbumId)
        assertEquals("lock", stored.value.lockAlbumId)
    }

    @Test fun `rapid edits keep scheduling side effects in persistence order`() = runTest {
        val firstSchedule = CompletableDeferred<Unit>()
        val scheduled = mutableListOf<Boolean>()
        coEvery { settings.updateScheduleSettings(any<(ScheduleSettings) -> ScheduleSettings>()) } coAnswers {
            stored.value = firstArg<(ScheduleSettings) -> ScheduleSettings>()(stored.value)
            if (stored.value.homeIntervalMinutes == 45 && !stored.value.enableChanger) firstSchedule.await()
            stored.value
        }
        every { scheduler.updateSchedules(any(), any(), any(), any()) } answers { scheduled.add(firstArg<ScheduleSettings>().enableChanger) }
        viewModel.updateScheduleSettings { it.copy(homeIntervalMinutes = 45) }
        runCurrent()
        viewModel.setChangerEnabled(true)
        runCurrent()
        assertFalse(stored.value.enableChanger)
        firstSchedule.complete(Unit)
        advanceUntilIdle()
        assertTrue(stored.value.enableChanger)
        assertEquals(listOf(false, true), scheduled)
    }

    @Test fun `effect edits do not restart preview subscriptions but album changes do`() = runTest {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.currentHomeWallpaper.collect() }
        runCurrent()
        stored.value = stored.value.copy(homeEffects = stored.value.homeEffects.copy(blurPercentage = 60))
        runCurrent()
        verify(exactly = 1) { wallpapers.getCurrentWallpaperFlow("old", ScreenType.HOME) }
        verify(exactly = 1) { wallpapers.getCurrentWallpaperFlow("old", ScreenType.BOTH) }

        stored.value = stored.value.copy(homeAlbumId = "new")
        runCurrent()
        verify(exactly = 1) { wallpapers.getCurrentWallpaperFlow("new", ScreenType.HOME) }
        verify(exactly = 1) { wallpapers.getCurrentWallpaperFlow("new", ScreenType.BOTH) }
    }

    @Test fun `preview keeps the removed wallpaper until its replacement is applied`() = runTest {
        val current = MutableStateFlow<Wallpaper?>(testWallpaper("shown", "old"))
        every { wallpapers.getCurrentWallpaperFlow("old", ScreenType.HOME) } returns current
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.currentHomeWallpaper.collect() }
        runCurrent()

        current.value = null
        runCurrent()
        assertEquals("shown", viewModel.currentHomeWallpaper.value?.id)

        current.value = testWallpaper("next", "old")
        runCurrent()
        assertEquals("next", viewModel.currentHomeWallpaper.value?.id)
    }

    @Test fun `album creation reports taken names and failed saves`() = runTest {
        coEvery { createAlbum("nature") } returns false
        assertEquals(R.string.album_name_exists_error, viewModel.createAlbum("nature"))

        coEvery { createAlbum("Trips") } throws IllegalStateException("Storage unavailable")
        assertEquals(R.string.album_create_failed, viewModel.createAlbum("Trips"))

        coEvery { createAlbum("Trips") } returns true
        assertNull(viewModel.createAlbum("Trips"))
    }

    @Test fun `removing a wallpaper replaces it only on the screens that show it`() = runTest {
        stored.value = stored.value.copy(lockEnabled = true, lockAlbumId = "old")
        val shown = testWallpaper("shown", "old")
        val lockCurrent = MutableStateFlow<Wallpaper?>(testWallpaper("other", "old"))
        every { wallpapers.getCurrentWallpaperFlow("old", ScreenType.HOME) } returns flowOf(shown)
        every { wallpapers.getCurrentWallpaperFlow("old", ScreenType.LOCK) } returns lockCurrent
        coEvery { albums.removeWallpaper("shown") } returns shown
        val coordinator = mockk<SettingsCoordinator>(relaxed = true)
        val viewModel = HomeViewModel(albums, settings, wallpapers, createAlbum, coordinator)
        store.put("remove", viewModel)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.currentHomeWallpaper.collect() }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.currentLockWallpaper.collect() }
        runCurrent()

        viewModel.removeCurrentWallpaper(shown)
        advanceUntilIdle()
        verify { coordinator.changeWallpaperNow(ScreenType.HOME) }
        assertEquals(shown, viewModel.removedWallpaper.value)

        lockCurrent.value = shown
        runCurrent()
        viewModel.removeCurrentWallpaper(shown)
        advanceUntilIdle()
        verify { coordinator.changeWallpaperNow(ScreenType.BOTH) }
    }

    @Test fun `a failed write is logged and the next one still runs`() = runTest {
        val failure = IOException("Disk full")
        val coordinator = mockk<SettingsCoordinator>()
        coEvery { coordinator.reconcileOnOpen() } throws failure
        coEvery { coordinator.selectAlbum(any(), any()) } throws failure
        coEvery { coordinator.setChangerEnabled(any()) } throws failure
        coEvery { coordinator.updateScheduleSettings(any()) } throws failure
        val viewModel = HomeViewModel(albums, settings, wallpapers, createAlbum, coordinator)
        store.put("failing", viewModel)
        viewModel.selectAlbum(ScreenType.HOME, null)
        viewModel.setChangerEnabled(true)
        viewModel.updateScheduleSettings { it }
        advanceUntilIdle()
        verify(exactly = 4) { Log.e(any(), any(), failure) }
        assertFalse(viewModel.showLiveWallpaperPrompt.value)

        coEvery { coordinator.setChangerEnabled(any()) } returns true
        viewModel.setChangerEnabled(true)
        advanceUntilIdle()
        assertTrue(viewModel.showLiveWallpaperPrompt.value)
    }
}
