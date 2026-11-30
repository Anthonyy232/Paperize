package com.anthonyla.paperize.service

import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.service.livewallpaper.PaperizeLiveWallpaperService
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeService
import com.anthonyla.paperize.service.worker.WallpaperScheduler
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsCoordinatorTest {
    private val settings = mockk<SettingsRepository>()
    private val scheduler = mockk<WallpaperScheduler>(relaxed = true)
    private val albums = mockk<AlbumRepository>(relaxed = true)
    private var mode = WallpaperMode.STATIC
    private val history = mutableListOf<ScheduleSettings>()
    private val stored get() = history.last()
    private val coordinator = SettingsCoordinator(mockk(), settings, mockk(), albums, scheduler)

    @Before fun setUp() {
        mockkObject(WallpaperChangeService.Companion, PaperizeLiveWallpaperService.Companion)
        every { WallpaperChangeService.changeWallpaper(any(), any()) } just Runs
        every { PaperizeLiveWallpaperService.isActive(any()) } returns false
        coEvery { settings.getWallpaperMode() } answers { mode }
        coEvery { settings.getScheduleSettings() } answers { stored }
        coEvery { settings.updateScheduleSettings(any()) } answers {
            history += firstArg<(ScheduleSettings) -> ScheduleSettings>()(stored)
            stored
        }
    }

    @After fun tearDown() = unmockkAll()

    @Test fun `deselecting the last album stops rotation in the same edit`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "home", lockAlbumId = "lock")
        coordinator.selectAlbum(ScreenType.LOCK, null)
        assertTrue(stored.isRotating(mode))

        coordinator.selectAlbum(ScreenType.HOME, null)
        assertEquals(ScheduleSettings(homeEnabled = true, lockEnabled = true), stored)
        assertTrue(history.none { it.enableChanger && it.activeScreens(mode).isEmpty() })
        verify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }
    }

    @Test fun `enabling a screen that has no album yet keeps the first screen rotating`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        coordinator.updateScheduleSettings { it.copy(lockEnabled = true) }
        assertTrue(stored.isRotating(mode))
        assertEquals(setOf(ScreenType.HOME), stored.activeScreens(mode))
        verify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }
    }

    @Test fun `turning off the only screen with an album stops rotation for good`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "a")
        coordinator.updateScheduleSettings { it.copy(homeEnabled = false) }
        assertEquals(ScheduleSettings(lockEnabled = true), stored)
        verify { scheduler.updateSchedules(stored, mode) }

        coordinator.selectAlbum(ScreenType.LOCK, "b")
        assertFalse(stored.isRotating(mode))
        verify(exactly = 0) { WallpaperChangeService.changeWallpaper(any(), any()) }
    }

    @Test fun `an edit restarts the countdowns of exactly the screens whose interval it changes`() = runTest {
        val separate = ScheduleSettings(
            enableChanger = true, separateSchedules = true, homeEnabled = true, lockEnabled = true,
            homeAlbumId = "a", lockAlbumId = "b", homeIntervalMinutes = 30, lockIntervalMinutes = 90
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
            Triple(combined, emptySet()) { it.copy(lockEnabled = false) }
        ).forEach { (initial, restarted, edit) ->
            history += initial
            coordinator.updateScheduleSettings(edit)
            verify { scheduler.updateSchedules(stored, mode, resetCountdowns = restarted) }
        }
    }

    @Test fun `turning off one screen clears only its own album`() = runTest {
        val initial = ScheduleSettings(homeEnabled = true, lockEnabled = true, homeAlbumId = "home", lockAlbumId = "lock")
        history += initial
        coordinator.updateScheduleSettings { it.copy(homeEnabled = false) }
        assertEquals(initial.copy(homeEnabled = false, homeAlbumId = null), stored)
    }

    @Test fun `an edit waits until the one before it is scheduled`() = runTest {
        val initial = ScheduleSettings(homeEnabled = true, homeAlbumId = "old")
        history += initial
        val firstSaved = CompletableDeferred<Unit>()
        val scheduled = mutableListOf<ScheduleSettings>()
        coEvery { settings.updateScheduleSettings(any()) } coAnswers {
            val updated = firstArg<(ScheduleSettings) -> ScheduleSettings>()(stored)
            history += updated
            firstSaved.await()
            updated
        }
        every { scheduler.updateSchedules(any(), any(), any(), any(), any()) } answers { scheduled += firstArg<ScheduleSettings>() }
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

    @Test fun `a manual change does not bring back a job stopped meanwhile`() = runTest {
        resetDuringEdit { it.copy(enableChanger = false) }
        verify(exactly = 0) { scheduler.scheduleWallpaperChange(any(), any(), any(), any(), any()) }
    }

    @Test fun `a manual change resets the job to an interval edited meanwhile`() = runTest {
        resetDuringEdit { it.copy(homeIntervalMinutes = 45) }
        verify(exactly = 1) { scheduler.scheduleWallpaperChange(any(), any(), any(), any(), any()) }
        verify { scheduler.scheduleWallpaperChange(ScreenType.HOME, 45, resetInterval = true) }
    }

    private fun TestScope.resetDuringEdit(edit: (ScheduleSettings) -> ScheduleSettings) {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a", homeIntervalMinutes = 30)
        every { scheduler.resetAfterManualChange(any(), any(), any()) } answers { callOriginal() }
        val saving = CompletableDeferred<Unit>()
        coEvery { settings.updateScheduleSettings(any()) } coAnswers {
            saving.await()
            history += firstArg<(ScheduleSettings) -> ScheduleSettings>()(stored)
            stored
        }
        launch { coordinator.updateScheduleSettings(edit) }
        launch { coordinator.resetAfterManualChange(ScreenType.HOME) }
        runCurrent()
        saving.complete(Unit)
        advanceUntilIdle()
        verify(exactly = 1) { scheduler.resetAfterManualChange(any(), any(), any()) }
    }

    @Test fun `leaving mid-edit still stops the jobs it turned off`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        lateinit var job: Job
        coEvery { settings.updateScheduleSettings(any()) } coAnswers {
            history += firstArg<(ScheduleSettings) -> ScheduleSettings>()(stored)
            job.cancel()
            currentCoroutineContext().ensureActive()
            stored
        }
        job = launch { coordinator.setChangerEnabled(false) }
        job.join()
        assertFalse(stored.enableChanger)
        verify { scheduler.updateSchedules(stored, mode, onlyIfNotScheduled = true, runNewJobsNow = true) }
    }

    @Test fun `turning the changer on with nothing to rotate leaves it off`() = runTest {
        history += ScheduleSettings(homeEnabled = true, lockEnabled = true)
        coordinator.setChangerEnabled(true)
        assertFalse(stored.enableChanger)
        coordinator.selectAlbum(ScreenType.HOME, "a")
        assertFalse(stored.isRotating(mode))
    }

    @Test fun `only turning the changer on runs its new jobs at once`() = runTest {
        history += ScheduleSettings(homeEnabled = true, lockEnabled = true, homeAlbumId = "a")
        coordinator.setChangerEnabled(true)
        verify { scheduler.updateSchedules(stored, mode, onlyIfNotScheduled = true, runNewJobsNow = true) }

        coordinator.selectAlbum(ScreenType.LOCK, "b")
        coordinator.updateScheduleSettings { it.copy(separateSchedules = true) }
        coordinator.selectAlbum(ScreenType.HOME, null)
        verify(exactly = 1) { scheduler.updateSchedules(any(), any(), any(), runNewJobsNow = true, resetCountdowns = any()) }
    }

    @Test fun `selecting the first of two albums changes only that screen`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true)
        coordinator.selectAlbum(ScreenType.LOCK, "a")
        verify(exactly = 1) { WallpaperChangeService.changeWallpaper(any(), any()) }
        verify { WallpaperChangeService.changeWallpaper(any(), ScreenType.LOCK) }
    }

    @Test fun `selecting an album reschedules and changes the screens it now shares`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "a", lockAlbumId = "b")
        coordinator.selectAlbum(ScreenType.LOCK, "a")
        assertEquals("a", stored.lockAlbumId)
        verify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }
        verify { WallpaperChangeService.changeWallpaper(any(), ScreenType.BOTH) }
    }

    @Test fun `replaced live wallpaper clears the album and stops rotation in one edit`() = runTest {
        mode = WallpaperMode.LIVE
        val initial = ScheduleSettings(enableChanger = true, liveAlbumId = "live")
        history += initial
        coordinator.reconcileOnOpen()
        assertEquals(listOf(initial, initial.copy(enableChanger = false, liveAlbumId = null)), history)
        verify { scheduler.updateSchedules(stored, WallpaperMode.LIVE, onlyIfNotScheduled = true) }
    }

    @Test fun `opening the app schedules missing jobs without changing a wallpaper`() = runTest {
        val initial = ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "a")
        history += initial
        coordinator.reconcileOnOpen()
        assertEquals(initial, stored)
        verify { scheduler.updateSchedules(initial, mode, onlyIfNotScheduled = true, runNewJobsNow = false) }
        verify(exactly = 0) { WallpaperChangeService.changeWallpaper(any(), any()) }
    }

    @Test fun `opening the app turns off a changer that has nothing to rotate`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true)
        coordinator.reconcileOnOpen()
        assertFalse(stored.enableChanger)
    }

    @Test fun `deleting the selected album clears it before deletion and stops rotation`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "a", lockAlbumId = "a")
        val cleared = ScheduleSettings(homeEnabled = true, lockEnabled = true)
        coEvery { albums.deleteAlbum("a") } answers { assertEquals(cleared, stored) }
        coordinator.deleteAlbum("a")
        assertEquals(cleared, stored)
        coVerify { albums.deleteAlbum("a") }
        verify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }
    }

    @Test fun `deleting an album one screen uses keeps the other screen rotating`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "a", lockAlbumId = "b")
        coordinator.deleteAlbum("a")
        assertTrue(stored.isRotating(mode))
        assertEquals(setOf(ScreenType.LOCK), stored.activeScreens(mode))
        verify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }
    }

    @Test fun `an empty album leaves only the screens that still have it`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "new", lockAlbumId = "b", homeIntervalMinutes = 75)
        val initial = stored
        coordinator.clearEmptyAlbums(setOf("old"))
        assertEquals(initial, stored)
        verify(exactly = 0) { scheduler.updateSchedules(any(), any(), any(), any(), any()) }

        coordinator.clearEmptyAlbums(setOf("new"))
        assertEquals(initial.copy(homeAlbumId = null), stored)
        verify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }

        coordinator.clearEmptyAlbums(setOf("b"))
        assertEquals(initial.copy(homeAlbumId = null, lockAlbumId = null, enableChanger = false), stored)
        verify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }
    }

    @Test fun `deleting an unselected album leaves settings and schedules alone`() = runTest {
        val initial = ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        history += initial
        coordinator.deleteAlbum("b")
        assertEquals(initial, stored)
        coVerify { albums.deleteAlbum("b") }
        verify(exactly = 0) { scheduler.updateSchedules(any(), any(), any(), any(), any()) }
    }

    @Test fun `leaving mid-deletion still deletes the album it unselected`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        var deleted = false
        coEvery { albums.deleteAlbum("a") } coAnswers {
            currentCoroutineContext().ensureActive()
            deleted = true
        }
        lateinit var job: Job
        every { scheduler.updateSchedules(any(), any(), any(), any(), any()) } answers { job.cancel() }
        job = launch { coordinator.deleteAlbum("a") }
        job.join()
        assertNull(stored.homeAlbumId)
        assertTrue(deleted)
    }

    @Test fun `switching mode stops rotation before deleting and clears the schedule after`() = runTest {
        val initial = ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        history += initial
        coEvery { albums.deleteAllAlbums() } answers { assertEquals(initial.copy(enableChanger = false), stored) }
        coEvery { settings.updateWallpaperMode(any()) } just Runs
        coordinator.resetData(WallpaperMode.LIVE)
        assertEquals(ScheduleSettings(), stored)
        coVerifyOrder {
            scheduler.cancelAll()
            albums.deleteAllAlbums()
            settings.updateWallpaperMode(WallpaperMode.LIVE)
        }
    }

    @Test fun `failed deletion keeps schedule settings and mode`() = runTest {
        val initial = ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        history += initial
        coEvery { albums.deleteAllAlbums() } throws IllegalStateException("Database unavailable")
        assertTrue(runCatching { coordinator.resetData(WallpaperMode.LIVE) }.exceptionOrNull() is IllegalStateException)
        assertEquals(initial.copy(enableChanger = false), stored)
        coVerify(exactly = 0) { settings.updateWallpaperMode(any()) }
    }

    @Test fun `resetting everything clears all settings`() = runTest {
        history += ScheduleSettings()
        coEvery { settings.clearAllSettings() } just Runs
        coordinator.resetData(mode = null)
        coVerify(exactly = 1) { settings.clearAllSettings() }
    }

    @Test fun `leaving mid-reset still finishes it`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        coEvery { albums.deleteAllAlbums() } coAnswers { currentCoroutineContext().ensureActive() }
        coEvery { settings.updateWallpaperMode(WallpaperMode.LIVE) } just Runs
        lateinit var job: Job
        every { scheduler.cancelAll() } answers { job.cancel() }
        job = launch { coordinator.resetData(WallpaperMode.LIVE) }
        job.join()
        assertEquals(ScheduleSettings(), stored)
        coVerify { settings.updateWallpaperMode(WallpaperMode.LIVE) }
    }
}
