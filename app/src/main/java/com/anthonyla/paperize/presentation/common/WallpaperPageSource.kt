package com.anthonyla.paperize.presentation.common

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.cachedIn
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.SortOption
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.repository.WallpaperPages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn

@OptIn(ExperimentalCoroutinesApi::class)
fun <T : Any> StateFlow<SortOption>.sortedContents(scope: CoroutineScope, source: (SortOption) -> Flow<T>) =
    flatMapLatest(source).flowOn(Dispatchers.Default).stateWhileSubscribed(scope, null).filterNotNull()

@OptIn(ExperimentalCoroutinesApi::class)
fun Flow<WallpaperPages>.wallpaperPages(scope: CoroutineScope) = flatMapLatest { pages ->
    Pager(
            PagingConfig(pageSize = 64, initialLoadSize = 64, prefetchDistance = 16, maxSize = 320, jumpThreshold = 192)
        ) {
            WallpaperPageSource(pages)
        }
        .flow
}
    .cachedIn(scope)

internal class WallpaperPageSource(private val pages: WallpaperPages) : PagingSource<Int, Wallpaper>() {
    override val jumpingSupported = true

    override fun getRefreshKey(state: PagingState<Int, Wallpaper>) =
        state.anchorPosition?.let { (it - state.config.initialLoadSize / 2).coerceAtLeast(0) }

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, Wallpaper> {
        val key = (params.key ?: 0).coerceAtMost(pages.count)
        val prepend = params is LoadParams.Prepend
        val start = if (prepend) maxOf(0, key - params.loadSize) else key
        val end = if (prepend) key else minOf(pages.count, start + params.loadSize)
        val photos =
            if (start == end) emptyList()
            else
                runCatchingCancellable {
                    pages.load(start, end - start)
                }
                    .getOrElse {
                        return LoadResult.Error(it)
                    }
        if (photos.size != end - start) return LoadResult.Invalid()
        return LoadResult.Page(
            data = photos,
            prevKey = start.takeIf { it > 0 },
            nextKey = end.takeIf { it < pages.count },
            itemsBefore = start,
            itemsAfter = pages.count - end,
        )
    }
}
