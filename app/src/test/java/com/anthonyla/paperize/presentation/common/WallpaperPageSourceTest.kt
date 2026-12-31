package com.anthonyla.paperize.presentation.common

import androidx.paging.PagingConfig
import androidx.paging.PagingSource.LoadParams
import androidx.paging.PagingSource.LoadResult
import androidx.paging.PagingState
import androidx.paging.testing.asSnapshot
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.repository.WallpaperPages
import com.anthonyla.paperize.testWallpaper
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperPageSourceTest {
    @Test
    fun `switching to a smaller collection replaces all cached wallpapers`() = runTest {
        fun pages(images: List<Wallpaper>) =
            WallpaperPages(images.size) { start, limit -> images.subList(start, start + limit) }

        val original = List(100) { testWallpaper(id = "old-$it") }
        val replacement = List(7) { testWallpaper(id = "new-$it") }
        val collection = MutableStateFlow(pages(original))
        val wallpapers = collection.wallpaperPages(backgroundScope)

        assertEquals(original, wallpapers.asSnapshot { scrollTo(original.lastIndex) })
        assertEquals(replacement, wallpapers.asSnapshot { collection.value = pages(replacement) })
    }

    @Test
    fun `a jump can page both ways without overlapping or dropping photos`() = runTest {
        val images = List(137) { testWallpaper(id = "$it") }
        val source =
            WallpaperPageSource(
                WallpaperPages(images.size) { start, limit ->
                    images.subList(start, start + limit)
                }
            )
        val state = PagingState<Int, Wallpaper>(emptyList(), 87, PagingConfig(64, initialLoadSize = 64), 0)
        val middle = source.load(LoadParams.Refresh(source.getRefreshKey(state), 64, true)) as LoadResult.Page
        val top = source.load(LoadParams.Prepend(checkNotNull(middle.prevKey), 64, true)) as LoadResult.Page
        val bottom = source.load(LoadParams.Append(checkNotNull(middle.nextKey), 64, true)) as LoadResult.Page
        assertEquals(55, middle.itemsBefore)
        assertEquals(18, middle.itemsAfter)
        assertEquals(images, top.data + middle.data + bottom.data)
        assertNull(top.prevKey)
        assertNull(bottom.nextKey)
    }

    @Test
    fun `an empty collection needs no query and a concurrent deletion invalidates the page`() = runTest {
        val params = LoadParams.Refresh<Int>(null, 64, true)
        val empty = WallpaperPageSource(WallpaperPages(0) { _, _ -> error("Unexpected query") })
        assertTrue((empty.load(params) as LoadResult.Page).data.isEmpty())
        val stale = WallpaperPageSource(WallpaperPages(5) { _, _ -> emptyList() })
        assertTrue(stale.load(params) is LoadResult.Invalid)
    }

    @Test
    fun `a failed page is retryable while cancellation propagates`() = runTest {
        val params = LoadParams.Refresh<Int>(null, 64, true)
        val failed = WallpaperPageSource(WallpaperPages(1) { _, _ -> throw IOException() })
        assertTrue(failed.load(params) is LoadResult.Error)
        val cancelled = WallpaperPageSource(WallpaperPages(1) { _, _ -> throw CancellationException() })
        assertTrue(runCatching { cancelled.load(params) }.exceptionOrNull() is CancellationException)
    }
}
