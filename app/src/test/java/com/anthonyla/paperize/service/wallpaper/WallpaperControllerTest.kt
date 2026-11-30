package com.anthonyla.paperize.service.wallpaper

import android.app.WallpaperManager
import android.graphics.Bitmap
import android.util.Log
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.WallpaperEffects
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.domain.source.WallpaperRenderer
import com.anthonyla.paperize.domain.usecase.ChangeWallpaperUseCase
import com.anthonyla.paperize.service.LiveWallpaperReload
import com.anthonyla.paperize.testWallpaper
import io.mockk.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.IOException

class WallpaperControllerTest {
    private val manager = mockk<WallpaperManager>()
    private val repository = mockk<WallpaperRepository>(relaxed = true)
    private val renderer = mockk<WallpaperRenderer>()
    private val settingsRepository = mockk<SettingsRepository>(relaxed = true)
    private val controller = WallpaperController(
        manager, ChangeWallpaperUseCase(repository, renderer), settingsRepository, LiveWallpaperReload()
    )
    private val settings = ScheduleSettings(homeAlbumId = "album", lockAlbumId = "album")
    private val bitmap = mockk<Bitmap>(relaxed = true)
    private val lockBitmap = mockk<Bitmap>(relaxed = true)
    private val image = testWallpaper("image", "album")
    private val next = testWallpaper("next", "album")

    @Before fun setUp() {
        mockkStatic(Log::class)
        every { Log.e(any(), any(), any()) } returns 0
    }

    @After fun tearDown() = unmockkStatic(Log::class)

