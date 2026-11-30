package com.anthonyla.paperize.domain.usecase

import android.util.Log
import com.anthonyla.paperize.testWallpaper
import com.anthonyla.paperize.core.EmptyAlbumException
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.constants.Constants
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.domain.source.WallpaperRenderer
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangeWallpaperUseCaseTest {

    private val repository = mockk<WallpaperRepository>(relaxed = true)
    private val renderer = mockk<WallpaperRenderer>()
    private val useCase = ChangeWallpaperUseCase(
        wallpaperRepository = repository,
        renderer = renderer
    )

    @Test
    fun `start sequence here is ignored while shuffling`() = runTest {
        useCase.completeSpecific("album", ScreenType.HOME, "picked", shuffle = true, startSequenceHere = true)

        coVerify(exactly = 0) { repository.startSequenceAfter(any(), any(), any()) }
        coVerify { repository.removeWallpaperFromQueue("album", ScreenType.HOME, "picked") }
    }

    @Test
    fun `cancelled rendering restores the dequeued item without retrying`() = runTest {
        val wallpaper = testWallpaper("image", "album")
        val rendering = CompletableDeferred<Unit>()
        var restored = false
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME) } returns wallpaper
        coEvery { renderer.render(wallpaper, ScreenType.HOME, any()) } coAnswers {
            rendering.complete(Unit)
            awaitCancellation()
        }
        coEvery { repository.restoreWallpaperToQueueFront("album", ScreenType.HOME, "image") } coAnswers {
            yield()
            restored = true
        }

        val change = launch { useCase("album", ScreenType.HOME, ScheduleSettings()) }
        rendering.await()
        change.cancelAndJoin()

        assertTrue(restored)
        coVerify(exactly = 1) { repository.getAndDequeueWallpaper("album", ScreenType.HOME) }
    }

    @Test
    fun `item whose rendering fails is skipped and logged`() = runTest {
        val error = IllegalStateException("Effects failed")
        val broken = testWallpaper("broken", "album")
        val readable = testWallpaper("readable", "album")
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME) } returnsMany listOf(broken, readable)
        coEvery { renderer.render(broken, ScreenType.HOME, any()) } throws error
        coEvery { renderer.render(readable, ScreenType.HOME, any()) } returns mockk()
        mockkStatic(Log::class) {
            every { Log.e(any(), any(), any()) } returns 0
            assertEquals("readable", useCase("album", ScreenType.HOME, ScheduleSettings()).wallpaper.id)
            verify { Log.e(any(), any(), error) }
        }
    }

    @Test
    fun `unreadable single image album is not reported as empty`() = runTest {
        val wallpaper = testWallpaper("image", "album")
        var dequeues = 0
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME) } answers {
            if (dequeues++ % 2 == 0) null else wallpaper
        }
        coEvery { renderer.render(wallpaper, ScreenType.HOME, any()) } returns null

        val failure = runCatching { useCase("album", ScreenType.HOME, ScheduleSettings()) }.exceptionOrNull()
        assertEquals(IllegalStateException::class.java, failure?.javaClass)
        coVerify(exactly = Constants.MAX_WALLPAPER_LOAD_RETRIES) { renderer.render(wallpaper, ScreenType.HOME, any()) }
    }

    @Test
    fun `unreadable items before a readable one stay skipped`() = runTest {
        val readable = testWallpaper("readable", "album")
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME) } returnsMany
            listOf(testWallpaper("gone", "album"), readable)

        val opened = useCase.dequeueReadable("album", ScreenType.HOME, shuffle = false) { candidate -> candidate.takeIf { it == readable } }

        assertEquals(readable, opened)
        coVerify(exactly = 0) { repository.restoreWallpaperToQueueFront(any(), any(), any()) }
    }

    @Test
    fun `empty album stops after rebuilding once`() = runTest {
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME) } returns null

        assertTrue(runCatching { useCase("album", ScreenType.HOME, ScheduleSettings()) }.exceptionOrNull() is EmptyAlbumException)
        coVerify(exactly = 1) { repository.ensureWallpaperQueue("album", ScreenType.HOME, any()) }
        coVerify(exactly = 0) { renderer.render(any(), any(), any()) }
    }
}
