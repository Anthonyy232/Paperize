package com.anthonyla.paperize.presentation.screens.home

import android.util.Log
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.platform.WallpaperActions
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.domain.usecase.CreateAlbumUseCase
import com.anthonyla.paperize.domain.usecase.ImportWallpapersUseCase
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.presentation.ViewModelTestRule
import com.anthonyla.paperize.presentation.common.ImportProgress
import com.anthonyla.paperize.testAlbumSummary
import com.anthonyla.paperize.testWallpaper
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    private val settings = mockk<SettingsRepository>()
    private val albums = mockk<AlbumRepository>()
    private val wallpapers = mockk<WallpaperRepository>(relaxed = true)
    private val createAlbum = mockk<CreateAlbumUseCase>()
    private val imports = mockk<ImportWallpapersUseCase>()
    private val coordinator = mockk<SettingsCoordinator>(relaxed = true)
    private val actions = mockk<WallpaperActions>(relaxed = true)
    private val stored = MutableStateFlow(ScheduleSettings(homeEnabled = true, homeAlbumId = "old"))
    private lateinit var viewModel: HomeViewModel

    @get:Rule val viewModelRule = ViewModelTestRule()

    @Before fun setUp() {
        every { albums.getAlbumSummariesFlow() } returns flowOf(emptyList())
        every { settings.getScheduleSettingsFlow() } returns stored
        every { settings.getWallpaperModeFlow() } returns flowOf(WallpaperMode.STATIC)
        every { wallpapers.getCurrentWallpaperFlow(any(), any()) } returns flowOf(null)
        viewModel = HomeViewModel(albums, settings, wallpapers, createAlbum, imports, coordinator, actions)
        viewModelRule.store.put("home", viewModel)
    }

    @Test fun `edits reach the coordinator in call order after the opening check`() = runTest {
        val edit = { settings: ScheduleSettings -> settings.copy(shuffleEnabled = true) }
        viewModel.selectAlbum(ScreenType.HOME, testAlbumSummary("new"))
        viewModel.updateScheduleSettings(edit)
        viewModel.setChangerEnabled(true)
        advanceUntilIdle()

        coVerifyOrder {
            coordinator.reconcileOnOpen()
            coordinator.selectAlbum(ScreenType.HOME, "new")
            coordinator.updateScheduleSettings(edit)
            coordinator.setChangerEnabled(true)
        }
    }

    @Test fun `effect edits do not restart preview subscriptions but album changes do`() = runTest {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.currentHomeWallpaper.collect() }
        runCurrent()
        stored.value = stored.value.copy(homeEffects = stored.value.homeEffects.copy(blurPercentage = 60))
        runCurrent()
        verify(exactly = 1) { wallpapers.getCurrentWallpaperFlow("old", ScreenType.HOME) }

        stored.value = stored.value.copy(homeAlbumId = "new")
        runCurrent()
        verify(exactly = 1) { wallpapers.getCurrentWallpaperFlow("new", ScreenType.HOME) }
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

    @Test fun `removing a wallpaper replaces it only on the screens that show it`() = runTest {
        stored.value = stored.value.copy(lockEnabled = true, lockAlbumId = "old")
        val shown = testWallpaper("shown", "old")
        val lockCurrent = MutableStateFlow<Wallpaper?>(testWallpaper("other", "old"))
        every { wallpapers.getCurrentWallpaperFlow("old", ScreenType.HOME) } returns flowOf(shown)
        every { wallpapers.getCurrentWallpaperFlow("old", ScreenType.LOCK) } returns lockCurrent
        coEvery { albums.removeWallpaper("shown") } returns shown
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.currentHomeWallpaper.collect() }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.currentLockWallpaper.collect() }
        runCurrent()

        viewModel.removeCurrentWallpaper(shown)
        advanceUntilIdle()
        verify { actions.change(ScreenType.HOME) }
        assertEquals(shown, viewModel.removedWallpaper.value)

        lockCurrent.value = shown
        runCurrent()
        viewModel.removeCurrentWallpaper(shown)
        advanceUntilIdle()
        verify { actions.change(ScreenType.BOTH) }
    }

    @Test fun `subfolder import runs one at a time and says when nothing was new`() = runTest {
        val added = CompletableDeferred<Boolean>()
        coEvery { imports.addSubfolderAlbums("tree", any(), any()) } coAnswers { added.await() }
        viewModel.addSubfolderAlbums("tree")
        viewModel.addSubfolderAlbums("tree")
        runCurrent()
        assertEquals(ImportProgress.Scanning(0), viewModel.importProgress.value)

        added.complete(false)
        advanceUntilIdle()
        assertEquals(ImportProgress.Idle, viewModel.importProgress.value)
        assertEquals(R.string.import_no_new_subfolders, viewModel.message.value)
        coVerify(exactly = 1) { imports.addSubfolderAlbums(any(), any(), any()) }
    }

    @Test fun `a failed write is logged and the next one still runs`() = runTest {
        val failure = IOException("Disk full")
        coEvery { coordinator.reconcileOnOpen() } throws failure
        coEvery { coordinator.selectAlbum(any(), any()) } throws failure
        coEvery { coordinator.setChangerEnabled(any()) } throws failure
        coEvery { coordinator.updateScheduleSettings(any()) } throws failure
        val viewModel = HomeViewModel(albums, settings, wallpapers, createAlbum, imports, coordinator, actions)
        viewModelRule.store.put("failing", viewModel)
        viewModel.selectAlbum(ScreenType.HOME, null)
        viewModel.setChangerEnabled(true)
        viewModel.updateScheduleSettings { it }
        mockkStatic(Log::class) {
            advanceUntilIdle()
            verify(exactly = 4) { Log.e(any(), any(), failure) }
        }
        assertFalse(viewModel.showLiveWallpaperPrompt.value)

        coEvery { coordinator.setChangerEnabled(any()) } returns true
        viewModel.setChangerEnabled(true)
        advanceUntilIdle()
        assertTrue(viewModel.showLiveWallpaperPrompt.value)
    }
}
