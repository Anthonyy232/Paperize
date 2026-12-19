package com.anthonyla.paperize.service.livewallpaper.renderer

import com.anthonyla.paperize.service.wallpaper.MAX_WALLPAPER_LOAD_RETRIES
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PaperizeRenderControllerTest {
    private val uploads = mutableListOf<Pair<ImageLoader, Boolean>>()

    @Test fun `reload during selection discards the stale loader and selects again`() = runTest {
        val first = CompletableDeferred<ImageLoader>()
        val stale = mockk<ContentUriImageLoader>(relaxUnitFun = true)
        val current = mockk<ContentUriImageLoader>()
        var selections = 0
        val controller = createController {
            if (selections++ == 0) first.await() else current
        }
        controller.visible = true
        controller.reloadCurrentArtwork()
        runCurrent()
        controller.reloadCurrentArtwork()
        first.complete(stale)
        runCurrent()

        assertEquals(listOf(current to false), uploads)
        verify(exactly = 1) { stale.releasePendingFile() }
    }

    @Test fun `reloads requested while hidden select once when visible`() = runTest {
        val loader = mockk<ContentUriImageLoader>()
        var selections = 0
        val controller = createController {
            selections++
            loader
        }
        controller.reloadCurrentArtwork()
        controller.reloadCurrentArtwork()
        runCurrent()
        assertTrue(uploads.isEmpty())

        controller.visible = true
        runCurrent()
        assertEquals(listOf(loader to false), uploads)
        assertEquals(1, selections)
    }

    @Test fun `selection with nothing readable is retried until it succeeds`() = runTest {
        val loader = mockk<ContentUriImageLoader>()
        var selections = 0
        val controller = createController {
            if (selections++ < 2) null else loader
        }
        controller.visible = true
        controller.reloadCurrentArtwork()
        runCurrent()
        assertEquals(1, selections)

        advanceTimeBy(1_001)
        assertEquals(2, selections)
        advanceTimeBy(1_001)
        assertEquals(2, selections)
        advanceTimeBy(1_000)
        assertEquals(listOf(loader to false), uploads)

        advanceTimeBy(120_000)
        assertEquals(3, selections)
    }

    @Test fun `failed selection is retried`() = runTest {
        val loader = mockk<ContentUriImageLoader>()
        var selections = 0
        val controller = createController {
            if (selections++ == 0) error("Database unavailable") else loader
        }
        controller.visible = true
        controller.reloadCurrentArtwork()
        advanceTimeBy(1_001)
        assertEquals(listOf(loader to false), uploads)
    }

    @Test fun `retry while hidden waits until visible`() = runTest {
        val loader = mockk<ContentUriImageLoader>()
        var selections = 0
        val controller = createController {
            if (selections++ == 0) null else loader
        }
        controller.visible = true
        controller.reloadCurrentArtwork()
        runCurrent()
        controller.visible = false
        advanceTimeBy(60_000)
        assertEquals(1, selections)

        controller.visible = true
        runCurrent()
        assertEquals(listOf(loader to false), uploads)
    }

    @Test fun `corrupt files retry with backoff and stop at the load budget`() = runTest {
        val controller = createController { mockk<ContentUriImageLoader>() }
        controller.visible = true
        controller.reloadCurrentArtwork()
        runCurrent()
        repeat(MAX_WALLPAPER_LOAD_RETRIES) { attempt ->
            assertEquals(attempt + 1, uploads.size)
            controller.onDecodeResult(uploads.last().first, false)
            advanceTimeBy(minOf(1_000L shl attempt, 60_000))
            assertEquals(attempt + 1, uploads.size)
            runCurrent()
        }
        advanceTimeBy(120_000)
        assertEquals(MAX_WALLPAPER_LOAD_RETRIES, uploads.size)
    }

    @Test fun `new selection supersedes failed decodes and empty loaders never retry`() = runTest {
        val first = mockk<ContentUriImageLoader>()
        val controller = createController { if (uploads.isEmpty()) first else EmptyImageLoader }
        controller.visible = true
        controller.reloadCurrentArtwork()
        runCurrent()
        controller.onDecodeResult(first, false)
        controller.reloadCurrentArtwork()
        runCurrent()
        controller.onDecodeResult(first, false)
        controller.onDecodeResult(EmptyImageLoader, false)
        advanceTimeBy(120_000)
        assertEquals(listOf(first, EmptyImageLoader), uploads.map { it.first })
    }

    private fun TestScope.createController(openCurrentArtwork: suspend () -> ImageLoader?) =
        PaperizeRenderController({ loader, skip -> uploads.add(loader to skip) }, backgroundScope, openCurrentArtwork)
}
