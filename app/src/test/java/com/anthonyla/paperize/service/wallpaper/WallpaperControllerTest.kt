package com.anthonyla.paperize.service.wallpaper

import android.app.WallpaperManager
import android.app.WallpaperManager.FLAG_LOCK
import android.app.WallpaperManager.FLAG_SYSTEM
import android.graphics.Bitmap
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.StaticScreen
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.WallpaperEffects
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.testWallpaper
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperControllerTest {
    private val manager = mockk<WallpaperManager>()
    private val repository = mockk<WallpaperRepository>(relaxed = true)
    private val renderer = mockk<WallpaperRenderer>()
    private val controller = WallpaperController(
        manager, WallpaperPreparer(repository, renderer), repository, LiveWallpaperReload()
    )
    private val settings =
        ScheduleSettings(homeEnabled = true, lockEnabled = true, homeAlbumId = "album", lockAlbumId = "album")
    private val bitmap = mockk<Bitmap>(relaxed = true)
    private val lockBitmap = mockk<Bitmap>(relaxed = true)
    private val image = testWallpaper("image", "album")
    private val next = testWallpaper("next", "album")

    @Test fun `matching screens use one write and commit both only after acceptance`() = runTest {
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returns image
        coEvery { renderer.render(image, StaticScreen.HOME, settings) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM or FLAG_LOCK) } returns 1
        assertEquals(WallpaperChangeOutcome(changed = true), controller.change(ScreenType.BOTH, settings))
        coVerifyOrder {
            manager.setBitmap(bitmap, null, true, FLAG_SYSTEM or FLAG_LOCK)
            repository.setCurrentWallpaper("album", ScreenType.HOME, "image")
            repository.setCurrentWallpaper("album", ScreenType.LOCK, "image")
            repository.removeWallpaperFromQueue("album", ScreenType.LOCK, "image", false)
            bitmap.recycle()
        }
        coVerify(exactly = 0) { repository.removeWallpaperFromQueue("album", ScreenType.HOME, any(), any()) }
        coVerify(exactly = 0) { repository.restoreWallpaperToQueueFront(any(), any(), any()) }
    }

    @Test fun `platform rejection restores prepared item and releases bitmap`() = runTest {
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returns image
        coEvery { renderer.render(image, StaticScreen.HOME, settings) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } returns 0
        assertEquals(WallpaperChangeOutcome(failed = true), controller.change(ScreenType.HOME, settings))
        coVerify(exactly = 1) { repository.restoreWallpaperToQueueFront("album", ScreenType.HOME, "image") }
        coVerify(exactly = 0) { repository.setCurrentWallpaper(any(), any(), any()) }
        verify(exactly = 1) { bitmap.recycle() }
    }

    @Test fun `failed lock write preserves successful home commit`() = runTest {
        val scrolling = settings.copy(homeScrollingEnabled = true)
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returns image
        coEvery { renderer.render(image, StaticScreen.HOME, scrolling) } returns bitmap
        coEvery { renderer.render(image, StaticScreen.LOCK, scrolling) } returns lockBitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } returns 1
        every { manager.setBitmap(lockBitmap, null, true, FLAG_LOCK) } throws IOException("Rejected")
        assertEquals(WallpaperChangeOutcome(changed = true, failed = true), controller.change(ScreenType.BOTH, scrolling))
        coVerify(exactly = 1) { repository.setCurrentWallpaper("album", ScreenType.HOME, "image") }
        coVerify(exactly = 0) { repository.setCurrentWallpaper("album", ScreenType.LOCK, any()) }
        coVerify(exactly = 0) { repository.restoreWallpaperToQueueFront(any(), any(), any()) }
        verify { bitmap.recycle(); lockBitmap.recycle() }
    }

    @Test fun `cancellation after platform acceptance still records the applied wallpaper`() = runTest {
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returns image
        coEvery { renderer.render(image, StaticScreen.HOME, settings) } returns bitmap
        lateinit var change: Job
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } answers { change.cancel(); 1 }
        change = launch { controller.change(ScreenType.HOME, settings) }
        change.join()
        assertTrue(change.isCancelled)
        coVerify(exactly = 1) { repository.setCurrentWallpaper("album", ScreenType.HOME, "image") }
        coVerify(exactly = 0) { repository.restoreWallpaperToQueueFront(any(), any(), any()) }
        verify { bitmap.recycle() }
    }

    @Test fun `empty home album still changes lock and reports only the home album`() = runTest {
        val active = settings.copy(lockAlbumId = "lock", enableChanger = true, homeEnabled = true, lockEnabled = true)
        val lock = testWallpaper("lock-image", "lock")
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returns null
        coEvery { repository.getAndDequeueWallpaper("lock", ScreenType.LOCK, any()) } returns lock
        coEvery { renderer.render(lock, StaticScreen.LOCK, active) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_LOCK) } returns 1
        assertEquals(WallpaperChangeOutcome(changed = true, emptyAlbums = setOf("album")), controller.change(ScreenType.BOTH, active))
    }

    @Test fun `a screen that fails to change does not stop the other`() = runTest {
        val separate = settings.copy(lockAlbumId = "lock")
        val lock = testWallpaper("lock-image", "lock")
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returns image
        coEvery { repository.getAndDequeueWallpaper("lock", ScreenType.LOCK, any()) } returns lock
        coEvery { renderer.render(image, StaticScreen.HOME, separate) } returns bitmap
        coEvery { renderer.render(lock, StaticScreen.LOCK, separate) } returns lockBitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } throws IOException("Rejected")
        every { manager.setBitmap(lockBitmap, null, true, FLAG_LOCK) } returns 1
        assertEquals(WallpaperChangeOutcome(changed = true, failed = true), controller.change(ScreenType.BOTH, separate))
        coVerify { repository.restoreWallpaperToQueueFront("album", ScreenType.HOME, "image") }
        coVerify { repository.setCurrentWallpaper("lock", ScreenType.LOCK, "lock-image") }
    }

    @Test fun `an empty album is still reported when the other screen fails`() = runTest {
        val separate = settings.copy(lockAlbumId = "lock")
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } throws IOException("Lookup failed")
        coEvery { repository.getAndDequeueWallpaper("lock", ScreenType.LOCK, any()) } returns null
        assertEquals(WallpaperChangeOutcome(emptyAlbums = setOf("lock"), failed = true), controller.change(ScreenType.BOTH, separate))
    }

    @Test fun `cancelling one screen stops the other`() = runTest {
        val separate = settings.copy(lockAlbumId = "lock")
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } throws CancellationException()
        val change = launch { controller.change(ScreenType.BOTH, separate) }
        change.join()
        assertTrue(change.isCancelled)
        coVerify(exactly = 0) { repository.getAndDequeueWallpaper("lock", any(), any()) }
    }

    @Test fun `one change uses only the settings it was given`() = runTest {
        val given = settings.copy(shuffleEnabled = true, lockEffects = WallpaperEffects(enableDarken = true))
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, true) } returns image
        coEvery { renderer.render(image, StaticScreen.HOME, given) } returns bitmap
        coEvery { renderer.render(image, StaticScreen.LOCK, given) } returns lockBitmap
        every { manager.setBitmap(any(), null, true, any()) } returns 1

        assertTrue(controller.change(ScreenType.BOTH, given).changed)

        verify { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM); manager.setBitmap(lockBitmap, null, true, FLAG_LOCK) }
        coVerify(exactly = 0) { repository.removeWallpaperFromQueue(any(), any(), any(), false) }
    }

    @Test fun `specific selection commits both screens without advancing a queue`() = runTest {
        coEvery { renderer.render(image, StaticScreen.HOME, settings) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM or FLAG_LOCK) } returns 1
        controller.applySpecific(image, ScreenType.BOTH, settings, startSequenceHere = false, horizontalBias = 0.5f)
        coVerify(exactly = 0) { repository.getAndDequeueWallpaper(any(), any(), any()) }
        coVerify { repository.setCurrentWallpaper("album", ScreenType.HOME, "image") }
        coVerify { repository.setCurrentWallpaper("album", ScreenType.LOCK, "image") }
        coVerify(exactly = 0) { repository.startSequenceAfter(any(), any(), any()) }
        verify { bitmap.recycle() }
    }

    @Test fun `specific selection can continue the sequence on both screens`() = runTest {
        coEvery { renderer.render(image, StaticScreen.HOME, settings) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM or FLAG_LOCK) } returns 1
        controller.applySpecific(image, ScreenType.BOTH, settings, startSequenceHere = true, horizontalBias = 0.5f)
        coVerify { repository.startSequenceAfter("album", ScreenType.HOME, "image") }
        coVerify { repository.startSequenceAfter("album", ScreenType.LOCK, "image") }
    }

    @Test fun `a new framing is also drawn on the other screen showing the image`() = runTest {
        val framed = image.copy(horizontalBias = 1f)
        every { repository.getCurrentWallpaperFlow("album", ScreenType.HOME) } returns flowOf(image)
        coEvery { renderer.render(framed, StaticScreen.LOCK, settings) } returns lockBitmap
        coEvery { renderer.render(framed, StaticScreen.HOME, settings) } returns bitmap
        every { manager.setBitmap(any(), null, true, any()) } returns 1
        controller.applySpecific(image, ScreenType.LOCK, settings, startSequenceHere = false, horizontalBias = 1f)
        coVerifyOrder {
            repository.setHorizontalBias("image", 1f)
            manager.setBitmap(lockBitmap, null, true, FLAG_LOCK)
            manager.setBitmap(bitmap, null, true, FLAG_SYSTEM)
        }
        coVerify(exactly = 0) { repository.setCurrentWallpaper("album", ScreenType.HOME, any()) }
    }

    @Test fun `a new framing leaves a screen showing another image alone`() = runTest {
        every { repository.getCurrentWallpaperFlow("album", ScreenType.HOME) } returns flowOf(next)
        coEvery { renderer.render(image.copy(horizontalBias = 1f), StaticScreen.LOCK, settings) } returns lockBitmap
        every { manager.setBitmap(lockBitmap, null, true, FLAG_LOCK) } returns 1
        val outcome =
            controller.applySpecific(image, ScreenType.LOCK, settings, startSequenceHere = false, horizontalBias = 1f)
        assertEquals(WallpaperChangeOutcome(changed = true), outcome)
        verify(exactly = 0) { manager.setBitmap(any(), null, true, FLAG_SYSTEM) }
    }

    @Test fun `setting a scrolling home leaves the framing alone`() = runTest {
        val scrolling = settings.copy(homeScrollingEnabled = true)
        coEvery { renderer.render(image, StaticScreen.HOME, scrolling) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } returns 1
        val outcome =
            controller.applySpecific(image, ScreenType.HOME, scrolling, startSequenceHere = false, horizontalBias = 1f)
        assertEquals(WallpaperChangeOutcome(changed = true), outcome)
        coVerify(exactly = 0) { repository.setHorizontalBias(any(), any()) }
        verify(exactly = 0) { manager.setBitmap(any(), null, true, FLAG_LOCK) }
    }

    @Test fun `reapplying a readable current image does not consume the next item`() = runTest {
        val given = settings.copy(adaptiveBrightness = true)
        every { repository.getCurrentWallpaperFlow("album", ScreenType.HOME) } returns flowOf(image)
        coEvery { renderer.render(image, StaticScreen.HOME, given) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } returns 1
        assertTrue(controller.reapply(ScreenType.HOME, given).changed)
        coVerify(exactly = 0) { repository.getAndDequeueWallpaper(any(), any(), any()) }
        coVerify(exactly = 0) { repository.setCurrentWallpaper(any(), any(), any()) }
        verify { bitmap.recycle() }
    }

    @Test fun `reapplying an unreadable current image applies the next one`() = runTest {
        every { repository.getCurrentWallpaperFlow("album", ScreenType.HOME) } returns flowOf(image)
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returns next
        coEvery { renderer.render(image, StaticScreen.HOME, settings) } returns null
        coEvery { renderer.render(next, StaticScreen.HOME, settings) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } returns 1
        assertTrue(controller.reapply(ScreenType.HOME, settings).changed)
        coVerify { repository.setCurrentWallpaper("album", ScreenType.HOME, "next") }
    }

    @Test fun `failing to look up one current image neither advances its queue nor stops the other screen`() = runTest {
        every { repository.getCurrentWallpaperFlow("album", ScreenType.HOME) } returns flow { throw IOException("Lookup failed") }
        every { repository.getCurrentWallpaperFlow("album", ScreenType.LOCK) } returns flowOf(image)
        coEvery { renderer.render(image, StaticScreen.LOCK, settings) } returns lockBitmap
        every { manager.setBitmap(lockBitmap, null, true, FLAG_LOCK) } returns 1
        assertEquals(WallpaperChangeOutcome(changed = true, failed = true), controller.reapply(ScreenType.BOTH, settings))
        coVerify(exactly = 0) { repository.getAndDequeueWallpaper(any(), any(), any()) }
    }
}
