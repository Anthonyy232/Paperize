package com.anthonyla.paperize.service.wallpaper

import android.util.Log
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.StaticScreen
import com.anthonyla.paperize.domain.model.PlaybackOrder
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.testWallpaper
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class WallpaperPreparerTest {

    private val repository = mockk<WallpaperRepository>(relaxed = true)
    private val renderer = mockk<WallpaperRenderer>()
    private val useCase =
        WallpaperPreparer(
            wallpaperRepository = repository,
            renderer = renderer,
        )

    @Test
    fun `start sequence here is ignored while shuffling`() = runTest {
        useCase.completeSpecific("album", StaticScreen.HOME, "picked", PlaybackOrder.Shuffle, startSequenceHere = true)

        coVerify(exactly = 0) { repository.startSequenceAfter(any(), any(), any()) }
        coVerify { repository.recordAppliedAndSkip("album", ScreenType.HOME, "picked", PlaybackOrder.Shuffle) }
    }

    @Test
    fun `cancelling restores the whole queue in its original order`() = runTest {
        val rendering = CompletableDeferred<Unit>()
        val images = List(4) { testWallpaper("$it", "album") }
        val queue = ArrayDeque(images)
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } answers { queue.removeFirst() }
        coEvery { renderer.render(any(), StaticScreen.HOME, any()) } returns null
        coEvery { renderer.render(images[2], StaticScreen.HOME, any()) } coAnswers
            {
                rendering.complete(Unit)
                awaitCancellation()
            }
        coEvery { repository.restoreWallpaperToQueueFront("album", ScreenType.HOME, any()) } coAnswers
            {
                yield()
                queue.addFirst(images[thirdArg<String>().toInt()])
            }

        val change = launch { useCase("album", StaticScreen.HOME, ScheduleSettings()) }
        rendering.await()
        change.cancelAndJoin()

        assertEquals(images, queue)
    }

    @Test
    fun cancellationDuringTheLastMissRollsBackTheBatch() = runTest {
        val images = List(10) { testWallpaper("$it", "album") }
        val queue = ArrayDeque(images)
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } answers { queue.removeFirst() }
        coEvery { repository.restoreWallpaperToQueueFront("album", ScreenType.HOME, any()) } answers
            {
                queue.addFirst(images[thirdArg<String>().toInt()])
            }

        launch {
            useCase.dequeueReadable("album", ScreenType.HOME, PlaybackOrder.Album) {
                if (it == images.last()) cancel()
                null
            }
        }
            .join()

        assertEquals(images, queue)
    }

    @Test
    fun lookupFailureRestoresPreviouslyDequeuedImages() = runTest {
        val image = testWallpaper("first", "album")
        val failure = IOException("Lookup failed")
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, PlaybackOrder.Album) } returns
            image andThenThrows
            failure

        val result = runCatching { useCase.dequeueReadable("album", ScreenType.HOME, PlaybackOrder.Album) { null } }

        assertEquals(failure, result.exceptionOrNull())
        coVerify(exactly = 1) { repository.restoreWallpaperToQueueFront("album", ScreenType.HOME, image.id) }
    }

    @Test
    fun `failing to restore one unreadable item does not lose the others`() = runTest {
        val images = List(3) { testWallpaper("$it", "album") }
        val failure = IOException("Open failed")
        val restored = mutableListOf<String>()
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returnsMany images
        coEvery { repository.restoreWallpaperToQueueFront("album", ScreenType.HOME, capture(restored)) } throws
            IllegalStateException("Restore failed") andThen
            Unit

        val result = runCatching {
            useCase.dequeueReadable("album", ScreenType.HOME, PlaybackOrder.Album) {
                if (it == images.last()) throw failure
                null
            }
        }

        assertEquals(failure, result.exceptionOrNull())
        assertEquals(images.map { it.id }.reversed(), restored)
    }

    @Test
    fun `item whose rendering fails is skipped and logged`() = runTest {
        val error = IllegalStateException("Effects failed")
        val broken = testWallpaper("broken", "album")
        val readable = testWallpaper("readable", "album")
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returnsMany
            listOf(broken, readable)
        coEvery { renderer.render(broken, StaticScreen.HOME, any()) } throws error
        coEvery { renderer.render(readable, StaticScreen.HOME, any()) } returns mockk()
        mockkStatic(Log::class) {
            assertEquals("readable", useCase("album", StaticScreen.HOME, ScheduleSettings()).wallpaper.id)
            verify { Log.e(any(), any(), error) }
        }
    }

    @Test
    fun `unreadable single image album is not reported as empty`() = runTest {
        val wallpaper = testWallpaper("image", "album")
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returns wallpaper
        coEvery { renderer.render(wallpaper, StaticScreen.HOME, any()) } returns null

        val failure = runCatching { useCase("album", StaticScreen.HOME, ScheduleSettings()) }.exceptionOrNull()
        // CancellationException is an IllegalStateException too
        assertEquals(IllegalStateException::class.java, failure?.javaClass)
        coVerify(exactly = MAX_WALLPAPER_LOAD_RETRIES) { renderer.render(wallpaper, StaticScreen.HOME, any()) }
    }

    @Test
    fun `unreadable items before a readable one stay skipped`() = runTest {
        val readable = testWallpaper("readable", "album")
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returnsMany
            listOf(testWallpaper("gone", "album"), readable)

        val opened =
            useCase.dequeueReadable("album", ScreenType.HOME, PlaybackOrder.Album) { candidate ->
                candidate.takeIf { it == readable }
            }

        assertEquals(readable, opened)
        coVerify(exactly = 0) { repository.restoreWallpaperToQueueFront(any(), any(), any()) }
    }
}
