package com.anthonyla.paperize.service.wallpaper

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

@Singleton
class LiveWallpaperReload @Inject constructor() {
    enum class Reason {
        RESTORE,
        AUTOMATIC,
        MANUAL,
    }

    private val _requests = MutableSharedFlow<Reason>(extraBufferCapacity = 1)
    val requests: SharedFlow<Reason> = _requests.asSharedFlow()

    fun request(reason: Reason) {
        _requests.tryEmit(reason)
    }
}
