package com.anthonyla.paperize.service.wallpaper

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class WallpaperChangeLock @Inject constructor(private val controller: WallpaperController) {
    private val mutex = Mutex()

    suspend fun <T> withController(block: suspend (WallpaperController) -> T): T = mutex.withLock { block(controller) }
}
