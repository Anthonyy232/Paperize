package com.anthonyla.paperize.presentation.screens.home

import android.util.Log
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.StaticScreen
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.platform.WallpaperActions
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.FolderAlbumPlan
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.domain.source.ChildDirectory
import com.anthonyla.paperize.domain.usecase.ImportWallpapersUseCase
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.presentation.ViewModelTestRule
import com.anthonyla.paperize.testAlbumSummary
import com.anthonyla.paperize.testWallpaper
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import io.mockk.verifySequence
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    private val settings = mockk<SettingsRepository>()
    private val albums = mockk<AlbumRepository>()
    private val wallpapers = mockk<WallpaperRepository>(relaxed = true)
    private val coordinator = mockk<SettingsCoordinator>(relaxed = true)
    private val actions = mockk<WallpaperActions>(relaxed = true)
    private val mode = MutableStateFlow(WallpaperMode.STATIC)
    private val stored = MutableStateFlow(ScheduleSettings(homeEnabled = true, homeAlbumId = "old"))
    private val imports = mockk<ImportWallpapersUseCase>()
    private lateinit var viewModel: HomeViewModel

    @get:Rule val viewModelRule = ViewModelTestRule()

    @Before
    fun setUp() {
        every { albums.getAlbumSummariesFlow() } returns flowOf(emptyList())
        every { settings.getScheduleSettingsFlow() } returns stored
        every { settings.getWallpaperModeFlow() } returns mode
        every { wallpapers.getCurrentWallpaperFlow(any(), any()) } returns flowOf(null)
        every { wallpapers.displayedWallpaper(any()) } returns flowOf(null)
        viewModel = HomeViewModel(albums, settings, wallpapers, coordinator, actions, imports)
        viewModelRule.store.put("home", viewModel)
    }

    @Test
    fun bulkImportSuspendsAlbumQueriesAndCancellationShowsCommittedChildren() = runTest {
        val summaries = MutableStateFlow(listOf(testAlbumSummary("old")))
        every { albums.getAlbumSummariesFlow() } returns summaries
        val children = listOf(ChildDirectory("uri", "new"))
        val plan = FolderAlbumPlan(children) { _, _ -> true }
        coEvery { imports.newSubfolders("root") } returns plan
        coEvery { imports.addSubfolders(plan, any(), any()) } coAnswers { awaitCancellation() }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.albums.collect() }
        runCurrent()
        viewModel.previewSubfolders("root")
        runCurrent()
        assertEquals(children, viewModel.subfolders.first())
        viewModel.addSubfolders()
        runCurrent()
        assertNull(viewModel.subfolders.first())
        assertEquals(0, summaries.subscriptionCount.value)
        summaries.value += testAlbumSummary("new")
        assertEquals(1, viewModel.albums.value.size)
        viewModel.cancelImport()
        runCurrent()
        assertEquals(summaries.value, viewModel.albums.value)
    }

    @Test
    fun `edits reach the coordinator in call order after the opening check`() = runTest {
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

    @Test
    fun `a manual pick remains visible across effect and scheduled album changes until replaced`() = runTest {
        val shown = MutableStateFlow<Wallpaper?>(testWallpaper("initial", "old"))
        every { wallpapers.displayedWallpaper(StaticScreen.HOME) } returns shown
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.currentHomeWallpaper.collect() }
        runCurrent()
        shown.value = testWallpaper("picked", "other")
        runCurrent()
        stored.value = stored.value.copy(homeEffects = stored.value.homeEffects.copy(blurPercentage = 60))
        runCurrent()
        stored.value = stored.value.copy(homeAlbumId = "new")
        runCurrent()
        assertEquals("picked", viewModel.currentHomeWallpaper.value?.id)
        verify(exactly = 1) { wallpapers.displayedWallpaper(StaticScreen.HOME) }

        shown.value = testWallpaper("scheduled", "new")
        runCurrent()
        assertEquals("scheduled", viewModel.currentHomeWallpaper.value?.id)
    }

    @Test
    fun `a manual pick without a schedule can be removed without requesting a replacement`() = runTest {
        stored.value = ScheduleSettings()
        val picked = testWallpaper("picked", "other")
        val current = MutableStateFlow<Wallpaper?>(picked)
        every { wallpapers.displayedWallpaper(StaticScreen.HOME) } returns current
        coEvery { albums.removeWallpaper(picked.id) } returns picked
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.currentHomeWallpaper.collect() }
        runCurrent()
        assertEquals(picked, viewModel.currentHomeWallpaper.value)
        viewModel.removeCurrentWallpaper(picked, WallpaperMode.STATIC)
        advanceUntilIdle()
        current.value = null
        runCurrent()
        assertEquals(picked, viewModel.removedWallpaper.value)
        assertEquals(null, viewModel.currentHomeWallpaper.value)
        verify(exactly = 0) { actions.change(any()) }
    }

    @Test
    fun `preview keeps an explicitly removed wallpaper until its replacement is applied`() = runTest {
        val shown = testWallpaper("shown", "old")
        val current = MutableStateFlow<Wallpaper?>(shown)
        val removal = CompletableDeferred<Wallpaper>()
        coEvery { albums.removeWallpaper(shown.id) } coAnswers { removal.await() }
        every { wallpapers.displayedWallpaper(StaticScreen.HOME) } returns current
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.currentHomeWallpaper.collect() }
        runCurrent()

        viewModel.removeCurrentWallpaper(shown, WallpaperMode.STATIC)
        runCurrent()
        current.value = null
        runCurrent()
        assertEquals(shown, viewModel.currentHomeWallpaper.value)
        removal.complete(shown)
        advanceUntilIdle()
        verify(exactly = 1) { actions.change(ScreenType.HOME) }
        assertEquals(shown, viewModel.currentHomeWallpaper.value)

        current.value = testWallpaper("next", "old")
        runCurrent()
        assertEquals("next", viewModel.currentHomeWallpaper.value?.id)
    }

    @Test
    fun `deleting the manual source elsewhere clears its preview even with a scheduled album`() = runTest {
        val shown = testWallpaper("shown", "manual")
        val current = MutableStateFlow<Wallpaper?>(shown)
        every { wallpapers.displayedWallpaper(StaticScreen.HOME) } returns current
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.currentHomeWallpaper.collect() }
        runCurrent()
        assertEquals(shown, viewModel.currentHomeWallpaper.value)

        current.value = null
        runCurrent()
        assertEquals(null, viewModel.currentHomeWallpaper.value)
        viewModel.removeCurrentWallpaper(shown, WallpaperMode.STATIC)
        advanceUntilIdle()
        coVerify(exactly = 0) { albums.removeWallpaper(any()) }
    }

    @Test
    fun `overlapping removals each request a replacement after their image disappears`() = runTest {
        stored.value = stored.value.copy(lockEnabled = true, lockAlbumId = "other")
        val home = testWallpaper("home", "old")
        val lock = testWallpaper("lock", "other")
        val homeCurrent = MutableStateFlow<Wallpaper?>(home)
        val lockCurrent = MutableStateFlow<Wallpaper?>(lock)
        val homeRemoval = CompletableDeferred<Wallpaper>()
        val lockRemoval = CompletableDeferred<Wallpaper>()
        every { wallpapers.displayedWallpaper(StaticScreen.HOME) } returns homeCurrent
        every { wallpapers.displayedWallpaper(StaticScreen.LOCK) } returns lockCurrent
        coEvery { albums.removeWallpaper(home.id) } coAnswers { homeRemoval.await() }
        coEvery { albums.removeWallpaper(lock.id) } coAnswers { lockRemoval.await() }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.currentHomeWallpaper.collect() }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.currentLockWallpaper.collect() }
        runCurrent()

        viewModel.removeCurrentWallpaper(home, WallpaperMode.STATIC)
        viewModel.removeCurrentWallpaper(lock, WallpaperMode.STATIC)
        runCurrent()
        homeCurrent.value = null
        runCurrent()
        homeRemoval.complete(home)
        runCurrent()
        viewModel.dismissRemovedWallpaper()
        lockCurrent.value = null
        runCurrent()
        lockRemoval.complete(lock)
        advanceUntilIdle()

        verifySequence {
            actions.change(ScreenType.HOME)
            actions.change(ScreenType.LOCK)
        }
    }

    @Test
    fun `removing a wallpaper replaces it only on the screens that show it`() = runTest {
        stored.value = stored.value.copy(lockEnabled = true, lockAlbumId = "old")
        val shown = testWallpaper("shown", "manual")
        val lockCurrent = MutableStateFlow<Wallpaper?>(testWallpaper("other", "old"))
        every { wallpapers.displayedWallpaper(StaticScreen.HOME) } returns flowOf(shown)
        every { wallpapers.displayedWallpaper(StaticScreen.LOCK) } returns lockCurrent
        coEvery { albums.removeWallpaper("shown") } returns shown
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.currentHomeWallpaper.collect() }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.currentLockWallpaper.collect() }
        runCurrent()

        viewModel.removeCurrentWallpaper(shown, WallpaperMode.STATIC)
        advanceUntilIdle()
        verify { actions.change(ScreenType.HOME) }
        assertEquals(shown, viewModel.removedWallpaper.value)

        lockCurrent.value = shown
        runCurrent()
        viewModel.removeCurrentWallpaper(shown, WallpaperMode.STATIC)
        advanceUntilIdle()
        verify { actions.change(ScreenType.BOTH) }
    }

    @Test
    fun `paused live removal advances only live and clears the missing preview`() = runTest {
        val shown = testWallpaper("shown", "old")
        val current = MutableStateFlow<Wallpaper?>(shown)
        stored.value = stored.value.copy(liveAlbumId = "old", enableChanger = false)
        mode.value = WallpaperMode.LIVE
        every { wallpapers.getCurrentWallpaperFlow("old", ScreenType.LIVE) } returns current
        val removal = CompletableDeferred<Wallpaper>()
        coEvery { albums.removeWallpaper(shown.id) } coAnswers { removal.await() }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.currentLiveWallpaper.collect() }
        runCurrent()
        assertEquals(shown, viewModel.currentLiveWallpaper.value)

        viewModel.removeCurrentWallpaper(shown, WallpaperMode.LIVE)
        runCurrent()
        current.value = null
        runCurrent()
        assertEquals(null, viewModel.currentLiveWallpaper.value)
        removal.complete(shown)
        advanceUntilIdle()
        assertEquals(shown, viewModel.removedWallpaper.value)
        verifySequence { actions.change(ScreenType.LIVE) }
    }

    @Test
    fun `live preview and removal follow the selected album and mode`() = runTest {
        val shown = testWallpaper("shown", "old")
        stored.value = stored.value.copy(liveAlbumId = "old")
        mode.value = WallpaperMode.LIVE
        every { wallpapers.getCurrentWallpaperFlow("old", ScreenType.LIVE) } returns flowOf(shown)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.currentLiveWallpaper.collect() }
        runCurrent()
        stored.value = stored.value.copy(liveAlbumId = "new")
        runCurrent()
        assertEquals(null, viewModel.currentLiveWallpaper.value)
        viewModel.removeCurrentWallpaper(shown, WallpaperMode.LIVE)
        runCurrent()
        coVerify(exactly = 0) { albums.removeWallpaper(any()) }

        stored.value = stored.value.copy(liveAlbumId = "old")
        runCurrent()
        val removal = CompletableDeferred<Wallpaper>()
        coEvery { albums.removeWallpaper(shown.id) } coAnswers { removal.await() }
        viewModel.removeCurrentWallpaper(shown, WallpaperMode.LIVE)
        runCurrent()
        mode.value = WallpaperMode.STATIC
        runCurrent()
        assertEquals(null, viewModel.currentLiveWallpaper.value)
        removal.complete(shown)
        advanceUntilIdle()
        assertEquals(shown, viewModel.removedWallpaper.value)
        verify(exactly = 0) { actions.change(any()) }
    }

    @Test
    fun `a failed write is logged and the next one still runs`() = runTest {
        val failure = IOException("Disk full")
        coEvery { coordinator.reconcileOnOpen() } throws failure
        coEvery { coordinator.selectAlbum(any(), any()) } throws failure
        coEvery { coordinator.setChangerEnabled(any()) } throws failure
        coEvery { coordinator.updateScheduleSettings(any()) } throws failure
        val viewModel = HomeViewModel(albums, settings, wallpapers, coordinator, actions, mockk())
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
