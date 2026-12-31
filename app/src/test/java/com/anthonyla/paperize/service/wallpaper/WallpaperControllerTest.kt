package com.anthonyla.paperize.service.wallpaper

import android.app.WallpaperManager
import android.app.WallpaperManager.FLAG_LOCK
import android.app.WallpaperManager.FLAG_SYSTEM
import android.graphics.Bitmap
import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.StaticScreen
import com.anthonyla.paperize.domain.model.PlaybackOrder
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.WallpaperEffects
import com.anthonyla.paperize.domain.model.WallpaperFrame
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.service.image.processBitmap
import com.anthonyla.paperize.testWallpaper
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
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
    private val controller =
        WallpaperController(
            manager,
            WallpaperPreparer(repository, renderer),
            repository,
            LiveWallpaperReload(),
        )
    private val settings =
        ScheduleSettings(homeEnabled = true, lockEnabled = true, homeAlbumId = "album", lockAlbumId = "album")
    private val bitmap = mockk<Bitmap>(relaxed = true)
    private val lockBitmap = mockk<Bitmap>(relaxed = true)
    private val image = testWallpaper("image", "album")
    private val next = testWallpaper("next", "album")

    @Test
    fun `matching screens use one write and commit both only after acceptance`() = runTest {
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returns image
        coEvery { renderer.render(image, StaticScreen.HOME, settings) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM or FLAG_LOCK) } returns 1
        assertEquals(WallpaperChangeOutcome(changed = true), controller.change(ScreenType.BOTH, settings))
        coVerifyOrder {
            manager.setBitmap(bitmap, null, true, FLAG_SYSTEM or FLAG_LOCK)
            repository.setCurrentWallpaper("album", ScreenType.HOME, "image")
            repository.startSequenceAfter("album", ScreenType.LOCK, "image", PlaybackOrder.Album)
            bitmap.recycle()
        }
        coVerify(exactly = 0) { repository.recordAppliedAndSkip("album", ScreenType.HOME, any(), any()) }
        coVerify(exactly = 0) { repository.restoreWallpaperToQueueFront(any(), any(), any()) }
    }

    @Test
    fun `platform rejection restores prepared item and releases bitmap`() = runTest {
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returns image
        coEvery { renderer.render(image, StaticScreen.HOME, settings) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } returns 0
        assertEquals(WallpaperChangeOutcome(failed = true), controller.change(ScreenType.HOME, settings))
        coVerify(exactly = 1) { repository.restoreWallpaperToQueueFront("album", ScreenType.HOME, "image") }
        coVerify(exactly = 0) { repository.setCurrentWallpaper(any(), any(), any()) }
        verify(exactly = 1) { bitmap.recycle() }
    }

    @Test
    fun `failed lock write preserves successful home commit`() = runTest {
        val scrolling = settings.copy(homeScrollingEnabled = true)
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returns image
        coEvery { renderer.render(image, StaticScreen.HOME, scrolling) } returns bitmap
        coEvery { renderer.render(image, StaticScreen.LOCK, scrolling) } returns lockBitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } returns 1
        every { manager.setBitmap(lockBitmap, null, true, FLAG_LOCK) } throws IOException("Rejected")
        assertEquals(
            WallpaperChangeOutcome(changed = true, failed = true),
            controller.change(ScreenType.BOTH, scrolling),
        )
        coVerify(exactly = 1) { repository.setCurrentWallpaper("album", ScreenType.HOME, "image") }
        coVerify(exactly = 0) { repository.setCurrentWallpaper("album", ScreenType.LOCK, any()) }
        coVerify(exactly = 0) { repository.restoreWallpaperToQueueFront(any(), any(), any()) }
        verify {
            bitmap.recycle()
            lockBitmap.recycle()
        }
    }

    @Test
    fun `cancellation after platform acceptance still records the applied wallpaper`() = runTest {
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returns image
        coEvery { renderer.render(image, StaticScreen.HOME, settings) } returns bitmap
        lateinit var change: Job
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } answers
            {
                change.cancel()
                1
            }
        change = launch { controller.change(ScreenType.HOME, settings) }
        change.join()
        assertTrue(change.isCancelled)
        coVerify(exactly = 1) { repository.setCurrentWallpaper("album", ScreenType.HOME, "image") }
        coVerify(exactly = 0) { repository.restoreWallpaperToQueueFront(any(), any(), any()) }
        verify { bitmap.recycle() }
    }

    @Test
    fun `empty home album still changes lock and reports only the home album`() = runTest {
        val active = settings.copy(lockAlbumId = "lock", enableChanger = true, homeEnabled = true, lockEnabled = true)
        val lock = testWallpaper("lock-image", "lock")
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returns null
        coEvery { repository.getAndDequeueWallpaper("lock", ScreenType.LOCK, any()) } returns lock
        coEvery { renderer.render(lock, StaticScreen.LOCK, active) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_LOCK) } returns 1
        assertEquals(
            WallpaperChangeOutcome(changed = true, emptyAlbums = setOf("album")),
            controller.change(ScreenType.BOTH, active),
        )
    }

    @Test
    fun `a screen that fails to change does not stop the other`() = runTest {
        val separate = settings.copy(lockAlbumId = "lock")
        val lock = testWallpaper("lock-image", "lock")
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returns image
        coEvery { repository.getAndDequeueWallpaper("lock", ScreenType.LOCK, any()) } returns lock
        coEvery { renderer.render(image, StaticScreen.HOME, separate) } returns bitmap
        coEvery { renderer.render(lock, StaticScreen.LOCK, separate) } returns lockBitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } throws IOException("Rejected")
        every { manager.setBitmap(lockBitmap, null, true, FLAG_LOCK) } returns 1
        assertEquals(
            WallpaperChangeOutcome(changed = true, failed = true),
            controller.change(ScreenType.BOTH, separate),
        )
        coVerify { repository.restoreWallpaperToQueueFront("album", ScreenType.HOME, "image") }
        coVerify { repository.setCurrentWallpaper("lock", ScreenType.LOCK, "lock-image") }
    }

    @Test
    fun `an empty album is still reported when the other screen fails`() = runTest {
        val separate = settings.copy(lockAlbumId = "lock")
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } throws
            IOException("Lookup failed")
        coEvery { repository.getAndDequeueWallpaper("lock", ScreenType.LOCK, any()) } returns null
        assertEquals(
            WallpaperChangeOutcome(emptyAlbums = setOf("lock"), failed = true),
            controller.change(ScreenType.BOTH, separate),
        )
    }

    @Test
    fun `cancelling one screen stops the other`() = runTest {
        val separate = settings.copy(lockAlbumId = "lock")
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } throws CancellationException()
        val change = launch { controller.change(ScreenType.BOTH, separate) }
        change.join()
        assertTrue(change.isCancelled)
        coVerify(exactly = 0) { repository.getAndDequeueWallpaper("lock", any(), any()) }
    }

    @Test
    fun `a single decode serves home before applying lock effects and uses the supplied shuffle setting`() = runTest {
        val given =
            settings.copy(
                shuffleEnabled = true,
                lockEffects = WallpaperEffects(enableDarken = true, darkenPercentage = 40),
            )
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, PlaybackOrder.Shuffle) } returns image
        coEvery { renderer.render(image, StaticScreen.HOME, given) } returns bitmap
        every { manager.setBitmap(any(), null, true, any()) } returns 1
        mockkStatic(::processBitmap) {
            every { processBitmap(bitmap, given.lockEffects) } returns lockBitmap
            assertEquals(WallpaperChangeOutcome(changed = true), controller.change(ScreenType.BOTH, given))
            coVerifyOrder {
                manager.setBitmap(bitmap, null, true, FLAG_SYSTEM)
                repository.recordAppliedAndSkip("album", ScreenType.HOME, "image", PlaybackOrder.Shuffle)
                processBitmap(bitmap, given.lockEffects)
                bitmap.recycle()
                manager.setBitmap(lockBitmap, null, true, FLAG_LOCK)
                repository.recordAppliedAndSkip("album", ScreenType.LOCK, "image", PlaybackOrder.Shuffle)
                lockBitmap.recycle()
            }
        }
        coVerify(exactly = 1) { renderer.render(any(), any(), any()) }
        coVerify(exactly = 0) { repository.recordAppliedAndSkip(any(), any(), any(), PlaybackOrder.Album) }
    }

    @Test
    fun `lock rejection after an in-place effect leaves home committed and releases the image once`() = runTest {
        val given = settings.copy(lockEffects = WallpaperEffects(enableDarken = true, darkenPercentage = 20))
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, PlaybackOrder.Album) } returns image
        coEvery { renderer.render(image, StaticScreen.HOME, given) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } returns 1
        every { manager.setBitmap(bitmap, null, true, FLAG_LOCK) } returns 0
        mockkStatic(::processBitmap) {
            every { processBitmap(bitmap, given.lockEffects) } returns bitmap
            assertEquals(
                WallpaperChangeOutcome(changed = true, failed = true),
                controller.change(ScreenType.BOTH, given),
            )
        }
        coVerify(exactly = 1) { repository.setCurrentWallpaper("album", ScreenType.HOME, "image") }
        coVerify(exactly = 0) { repository.setCurrentWallpaper("album", ScreenType.LOCK, any()) }
        coVerify(exactly = 0) { repository.restoreWallpaperToQueueFront(any(), any(), any()) }
        verify(exactly = 1) { bitmap.recycle() }
    }

    @Test
    fun `manual lock application remains independent of a rejected home write`() = runTest {
        val given = settings.copy(lockEffects = WallpaperEffects(enableBlur = true, blurPercentage = 25))
        coEvery { repository.getWallpaperById(image.id) } returns image
        coEvery { renderer.render(image.copy(horizontalBias = 1f), StaticScreen.HOME, given) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } returns 0
        every { manager.setBitmap(lockBitmap, null, true, FLAG_LOCK) } returns 1
        mockkStatic(::processBitmap) {
            every { processBitmap(bitmap, given.lockEffects) } returns lockBitmap
            val outcome =
                controller.applySpecific(
                    image.id,
                    ScreenType.BOTH,
                    given,
                    startSequenceHere = false,
                    frame = WallpaperFrame(1f),
                )
            assertEquals(WallpaperChangeOutcome(changed = true, failed = true), outcome)
        }
        coVerify(exactly = 0) { repository.setFrame(any(), any()) }
        coVerify(exactly = 0) { repository.recordAppliedAndSkip("album", ScreenType.HOME, any(), PlaybackOrder.Album) }
        coVerify(exactly = 1) {
            repository.recordAppliedAndSkip("album", ScreenType.LOCK, "image", PlaybackOrder.Album)
        }
        verify(exactly = 1) {
            bitmap.recycle()
            lockBitmap.recycle()
        }
    }

    @Test
    fun `cancellation between screens releases the shared source without starting lock effects`() = runTest {
        val given = settings.copy(lockEffects = WallpaperEffects(enableBlur = true, blurPercentage = 25))
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, PlaybackOrder.Album) } returns image
        coEvery { renderer.render(image, StaticScreen.HOME, given) } returns bitmap
        lateinit var change: Job
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } answers
            {
                change.cancel()
                1
            }
        mockkStatic(::processBitmap) {
            change = launch { controller.change(ScreenType.BOTH, given) }
            change.join()
            verify(exactly = 0) { processBitmap(any(), any()) }
        }
        assertTrue(change.isCancelled)
        coVerify(exactly = 1) { repository.setCurrentWallpaper("album", ScreenType.HOME, "image") }
        verify(exactly = 1) { bitmap.recycle() }
    }

    @Test
    fun `adaptive brightness with different effects requires independent renders`() = runTest {
        val given =
            settings.copy(
                adaptiveBrightness = true,
                lockEffects = WallpaperEffects(enableDarken = true, darkenPercentage = 20),
            )
        every { repository.displayedWallpaper(any()) } returns flowOf(image)
        coEvery { renderer.render(image, StaticScreen.HOME, given) } returns bitmap
        coEvery { renderer.render(image, StaticScreen.LOCK, given) } returns lockBitmap
        every { manager.setBitmap(any(), null, true, any()) } returns 1
        assertEquals(WallpaperChangeOutcome(changed = true), controller.reapply(ScreenType.BOTH, given))
        verify {
            manager.setBitmap(bitmap, null, true, FLAG_SYSTEM)
            manager.setBitmap(lockBitmap, null, true, FLAG_LOCK)
        }
    }

    @Test
    fun `reframing home leaves lock untouched even when album history matches`() = runTest {
        coEvery { repository.getWallpaperById(image.id) } returns image
        every { repository.displayedWallpaper(StaticScreen.LOCK) } returns flowOf(image)
        coEvery { renderer.render(image.copy(horizontalBias = 0f), StaticScreen.HOME, settings) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } returns 1

        val outcome =
            controller.applySpecific(
                image.id,
                ScreenType.HOME,
                settings,
                startSequenceHere = false,
                frame = WallpaperFrame(0f),
            )

        assertEquals(WallpaperChangeOutcome(changed = true), outcome)
        coVerifyOrder {
            manager.setBitmap(bitmap, null, true, FLAG_SYSTEM)
            repository.setFrame(image.id, WallpaperFrame(0f))
        }
        coVerify(exactly = 0) { renderer.render(any(), StaticScreen.LOCK, any()) }
        verify(exactly = 1) { manager.setBitmap(any(), null, true, any()) }
    }

    @Test
    fun `framing persistence failure still reports a successful platform change`() = runTest {
        coEvery { repository.getWallpaperById(image.id) } returns image
        coEvery { renderer.render(image.copy(horizontalBias = 1f), StaticScreen.LOCK, settings) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_LOCK) } returns 1
        coEvery { repository.setFrame(image.id, WallpaperFrame(1f)) } throws IOException("Write failed")

        val outcome =
            controller.applySpecific(
                image.id,
                ScreenType.LOCK,
                settings,
                startSequenceHere = false,
                frame = WallpaperFrame(1f),
            )

        assertEquals(WallpaperChangeOutcome(changed = true, failed = true), outcome)
    }

    @Test
    fun `scrolling home ignores framing chosen for lock`() = runTest {
        val scrolling = settings.copy(homeScrollingEnabled = true)
        coEvery { repository.getWallpaperById(image.id) } returns image
        coEvery { renderer.render(image, StaticScreen.HOME, scrolling) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } returns 1

        val outcome =
            controller.applySpecific(
                image.id,
                ScreenType.HOME,
                scrolling,
                startSequenceHere = false,
                frame = WallpaperFrame(1f),
            )

        assertEquals(WallpaperChangeOutcome(changed = true), outcome)
        coVerify(exactly = 0) { repository.setFrame(any(), any()) }
    }

    @Test
    fun `specific selection commits both screens without advancing a queue`() = runTest {
        coEvery { repository.getWallpaperById(image.id) } returns image
        coEvery { renderer.render(image, StaticScreen.HOME, settings) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM or FLAG_LOCK) } returns 1
        controller.applySpecific(image.id, ScreenType.BOTH, settings, startSequenceHere = false)
        coVerify(exactly = 0) { repository.getAndDequeueWallpaper(any(), any(), any()) }
        coVerify { repository.recordAppliedAndSkip("album", ScreenType.HOME, "image", PlaybackOrder.Album) }
        coVerify { repository.recordAppliedAndSkip("album", ScreenType.LOCK, "image", PlaybackOrder.Album) }
        coVerify(exactly = 0) { repository.startSequenceAfter(any(), any(), any(), any()) }
        verify { bitmap.recycle() }
    }

    @Test
    fun `a lock pick continues the shared rotation only for the synchronized album`() = runTest {
        coEvery { repository.getWallpaperById(image.id) } returns image
        coEvery { renderer.render(image, StaticScreen.LOCK, any()) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_LOCK) } returns 1

        controller.applySpecific(image.id, ScreenType.LOCK, settings, startSequenceHere = true)
        controller.applySpecific(
            image.id,
            ScreenType.LOCK,
            settings.copy(separateSchedules = true),
            startSequenceHere = true,
        )
        val other = settings.copy(homeAlbumId = "other", lockAlbumId = "other")
        controller.applySpecific(image.id, ScreenType.LOCK, other, startSequenceHere = true)
        coVerifyOrder {
            repository.startSequenceAfter("album", ScreenType.LOCK, image.id, PlaybackOrder.Album, advanceHome = true)
            repository.startSequenceAfter("album", ScreenType.LOCK, image.id, PlaybackOrder.Album)
            repository.startSequenceAfter("album", ScreenType.LOCK, image.id, PlaybackOrder.Album)
        }
    }

    @Test
    fun `specific selection can continue the sequence on both screens`() = runTest {
        coEvery { repository.getWallpaperById(image.id) } returns image
        coEvery { renderer.render(image, StaticScreen.HOME, settings) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM or FLAG_LOCK) } returns 1
        controller.applySpecific(image.id, ScreenType.BOTH, settings, startSequenceHere = true)
        coVerify { repository.startSequenceAfter("album", ScreenType.HOME, "image", PlaybackOrder.Album) }
        coVerify { repository.startSequenceAfter("album", ScreenType.LOCK, "image", PlaybackOrder.Album) }
    }

    @Test
    fun `matching current images share a reapply even with inactive effects and scrolling preferences`() = runTest {
        val given =
            settings.copy(
                scalingType = ScalingType.FIT,
                homeScrollingEnabled = true,
                lockEffects = WallpaperEffects(blurPercentage = 50, enableDarken = true),
            )
        every { repository.displayedWallpaper(any()) } returns flowOf(image)
        coEvery { renderer.render(image, StaticScreen.HOME, given) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM or FLAG_LOCK) } returns 1
        assertEquals(WallpaperChangeOutcome(changed = true), controller.reapply(ScreenType.BOTH, given))
        coVerify(exactly = 1) { renderer.render(any(), any(), any()) }
        verify(exactly = 1) { manager.setBitmap(any(), null, true, any()) }
        coVerify(exactly = 0) { repository.getAndDequeueWallpaper(any(), any(), any()) }
    }

    @Test
    fun `reapplying preserves distinct current images from the same album`() = runTest {
        every { repository.displayedWallpaper(StaticScreen.HOME) } returns flowOf(image)
        every { repository.displayedWallpaper(StaticScreen.LOCK) } returns flowOf(next)
        coEvery { renderer.render(image, StaticScreen.HOME, settings) } returns bitmap
        coEvery { renderer.render(next, StaticScreen.LOCK, settings) } returns lockBitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } returns 1
        every { manager.setBitmap(lockBitmap, null, true, FLAG_LOCK) } returns 1
        assertEquals(WallpaperChangeOutcome(changed = true), controller.reapply(ScreenType.BOTH, settings))
        verify(exactly = 1) { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) }
        verify(exactly = 1) { manager.setBitmap(lockBitmap, null, true, FLAG_LOCK) }
    }

    @Test
    fun `effects reapply a manual pick from another album without consuming the next item`() = runTest {
        val given = settings.copy(adaptiveBrightness = true)
        val picked = testWallpaper("manual", "other")
        every { repository.displayedWallpaper(StaticScreen.HOME) } returns flowOf(picked)
        coEvery { renderer.render(picked, StaticScreen.HOME, given) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } returns 1
        assertTrue(controller.reapply(ScreenType.HOME, given).changed)
        coVerify(exactly = 0) { repository.getAndDequeueWallpaper(any(), any(), any()) }
        coVerify(exactly = 0) { repository.setCurrentWallpaper(any(), any(), any()) }
        verify { bitmap.recycle() }
    }

    @Test
    fun `missing displayed images take one synchronized pick even when the queues differ`() = runTest {
        every { repository.displayedWallpaper(any()) } returns flowOf(null)
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returns next
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.LOCK, any()) } returns image
        coEvery { renderer.render(next, StaticScreen.HOME, settings) } returns bitmap
        coEvery { renderer.render(image, StaticScreen.LOCK, settings) } returns lockBitmap
        every { manager.setBitmap(any(), null, true, any()) } returns 1

        assertEquals(WallpaperChangeOutcome(changed = true), controller.reapply(ScreenType.BOTH, settings))

        verify(exactly = 1) { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM or FLAG_LOCK) }
        coVerify(exactly = 1) { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) }
        coVerify(exactly = 0) { repository.getAndDequeueWallpaper(any(), ScreenType.LOCK, any()) }
        coVerify { repository.setCurrentWallpaper("album", ScreenType.HOME, "next") }
        coVerify { repository.startSequenceAfter("album", ScreenType.LOCK, "next", PlaybackOrder.Album) }
    }

    @Test
    fun `missing images on separate schedules keep independent picks from the same album`() = runTest {
        val separate = settings.copy(separateSchedules = true)
        every { repository.displayedWallpaper(any()) } returns flowOf(null)
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returns image
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.LOCK, any()) } returns next
        coEvery { renderer.render(image, StaticScreen.HOME, separate) } returns bitmap
        coEvery { renderer.render(next, StaticScreen.LOCK, separate) } returns lockBitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } returns 1
        every { manager.setBitmap(lockBitmap, null, true, FLAG_LOCK) } returns 1

        assertEquals(WallpaperChangeOutcome(changed = true), controller.reapply(ScreenType.BOTH, separate))

        verify(exactly = 1) { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) }
        verify(exactly = 1) { manager.setBitmap(lockBitmap, null, true, FLAG_LOCK) }
        coVerify(exactly = 1) { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) }
        coVerify(exactly = 1) { repository.getAndDequeueWallpaper("album", ScreenType.LOCK, any()) }
    }

    @Test
    fun `unreadable images still share a synchronized replacement with separate effects`() = runTest {
        val scrolling = settings.copy(homeScrollingEnabled = true)
        every { repository.displayedWallpaper(any()) } returns flowOf(image)
        coEvery { renderer.render(image, any(), scrolling) } returns null
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returns next
        coEvery { renderer.render(next, StaticScreen.HOME, scrolling) } returns bitmap
        coEvery { renderer.render(next, StaticScreen.LOCK, scrolling) } returns lockBitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } returns 1
        every { manager.setBitmap(lockBitmap, null, true, FLAG_LOCK) } returns 1

        assertEquals(WallpaperChangeOutcome(changed = true), controller.reapply(ScreenType.BOTH, scrolling))

        verify(exactly = 1) { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) }
        verify(exactly = 1) { manager.setBitmap(lockBitmap, null, true, FLAG_LOCK) }
        coVerify { repository.startSequenceAfter("album", ScreenType.LOCK, "next", PlaybackOrder.Album) }
    }

    @Test
    fun `a missing lock image does not replace a valid manual home pick`() = runTest {
        val picked = testWallpaper("manual", "other")
        every { repository.displayedWallpaper(StaticScreen.HOME) } returns flowOf(picked)
        every { repository.displayedWallpaper(StaticScreen.LOCK) } returns flowOf(null)
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.LOCK, any()) } returns next
        coEvery { renderer.render(picked, StaticScreen.HOME, settings) } returns bitmap
        coEvery { renderer.render(next, StaticScreen.LOCK, settings) } returns lockBitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } returns 1
        every { manager.setBitmap(lockBitmap, null, true, FLAG_LOCK) } returns 1

        assertEquals(WallpaperChangeOutcome(changed = true), controller.reapply(ScreenType.BOTH, settings))

        verify(exactly = 1) { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) }
        coVerify { repository.setCurrentWallpaper("album", ScreenType.LOCK, "next") }
        coVerify(exactly = 0) { repository.getAndDequeueWallpaper(any(), ScreenType.HOME, any()) }
    }

    @Test
    fun `reapplying an unreadable current image applies the next one`() = runTest {
        every { repository.displayedWallpaper(StaticScreen.HOME) } returns flowOf(image)
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returns next
        coEvery { renderer.render(image, StaticScreen.HOME, settings) } returns null
        coEvery { renderer.render(next, StaticScreen.HOME, settings) } returns bitmap
        every { manager.setBitmap(bitmap, null, true, FLAG_SYSTEM) } returns 1
        assertTrue(controller.reapply(ScreenType.HOME, settings).changed)
        coVerify { repository.setCurrentWallpaper("album", ScreenType.HOME, "next") }
    }

    @Test
    fun `failing to look up one current image neither advances its queue nor stops the other screen`() = runTest {
        every { repository.displayedWallpaper(StaticScreen.HOME) } returns flow { throw IOException("Lookup failed") }
        every { repository.displayedWallpaper(StaticScreen.LOCK) } returns flowOf(image)
        coEvery { renderer.render(image, StaticScreen.LOCK, settings) } returns lockBitmap
        every { manager.setBitmap(lockBitmap, null, true, FLAG_LOCK) } returns 1
        assertEquals(
            WallpaperChangeOutcome(changed = true, failed = true),
            controller.reapply(ScreenType.BOTH, settings),
        )
        coVerify(exactly = 0) { repository.getAndDequeueWallpaper(any(), any(), any()) }
    }
}
