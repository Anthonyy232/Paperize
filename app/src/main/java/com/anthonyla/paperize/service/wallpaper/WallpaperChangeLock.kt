package com.anthonyla.paperize.service.wallpaper

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class WallpaperChangeLock internal constructor(private val controller: WallpaperController) {
    private val mutex = Mutex()

    suspend fun <T> withController(block: suspend (WallpaperController) -> T): T = mutex.withLock { block(controller) }
}
