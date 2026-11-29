package com.anthonyla.paperize.service

import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.service.livewallpaper.PaperizeLiveWallpaperService
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeService
import com.anthonyla.paperize.service.worker.WallpaperScheduler
import io.mockk.*
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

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
        coEvery { settings.updateScheduleSettings(any<(ScheduleSettings) -> ScheduleSettings>()) } answers {
            history += firstArg<(ScheduleSettings) -> ScheduleSettings>()(stored)
            stored
        }
    }

    @After fun tearDown() = unmockkAll()

    @Test fun `deselecting the last album stops rotation in the same edit`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "home", lockAlbumId = "lock")
        coordinator.selectAlbum(ScreenType.LOCK, null)
        assertTrue(stored.enableChanger)

        coordinator.selectAlbum(ScreenType.HOME, null)
        assertEquals(ScheduleSettings(homeEnabled = true, lockEnabled = true), stored)
        assertTrue(history.none { it.enableChanger && it.activeScreens(mode).isEmpty() })
        coVerify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }
    }

    @Test fun `selecting an album reschedules and changes the screens it now shares`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "a", lockAlbumId = "b")
        coordinator.selectAlbum(ScreenType.LOCK, "a")
        assertEquals("a", stored.lockAlbumId)
        coVerify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }
        verify { WallpaperChangeService.changeWallpaper(any(), ScreenType.BOTH) }
    }

    @Test fun `replaced live wallpaper clears the album and stops rotation in one edit`() = runTest {
        mode = WallpaperMode.LIVE
        val initial = ScheduleSettings(enableChanger = true, liveAlbumId = "live")
        history += initial
        coordinator.disableIfLiveWallpaperReplaced()
        assertEquals(listOf(initial, initial.copy(enableChanger = false, liveAlbumId = null)), history)
        verify { scheduler.cancelAllWallpaperChanges() }
    }

    @Test fun `deleting the selected album clears it before deletion and stops rotation`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "a", lockAlbumId = "a")
        val cleared = ScheduleSettings(homeEnabled = true, lockEnabled = true)
        coEvery { albums.deleteAlbum("a") } answers { assertEquals(cleared, stored) }
        coordinator.deleteAlbum("a")
        assertEquals(cleared, stored)
        coVerify { albums.deleteAlbum("a") }
        coVerify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }
    }

    @Test fun `deleting an album one screen uses keeps the other screen rotating`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "a", lockAlbumId = "b")
        coordinator.deleteAlbum("a")
        assertTrue(stored.enableChanger)
        assertEquals(setOf(ScreenType.LOCK), stored.activeScreens(mode))
        coVerify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }
    }

    @Test fun `deleting an unselected album leaves settings and schedules alone`() = runTest {
        val initial = ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        history += initial
        coordinator.deleteAlbum("b")
        assertEquals(initial, stored)
        coVerify { albums.deleteAlbum("b") }
        coVerify(exactly = 0) { scheduler.updateSchedules(any(), any(), any()) }
    }
}
