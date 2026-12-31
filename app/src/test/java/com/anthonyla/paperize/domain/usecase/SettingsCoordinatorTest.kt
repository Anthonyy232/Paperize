package com.anthonyla.paperize.domain.usecase

import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.PlaybackOrder
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.WallpaperFrame
import com.anthonyla.paperize.domain.platform.RotationScheduler
import com.anthonyla.paperize.domain.platform.ScheduleUpdate
import com.anthonyla.paperize.domain.platform.WallpaperActions
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.testWallpaper
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsCoordinatorTest {
    private val settings = mockk<SettingsRepository>()
    private val scheduler = mockk<RotationScheduler>(relaxed = true)
    private val albums = mockk<AlbumRepository>(relaxed = true)
    private val actions = mockk<WallpaperActions>(relaxed = true)
    private var mode = WallpaperMode.STATIC
    private val history = mutableListOf<ScheduleSettings>()
    private val stored
        get() = history.last()

    private val wallpapers = mockk<WallpaperRepository>(relaxed = true)
    private val coordinator = SettingsCoordinator(settings, albums, scheduler, actions, wallpapers)

    @Before
    fun setUp() {
        coEvery { settings.getWallpaperMode() } answers { mode }
        coEvery { settings.getScheduleSettings() } answers { stored }
        coEvery { settings.updateScheduleSettings(any()) } answers
            {
                history += firstArg<(ScheduleSettings) -> ScheduleSettings>()(stored)
                stored
            }
    }

    @Test
    fun pickingInThePausedLiveAlbumRestoresThePhotoWithoutAdvancingOrResuming() = runTest {
        mode = WallpaperMode.LIVE
        val paused = ScheduleSettings(liveAlbumId = "a", enableChanger = false)
        history += paused
        coEvery { wallpapers.getWallpaperById("picked") } returns testWallpaper("picked", "a")
        every { actions.isLiveWallpaperActive() } returns true

        val frame = WallpaperFrame(0.25f, 1f, 2f)
        assertFalse(coordinator.selectLiveWallpaper("picked", startSequenceHere = true, frame = frame))

        assertEquals(paused, stored)
        coVerifyOrder {
            wallpapers.startSequenceAfter("a", ScreenType.LIVE, "picked", PlaybackOrder.Album, frame)
            actions.reloadLiveWallpaper()
        }
        verify(exactly = 0) { actions.change(any()) }
    }

    @Test
    fun firstLivePickSelectsItsAlbumWithoutStartingRotation() = runTest {
        mode = WallpaperMode.LIVE
        history += ScheduleSettings()
        coEvery { wallpapers.getWallpaperById("picked") } returns testWallpaper("picked", "a")

        coordinator.selectLiveWallpaper("picked", startSequenceHere = false)

        assertEquals(ScheduleSettings(liveAlbumId = "a"), stored)
        coVerify { wallpapers.recordAppliedAndSkip("a", ScreenType.LIVE, "picked", PlaybackOrder.Album) }
    }

    @Test
    fun pickingAnotherAlbumSavesThePhotoBeforeThePickerOrEngineReadsIt() = runTest {
        mode = WallpaperMode.LIVE
        history += ScheduleSettings(liveAlbumId = "old", enableChanger = true, shuffleEnabled = true)
        coEvery { wallpapers.getWallpaperById("picked") } returns testWallpaper("picked", "new")
        every { actions.isLiveWallpaperActive() } returns false

        assertTrue(coordinator.selectLiveWallpaper("picked", startSequenceHere = false))

        assertEquals("new", stored.liveAlbumId)
        assertTrue(stored.enableChanger)
        coVerifyOrder {
            wallpapers.recordAppliedAndSkip("new", ScreenType.LIVE, "picked", PlaybackOrder.Shuffle)
            settings.updateScheduleSettings(any())
            scheduler.updateSchedules(stored, mode, ScheduleUpdate.Edit(setOf(ScreenType.LIVE)))
        }
    }

    @Test
    fun rotationTogglePreservesConfiguredAlbumsAndIntervals() = runTest {
        val initial = ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        history += initial
        coordinator.toggleChanger()
        assertEquals(initial.copy(enableChanger = false), stored)
        coordinator.toggleChanger()
        assertEquals(initial, stored)
    }

    @Test
    fun `only visible changes reapply the affected screens`() = runTest {
        history +=
            ScheduleSettings(
                enableChanger = true,
                homeEnabled = true,
                lockEnabled = true,
                homeAlbumId = "a",
                lockAlbumId = "a",
            )
        coordinator.updateScheduleSettings { it.copy(blurFitBackground = true) }
        coordinator.updateScheduleSettings { it.copy(lockEffects = it.lockEffects.copy(blurPercentage = 20)) }
        verify(exactly = 0) { actions.reapplyEffects(any()) }
        coordinator.updateScheduleSettings { it.copy(lockEffects = it.lockEffects.copy(enableBlur = true)) }
        coordinator.updateScheduleSettings { it.copy(homeScrollingEnabled = true) }
        coordinator.updateScheduleSettings { it.copy(scalingType = ScalingType.FIT) }
        coordinator.updateScheduleSettings { it.copy(homeScrollingEnabled = false) }
        coordinator.updateScheduleSettings { it.copy(blurFitBackground = false) }
        verify(exactly = 1) { actions.reapplyEffects(ScreenType.LOCK) }
        verify(exactly = 1) { actions.reapplyEffects(ScreenType.HOME) }
        verify(exactly = 2) { actions.reapplyEffects(ScreenType.BOTH) }
    }

    @Test
    fun `deselecting the last album stops rotation in the same edit`() = runTest {
        history +=
            ScheduleSettings(
                enableChanger = true,
                homeEnabled = true,
                lockEnabled = true,
                homeAlbumId = "home",
                lockAlbumId = "lock",
            )
        coordinator.selectAlbum(ScreenType.LOCK, null)
        assertTrue(stored.isRotating(mode))

        coordinator.selectAlbum(ScreenType.HOME, null)
        assertEquals(ScheduleSettings(homeEnabled = true, lockEnabled = true), stored)
        assertTrue(history.none { it.enableChanger && it.activeScreens(mode).isEmpty() })
        verify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }
    }

    @Test
    fun `switching screens remembers each album without restarting rotation`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "a")
        coordinator.updateScheduleSettings { it.copy(homeEnabled = false) }
        assertFalse(stored.enableChanger)
        assertNull(stored.albumId(ScreenType.HOME))
        verify { scheduler.updateSchedules(stored, mode) }

        coordinator.selectAlbum(ScreenType.LOCK, "b")
        coordinator.updateScheduleSettings { it.copy(homeEnabled = true, lockEnabled = false) }
        assertEquals("a", stored.albumId(ScreenType.HOME))
        assertNull(stored.albumId(ScreenType.LOCK))
        coordinator.updateScheduleSettings { it.copy(lockEnabled = true) }
        assertEquals("b", stored.albumId(ScreenType.LOCK))
        assertFalse(stored.isRotating(mode))
        verify(exactly = 0) { actions.change(any()) }
    }

    @Test
    fun `an edit restarts the countdowns of exactly the screens whose interval it changes`() = runTest {
        val separate =
            ScheduleSettings(
                enableChanger = true,
                separateSchedules = true,
                homeEnabled = true,
                lockEnabled = true,
                homeAlbumId = "a",
                lockAlbumId = "b",
                homeIntervalMinutes = 30,
                lockIntervalMinutes = 90,
            )
        val combined = separate.copy(separateSchedules = false)
        val home = setOf(ScreenType.HOME, ScreenType.BOTH)
        val lock = setOf(ScreenType.LOCK)
        listOf<Triple<ScheduleSettings, Set<ScreenType>, (ScheduleSettings) -> ScheduleSettings>>(
                Triple(separate, home) { it.copy(homeIntervalMinutes = 15) },
                Triple(separate, lock) { it.copy(lockIntervalMinutes = 15) },
                Triple(combined, home + lock) { it.copy(homeIntervalMinutes = 15, lockIntervalMinutes = 15) },
                Triple(combined, lock) { it.copy(separateSchedules = true) },
                Triple(separate, lock) { it.copy(separateSchedules = false) },
                Triple(separate, setOf(ScreenType.LIVE)) { it.copy(liveIntervalMinutes = 15) },
                Triple(combined, emptySet()) { it.copy(lockEnabled = false) },
            )
            .forEach { (initial, restarted, edit) ->
                history += initial
                coordinator.updateScheduleSettings(edit)
                verify { scheduler.updateSchedules(stored, mode, ScheduleUpdate.Edit(restarted)) }
            }
    }

    @Test
    fun `an edit waits until the one before it is scheduled`() = runTest {
        val initial = ScheduleSettings(homeEnabled = true, homeAlbumId = "old")
        history += initial
        val firstSaved = CompletableDeferred<Unit>()
        val scheduled = mutableListOf<ScheduleSettings>()
        coEvery { settings.updateScheduleSettings(any()) } coAnswers
            {
                val updated = firstArg<(ScheduleSettings) -> ScheduleSettings>()(stored)
                history += updated
                firstSaved.await()
                updated
            }
        every { scheduler.updateSchedules(any(), any(), any()) } answers { scheduled += firstArg<ScheduleSettings>() }
        launch { coordinator.reconcileOnOpen() }
        launch { coordinator.updateScheduleSettings { it.copy(homeIntervalMinutes = 45) } }
        launch { coordinator.setChangerEnabled(true) }
        launch { coordinator.selectAlbum(ScreenType.HOME, "new") }
        runCurrent()
        assertEquals(listOf(initial, initial), history)

        firstSaved.complete(Unit)
        advanceUntilIdle()
        assertEquals(initial.copy(enableChanger = true, homeAlbumId = "new", homeIntervalMinutes = 45), stored)
        assertEquals(history.drop(1), scheduled)
    }

    @Test
    fun `a manual change resets schedules with the settings edited meanwhile`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        val saving = CompletableDeferred<Unit>()
        coEvery { settings.updateScheduleSettings(any()) } coAnswers
            {
                saving.await()
                history += firstArg<(ScheduleSettings) -> ScheduleSettings>()(stored)
                stored
            }
        launch { coordinator.updateScheduleSettings { it.copy(enableChanger = false) } }
        launch { coordinator.resetAfterManualChange(ScreenType.HOME) }
        runCurrent()
        saving.complete(Unit)
        advanceUntilIdle()

        assertFalse(stored.enableChanger)
        verify(exactly = 1) { scheduler.resetAfterManualChange(any(), any(), any()) }
        verify { scheduler.resetAfterManualChange(ScreenType.HOME, stored, mode) }
    }

    @Test
    fun `leaving mid-edit still stops the jobs it turned off`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        lateinit var job: Job
        coEvery { settings.updateScheduleSettings(any()) } coAnswers
            {
                history += firstArg<(ScheduleSettings) -> ScheduleSettings>()(stored)
                job.cancel()
                currentCoroutineContext().ensureActive()
                stored
            }
        job = launch { coordinator.setChangerEnabled(false) }
        job.join()
        assertFalse(stored.enableChanger)
        verify { scheduler.updateSchedules(stored, mode, ScheduleUpdate.ChangerToggled) }
    }

    @Test
    fun `turning the changer on with nothing to rotate leaves it off`() = runTest {
        history += ScheduleSettings(homeEnabled = true, lockEnabled = true)
        coordinator.setChangerEnabled(true)
        assertFalse(stored.enableChanger)
        coordinator.selectAlbum(ScreenType.HOME, "a")
        assertFalse(stored.isRotating(mode))
    }

    @Test
    fun `only turning the changer on runs its new jobs at once`() = runTest {
        history += ScheduleSettings(homeEnabled = true, lockEnabled = true, homeAlbumId = "a")
        coordinator.setChangerEnabled(true)
        verify { scheduler.updateSchedules(stored, mode, ScheduleUpdate.ChangerToggled) }

        coordinator.selectAlbum(ScreenType.LOCK, "b")
        coordinator.updateScheduleSettings { it.copy(separateSchedules = true) }
        coordinator.selectAlbum(ScreenType.HOME, null)
        verify(exactly = 1) { scheduler.updateSchedules(any(), any(), ScheduleUpdate.ChangerToggled) }
    }

    @Test
    fun `selecting the first of two albums changes only that screen`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true)
        coordinator.selectAlbum(ScreenType.LOCK, "a")
        verify(exactly = 1) { actions.change(any()) }
        verify { actions.change(ScreenType.LOCK) }
    }

    @Test
    fun `selecting an album reschedules and changes the screens it now shares`() = runTest {
        history +=
            ScheduleSettings(
                enableChanger = true,
                homeEnabled = true,
                lockEnabled = true,
                homeAlbumId = "a",
                lockAlbumId = "b",
            )
        coordinator.selectAlbum(ScreenType.LOCK, "a")
        assertEquals("a", stored.lockAlbumId)
        verify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }
        verify { actions.change(ScreenType.BOTH) }
    }

    @Test
    fun `replaced live wallpaper clears the album and stops rotation in one edit`() = runTest {
        mode = WallpaperMode.LIVE
        val initial = ScheduleSettings(enableChanger = true, liveAlbumId = "live")
        history += initial
        coordinator.reconcileOnOpen()
        assertEquals(listOf(initial, initial.copy(enableChanger = false, liveAlbumId = null)), history)
        verify { scheduler.updateSchedules(stored, WallpaperMode.LIVE, ScheduleUpdate.Resume) }
    }

    @Test
    fun `opening the app schedules missing jobs without changing a wallpaper`() = runTest {
        val initial = ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "a")
        history += initial
        coordinator.reconcileOnOpen()
        assertEquals(initial, stored)
        verify { scheduler.updateSchedules(initial, mode, ScheduleUpdate.Resume) }
        verify(exactly = 0) { actions.change(any()) }
    }

    @Test
    fun `deleting an album clears active and disabled selections before deletion`() = runTest {
        history +=
            ScheduleSettings(
                enableChanger = true,
                homeEnabled = true,
                lockEnabled = false,
                homeAlbumId = "a",
                lockAlbumId = "a",
            )
        val cleared = ScheduleSettings(homeEnabled = true)
        coEvery { albums.deleteAlbum("a") } answers { assertEquals(cleared, stored) }
        coordinator.deleteAlbum("a")
        assertEquals(cleared, stored)
        coVerify { albums.deleteAlbum("a") }
        verify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }
    }

    @Test
    fun `an empty album leaves only the screens that still have it`() = runTest {
        history +=
            ScheduleSettings(
                enableChanger = true,
                homeEnabled = true,
                lockEnabled = true,
                homeAlbumId = "new",
                lockAlbumId = "b",
                homeIntervalMinutes = 75,
            )
        val initial = stored
        coordinator.clearEmptyAlbums(setOf("old"))
        assertEquals(initial, stored)
        verify(exactly = 0) { scheduler.updateSchedules(any(), any(), any()) }

        coordinator.clearEmptyAlbums(setOf("new"))
        assertEquals(initial.copy(homeAlbumId = null), stored)
        verify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }

        coordinator.clearEmptyAlbums(setOf("b"))
        assertEquals(initial.copy(homeAlbumId = null, lockAlbumId = null, enableChanger = false), stored)
        verify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }
    }

    @Test
    fun `deleting an unselected album leaves settings and schedules alone`() = runTest {
        val initial = ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        history += initial
        coordinator.deleteAlbum("b")
        assertEquals(initial, stored)
        coVerify { albums.deleteAlbum("b") }
        verify(exactly = 0) { scheduler.updateSchedules(any(), any(), any()) }
    }

    @Test
    fun `switching mode stops rotation before deleting and clears the schedule after`() = runTest {
        val initial = ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        history += initial
        coEvery { albums.deleteAllAlbums() } answers { assertEquals(initial.copy(enableChanger = false), stored) }
        coEvery { settings.resetScheduleForMode(any()) } answers { history += ScheduleSettings() }
        coordinator.resetData(WallpaperMode.LIVE)
        assertEquals(ScheduleSettings(), stored)
        coVerifyOrder {
            scheduler.cancelAll()
            albums.deleteAllAlbums()
            settings.resetScheduleForMode(WallpaperMode.LIVE)
        }
    }

    @Test
    fun `failed deletion keeps schedule settings and mode`() = runTest {
        val initial = ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        history += initial
        coEvery { albums.deleteAllAlbums() } throws IllegalStateException("Database unavailable")
        assertTrue(runCatching { coordinator.resetData(WallpaperMode.LIVE) }.exceptionOrNull() is IllegalStateException)
        assertEquals(initial.copy(enableChanger = false), stored)
        coVerify(exactly = 0) { settings.resetScheduleForMode(any()) }
    }

    @Test
    fun `leaving mid-reset still finishes it`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        coEvery { albums.deleteAllAlbums() } coAnswers { currentCoroutineContext().ensureActive() }
        coEvery { settings.resetScheduleForMode(WallpaperMode.LIVE) } answers { history += ScheduleSettings() }
        lateinit var job: Job
        every { scheduler.cancelAll() } answers { job.cancel() }
        job = launch { coordinator.resetData(WallpaperMode.LIVE) }
        job.join()
        assertEquals(ScheduleSettings(), stored)
        coVerify { settings.resetScheduleForMode(WallpaperMode.LIVE) }
    }
}