    @Test fun `matching screens use one write and commit both only after acceptance`() = runTest {
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME) } returns image
        coEvery { renderer.render(image, ScreenType.HOME, settings) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, 3) } returns 1
        assertEquals(WallpaperChangeOutcome(changed = true), controller.change(ScreenType.BOTH, settings))
        coVerifyOrder {
            manager.setBitmap(bitmap, null, true, 3)
            repository.setCurrentWallpaper("album", ScreenType.HOME, "image")
            repository.setCurrentWallpaper("album", ScreenType.LOCK, "image")
            bitmap.recycle()
        }
        coVerify(exactly = 0) { repository.restoreWallpaperToQueueFront(any(), any(), any()) }
    }

    @Test fun `platform rejection restores prepared item and releases bitmap`() = runTest {
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME) } returns image
        coEvery { renderer.render(image, ScreenType.HOME, settings) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, 1) } returns 0
        try { controller.change(ScreenType.HOME, settings); fail("Expected rejection") } catch (_: IOException) { }
        coVerify(exactly = 1) { repository.restoreWallpaperToQueueFront("album", ScreenType.HOME, "image") }
        coVerify(exactly = 0) { repository.setCurrentWallpaper(any(), any(), any()) }
        verify(exactly = 1) { bitmap.recycle() }
    }

    @Test fun `failed lock write preserves successful home commit`() = runTest {
        val scrolling = settings.copy(homeScrollingEnabled = true)
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME) } returns image
        coEvery { renderer.render(image, ScreenType.HOME, scrolling) } returns bitmap
        coEvery { renderer.render(image, ScreenType.LOCK, scrolling) } returns lockBitmap
        every { manager.setBitmap(bitmap, null, true, 1) } returns 1
        every { manager.setBitmap(lockBitmap, null, true, 2) } throws IOException("Rejected")
        try { controller.change(ScreenType.BOTH, scrolling); fail("Expected rejection") } catch (_: IOException) { }
        coVerify(exactly = 1) { repository.setCurrentWallpaper("album", ScreenType.HOME, "image") }
        coVerify(exactly = 0) { repository.setCurrentWallpaper("album", ScreenType.LOCK, any()) }
        coVerify(exactly = 0) { repository.restoreWallpaperToQueueFront(any(), any(), any()) }
        verify { bitmap.recycle(); lockBitmap.recycle() }
    }

    @Test fun `cancellation after platform acceptance still records the applied wallpaper`() = runTest {
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME) } returns image
        coEvery { renderer.render(image, ScreenType.HOME, settings) } returns bitmap
        lateinit var change: Job
        every { manager.setBitmap(bitmap, null, true, 1) } answers { change.cancel(); 1 }
        change = launch { controller.change(ScreenType.HOME, settings) }
        change.join()
        assertTrue(change.isCancelled)
        coVerify(exactly = 1) { repository.setCurrentWallpaper("album", ScreenType.HOME, "image") }
        coVerify(exactly = 0) { repository.restoreWallpaperToQueueFront(any(), any(), any()) }
        verify { bitmap.recycle() }
    }

    @Test fun `empty home album still changes lock and clears only the home selection`() = runTest {
        val active = settings.copy(lockAlbumId = "lock", enableChanger = true, homeEnabled = true, lockEnabled = true)
        val lock = testWallpaper("lock-image", "lock")
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME) } returns null
        coEvery { repository.getAndDequeueWallpaper("lock", ScreenType.LOCK) } returns lock
        coEvery { renderer.render(lock, ScreenType.LOCK, active) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, 2) } returns 1
        assertEquals(WallpaperChangeOutcome(changed = true, emptyAlbum = true), controller.change(ScreenType.BOTH, active))
        coVerify { settingsRepository.clearEmptyAlbumSelection("album", ScreenType.HOME) }
    }

    @Test fun `one change uses only the settings it was given`() = runTest {
        coEvery { settingsRepository.getScheduleSettings() } returns settings
        val given = settings.copy(shuffleEnabled = true, lockEffects = WallpaperEffects(enableDarken = true))
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME) } returnsMany listOf(null, image)
        coEvery { renderer.render(image, ScreenType.HOME, given) } returns bitmap
        coEvery { renderer.render(image, ScreenType.LOCK, given) } returns lockBitmap
        every { manager.setBitmap(any(), null, true, any()) } returns 1

        assertTrue(controller.change(ScreenType.BOTH, given).changed)

        verify { manager.setBitmap(bitmap, null, true, 1); manager.setBitmap(lockBitmap, null, true, 2) }
        coVerify { repository.ensureWallpaperQueue("album", ScreenType.HOME, true) }
        coVerify(exactly = 0) { repository.ensureWallpaperQueue(any(), any(), false) }
    }

    @Test fun `specific selection commits both screens without advancing a queue`() = runTest {
        coEvery { renderer.render(image, ScreenType.HOME, settings) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, 3) } returns 1
        controller.applySpecific(image, ScreenType.BOTH, settings, startSequenceHere = false)
        coVerify(exactly = 0) { repository.getAndDequeueWallpaper(any(), any()) }
        coVerify { repository.setCurrentWallpaper("album", ScreenType.HOME, "image") }
        coVerify { repository.setCurrentWallpaper("album", ScreenType.LOCK, "image") }
        coVerify(exactly = 0) { repository.startSequenceAfter(any(), any(), any()) }
        verify { bitmap.recycle() }
    }

    @Test fun `specific selection can continue the sequence on both screens`() = runTest {
        coEvery { renderer.render(image, ScreenType.HOME, settings) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, 3) } returns 1
        controller.applySpecific(image, ScreenType.BOTH, settings, startSequenceHere = true)
        coVerify { repository.startSequenceAfter("album", ScreenType.HOME, "image") }
        coVerify { repository.startSequenceAfter("album", ScreenType.LOCK, "image") }
    }

    @Test fun `reapplying a readable current image does not consume the next item`() = runTest {
        val given = settings.copy(adaptiveBrightness = true)
        every { repository.getCurrentWallpaperFlow("album", ScreenType.HOME) } returns flowOf(image)
        coEvery { renderer.render(image, ScreenType.HOME, given) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, 1) } returns 1
        assertTrue(controller.reapply(ScreenType.HOME, given).changed)
        coVerify(exactly = 0) { repository.getAndDequeueWallpaper(any(), any()) }
        coVerify(exactly = 0) { repository.setCurrentWallpaper(any(), any(), any()) }
        verify { bitmap.recycle() }
    }

    @Test fun `reapplying an unreadable current image applies the next one`() = runTest {
        every { repository.getCurrentWallpaperFlow("album", ScreenType.HOME) } returns flowOf(image)
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME) } returns next
        coEvery { renderer.render(image, ScreenType.HOME, settings) } returns null
        coEvery { renderer.render(next, ScreenType.HOME, settings) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, 1) } returns 1
        assertTrue(controller.reapply(ScreenType.HOME, settings).changed)
        coVerify { repository.setCurrentWallpaper("album", ScreenType.HOME, "next") }
    }

    @Test fun `failing to render one screen is logged and does not stop the other`() = runTest {
        val error = IllegalStateException("Effects failed")
        every { repository.getCurrentWallpaperFlow("album", any()) } returns flowOf(image)
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME) } returns next
        coEvery { renderer.render(image, ScreenType.HOME, settings) } throws error
        coEvery { renderer.render(next, ScreenType.HOME, settings) } returns bitmap
        coEvery { renderer.render(image, ScreenType.LOCK, settings) } returns lockBitmap
        every { manager.setBitmap(any(), null, true, any()) } returns 1
        controller.reapply(ScreenType.BOTH, settings)
        verify { manager.setBitmap(bitmap, null, true, 1); manager.setBitmap(lockBitmap, null, true, 2) }
        verify { Log.e(any(), any(), error) }
    }

    @Test fun `failing to look up the current image is not mistaken for an unreadable one`() = runTest {
        every { repository.getCurrentWallpaperFlow("album", ScreenType.HOME) } returns flow { throw IOException("Lookup failed") }
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME) } returns next
        coEvery { renderer.render(next, ScreenType.HOME, settings) } returns bitmap
        every { manager.setBitmap(any(), null, true, any()) } returns 1
        try { controller.reapply(ScreenType.HOME, settings); fail("Expected lookup failure") } catch (_: IOException) { }
        verify(exactly = 0) { manager.setBitmap(any(), null, true, any()) }
    }
}
