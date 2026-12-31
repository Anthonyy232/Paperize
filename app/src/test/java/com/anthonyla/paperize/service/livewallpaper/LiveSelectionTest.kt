package com.anthonyla.paperize.service.livewallpaper

import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.service.livewallpaper.renderer.ContentUriImageLoader
import com.anthonyla.paperize.service.livewallpaper.renderer.EmptyImageLoader
import com.anthonyla.paperize.service.wallpaper.LiveWallpaperReload.Reason
import com.anthonyla.paperize.service.wallpaper.WallpaperPreparer
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.confirmVerified
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class LiveSelectionTest {
    private val preparer = mockk<WallpaperPreparer>()
    private val settings = ScheduleSettings(liveAlbumId = "a")
    private val current = Wallpaper("image", "a", uri = "u", fileName = "f", dateModified = 0)
    private val loader = mockk<ContentUriImageLoader>()

    @Test
    fun `paused engine recreation restores the applied image without consuming the queue`() = runTest {
        coEvery { preparer.current("a", ScreenType.LIVE) } returns current
        val selection =
            preparer.selectLive(settings, Reason.RESTORE, preview = false) {
                assertEquals(current, it)
                loader
            }
        assertSame(loader, selection?.loader)
        assertNull(selection?.applied)
        coVerify { preparer.current("a", ScreenType.LIVE) }
        confirmVerified(preparer)
    }

    @Test
    fun corruptSavedImageDoesNotSkipTheFirstReadableSample() = runTest {
        coEvery { preparer.current("a", ScreenType.LIVE) } returns current
        val first = current.copy(id = "first")
        coEvery { preparer.sampleWallpaper("a", 0) } returns first
        val saved = checkNotNull(preparer.selectLive(settings, Reason.RESTORE, false) { loader })
        val fallback =
            preparer.selectLive(settings, Reason.RESTORE, false, saved.nextSampleIndex) {
                assertEquals(first, it)
                loader
            }
        assertSame(loader, fallback?.loader)
        assertEquals(1, fallback?.nextSampleIndex)
    }

    @Test
    fun pausedRestoreFallsBackWithoutDequeuingWhenTheSavedFileCannotOpen() = runTest {
        coEvery { preparer.current("a", ScreenType.LIVE) } returns current
        coEvery { preparer.sampleWallpaper("a", 0) } returns current.copy(id = "sample")
        val selected =
            preparer.selectLive(settings, Reason.RESTORE, preview = false) {
                if (it == current) null else loader
            }
        assertSame(loader, selected?.loader)
        coEvery { preparer.recordCurrent("a", ScreenType.LIVE, "sample") } returns Unit
        coVerify(exactly = 0) { preparer.recordCurrent(any(), any(), any()) }
        checkNotNull(selected?.applied).invoke()
        coVerify {
            preparer.current("a", ScreenType.LIVE)
            preparer.sampleWallpaper("a", 0)
            preparer.recordCurrent("a", ScreenType.LIVE, "sample")
        }
        confirmVerified(preparer)
    }

    @Test
    fun pausedRestoreClearsOnlyAnEmptyAlbum() = runTest {
        coEvery { preparer.current("a", ScreenType.LIVE) } returns null
        coEvery { preparer.sampleWallpaper("a", 0) } returns current andThen null
        coEvery { preparer.sampleWallpaper("a", 1) } returns null
        assertNull(preparer.selectLive(settings, Reason.RESTORE, preview = false) { null })
        val empty = preparer.selectLive(settings, Reason.RESTORE, preview = false) { loader }
        assertSame(EmptyImageLoader, empty?.loader)
    }

    @Test
    fun `preview without history reads a sample without consuming or recording it`() = runTest {
        coEvery { preparer.current("a", ScreenType.LIVE) } returns null
        coEvery { preparer.sampleWallpaper("a", 0) } returns current
        val selection = preparer.selectLive(settings, Reason.RESTORE, preview = true) { loader }
        assertSame(loader, selection?.loader)
        assertNull(selection?.applied)
        coVerify {
            preparer.current("a", ScreenType.LIVE)
            preparer.sampleWallpaper("a", 0)
        }
        confirmVerified(preparer)
    }
}
