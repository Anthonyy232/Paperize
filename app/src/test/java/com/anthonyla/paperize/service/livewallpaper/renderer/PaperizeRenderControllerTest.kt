package com.anthonyla.paperize.service.livewallpaper.renderer

import com.anthonyla.paperize.service.wallpaper.LiveWallpaperReload.Reason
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

    @Test
    fun `reload during selection discards the stale loader and selects again`() = runTest {
        val first = CompletableDeferred<ImageLoader>()
        val stale = mockk<ContentUriImageLoader>(relaxUnitFun = true)
        val current = mockk<ContentUriImageLoader>()
        var selections = 0
        val controller = createController {
            if (selections++ == 0) first.await() else current
        }
        controller.visible = true
        controller.reload(Reason.MANUAL)
        runCurrent()
        controller.reload(Reason.MANUAL)
        first.complete(stale)
        runCurrent()

        assertEquals(listOf(current to false), uploads)
        verify(exactly = 1) { stale.releasePendingFile() }
    }

    @Test
    fun `reloads requested while hidden select once when visible`() = runTest {
        val loader = mockk<ContentUriImageLoader>()
        var selections = 0
        val controller = createController {
            selections++
            loader
        }
        controller.reload(Reason.MANUAL)
        controller.reload(Reason.MANUAL)
        runCurrent()
        assertTrue(uploads.isEmpty())

        controller.visible = true
        runCurrent()
        assertEquals(listOf(loader to false), uploads)
        assertEquals(1, selections)
    }

    @Test
    fun `selection with nothing readable is retried until it succeeds`() = runTest {
        val loader = mockk<ContentUriImageLoader>()
        var selections = 0
        val controller = createController {
            if (selections++ < 2) null else loader
        }
        controller.visible = true
        controller.reload(Reason.MANUAL)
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

    @Test
    fun `failed selection is retried`() = runTest {
        val loader = mockk<ContentUriImageLoader>()
        var selections = 0
        val controller = createController {
            if (selections++ == 0) error("Database unavailable") else loader
        }
        controller.visible = true
        controller.reload(Reason.MANUAL)
        advanceTimeBy(1_001)
        assertEquals(listOf(loader to false), uploads)
    }

    @Test
    fun `retry while hidden waits until visible`() = runTest {
        val loader = mockk<ContentUriImageLoader>()
        var selections = 0
        val controller = createController {
            if (selections++ == 0) null else loader
        }
        controller.visible = true
        controller.reload(Reason.MANUAL)
        runCurrent()
        controller.visible = false
        advanceTimeBy(60_000)
        assertEquals(1, selections)

        controller.visible = true
        runCurrent()
        assertEquals(listOf(loader to false), uploads)
    }

    @Test
    fun `corrupt files retry with backoff and stop at the load budget`() = runTest {
        val controller = createController { mockk<ContentUriImageLoader>() }
        controller.visible = true
        controller.reload(Reason.MANUAL)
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

    @Test
    fun `new selection supersedes failed decodes and empty loaders never retry`() = runTest {
        val first = mockk<ContentUriImageLoader>()
        val controller = createController { if (uploads.isEmpty()) first else EmptyImageLoader }
        controller.visible = true
        controller.reload(Reason.MANUAL)
        runCurrent()
        controller.onDecodeResult(first, false)
        controller.reload(Reason.MANUAL)
        runCurrent()
        controller.onDecodeResult(first, false)
        controller.onDecodeResult(EmptyImageLoader, false)
        advanceTimeBy(120_000)
        assertEquals(listOf(first, EmptyImageLoader), uploads.map { it.first })
    }

    @Test
    fun `pause drops hidden automatic advances but keeps manual actions`() = runTest {
        val loader = mockk<ContentUriImageLoader>()
        val calls = mutableListOf<Reason>()
        val controller = createController {
            calls += it
            loader
        }
        controller.reload(Reason.AUTOMATIC)
        controller.rotationEnabled = false
        controller.visible = true
        runCurrent()
        assertTrue(calls.isEmpty())
        controller.reload(Reason.MANUAL)
        runCurrent()
        assertEquals(listOf(Reason.MANUAL), calls)
    }

    @Test
    fun `pause cancels automatic decode and ignores its result`() = runTest {
        val loader = mockk<ContentUriImageLoader>()
        val controller = createController { loader }
        controller.visible = true
        controller.reload(Reason.AUTOMATIC)
        runCurrent()
        controller.rotationEnabled = false
        controller.onDecodeResult(loader, true)
        runCurrent()
        assertEquals(listOf(loader), cancelled)
        assertEquals(listOf("0"), restored)
        assertTrue(applied.isEmpty())
    }

    @Test
    fun hiddenEngineAdvancesInsteadOfRestoringUnlessPaused() = runTest {
        for (pause in listOf(false, true)) {
            val calls = mutableListOf<Reason>()
            val controller = createController {
                calls += it
                mockk<ContentUriImageLoader>()
            }
            controller.reload(Reason.RESTORE)
            controller.reload(Reason.AUTOMATIC)
            if (pause) controller.rotationEnabled = false
            controller.visible = true
            runCurrent()
            assertEquals(listOf(if (pause) Reason.RESTORE else Reason.AUTOMATIC), calls)
        }
    }

    @Test
    fun pauseAfterScheduledChangeInterruptedTheInitialDecodeRestartsRestoration() = runTest {
        val calls = mutableListOf<Reason>()
        val controller = createController {
            calls += it
            mockk<ContentUriImageLoader>()
        }
        controller.visible = true
        controller.reload(Reason.RESTORE)
        runCurrent()
        controller.reload(Reason.AUTOMATIC)
        runCurrent()
        controller.rotationEnabled = false
        runCurrent()
        assertEquals(listOf(Reason.RESTORE, Reason.AUTOMATIC, Reason.RESTORE), calls)
        controller.onDecodeResult(uploads.last().first, true)
        runCurrent()
        assertEquals(listOf("2"), applied)
    }

    @Test
    fun pauseDuringScreenOffDecodeRestoresWhenVisible() = runTest {
        val calls = mutableListOf<Reason>()
        val controller = createController {
            calls += it
            mockk<ContentUriImageLoader>()
        }
        controller.reload(Reason.RESTORE)
        controller.reload(Reason.AUTOMATIC, skipCrossfade = true)
        runCurrent()
        controller.rotationEnabled = false
        controller.visible = true
        runCurrent()
        assertEquals(listOf(Reason.AUTOMATIC, Reason.RESTORE), calls)
        assertEquals(listOf("0"), restored)
    }

    @Test
    fun pauseAfterFailedScreenOffAdvanceRestoresTheSavedImageBeforeTryingSamples() = runTest {
        val calls = mutableListOf<Pair<Reason, Int?>>()
        val loader = mockk<ContentUriImageLoader>()
        val controller =
            PaperizeRenderController(
                queueWallpaper = { _, _ -> },
                controllerScope = backgroundScope,
                openWallpaper = { reason, index ->
                    calls += reason to index
                    LiveSelection(loader)
                },
                cancelPending = {},
            )
        controller.rotationEnabled = true
        controller.reload(Reason.RESTORE)
        controller.reload(Reason.AUTOMATIC, skipCrossfade = true)
        runCurrent()
        controller.onDecodeResult(loader, false)
        controller.rotationEnabled = false
        controller.visible = true
        runCurrent()
        assertEquals(listOf(Reason.AUTOMATIC to null, Reason.RESTORE to null), calls)
    }

    @Test
    fun pausingCancelsAutomaticRetryAfterFailedRestoreEvenWhenResumedImmediately() = runTest {
        val loader = mockk<ContentUriImageLoader>()
        val controller = createController { loader }
        controller.visible = true
        controller.reload(Reason.RESTORE)
        runCurrent()
        controller.onDecodeResult(loader, false)
        controller.rotationEnabled = false
        controller.rotationEnabled = true
        advanceTimeBy(2000)
        assertEquals(1, uploads.size)
    }

    @Test
    fun failedAutomaticLoaderIsRetiredBeforePause() = runTest {
        val loader = mockk<ContentUriImageLoader>()
        val controller = createController { loader }
        controller.visible = true
        controller.reload(Reason.AUTOMATIC)
        runCurrent()
        controller.onDecodeResult(loader, false)
        controller.rotationEnabled = false
        advanceTimeBy(2000)
        assertEquals(listOf(loader), cancelled)
        assertEquals(1, uploads.size)
        assertTrue(applied.isEmpty())
    }

    @Test
    fun `only the latest successful upload becomes current once`() = runTest {
        val first = mockk<ContentUriImageLoader>()
        val second = mockk<ContentUriImageLoader>()
        val controller = createController { if (uploads.isEmpty()) first else second }
        controller.visible = true
        controller.reload(Reason.MANUAL)
        runCurrent()
        controller.onDecodeResult(first, false)
        advanceTimeBy(1001)
        controller.onDecodeResult(first, true)
        runCurrent()
        assertTrue(applied.isEmpty())
        repeat(2) { controller.onDecodeResult(second, true) }
        runCurrent()
        assertEquals(listOf("1"), applied)
    }

    private val cancelled = mutableListOf<ImageLoader>()
    private val applied = mutableListOf<String>()
    private val restored = mutableListOf<String>()

    private fun TestScope.createController(open: suspend (Reason) -> ImageLoader?) =
        PaperizeRenderController(
                { loader, skip -> uploads.add(loader to skip) },
                backgroundScope,
                openWallpaper = { reason, _ ->
                    val id = uploads.size.toString()
                    open(reason)?.let {
                        LiveSelection(it, applied = { applied.add(id) }, restore = { restored.add(id) })
                    }
                },
                cancelPending = { cancelled.add(it) },
            )
            .apply { rotationEnabled = true }
}
