package com.anthonyla.paperize.service.livewallpaper.renderer

import android.util.Log
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.service.wallpaper.MAX_WALLPAPER_LOAD_RETRIES
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class PaperizeRenderController(
    private val queueWallpaper: (ImageLoader, Boolean) -> Unit,
    private val controllerScope: CoroutineScope,
    private val openCurrentArtwork: suspend () -> ImageLoader?
) {
    var visible = false
        set(value) {
            field = value
            if (value && hasPendingReload) requestReload()
        }

    private var queuedLoader: ImageLoader? = null
    private var decodeFailures = 0
    private var isLoading = false
    private var hasPendingReload = false
    private var retryJob: Job? = null
    private var retryDelay = FIRST_RETRY_DELAY

    fun onDecodeResult(loader: ImageLoader, success: Boolean) {
        if (queuedLoader !== loader || hasPendingReload || loader === EmptyImageLoader) return
        retryJob?.cancel()
        if (success) {
            resetRetries()
        } else if (++decodeFailures < MAX_WALLPAPER_LOAD_RETRIES) {
            retryLater()
        }
    }

    fun reloadCurrentArtwork() {
        resetRetries()
        requestReload()
    }

    private fun requestReload() {
        if (!visible || isLoading) {
            hasPendingReload = true
            return
        }
        hasPendingReload = false
        executeReload()
    }

    fun forceReloadCurrentArtwork() {
        if (isLoading) return
        hasPendingReload = false
        resetRetries()
        executeReload(skipCrossfade = true)
    }

    private fun executeReload(skipCrossfade: Boolean = false) {
        retryJob?.cancel()
        queuedLoader = null
        isLoading = true
        controllerScope.launch {
            try {
                runCatchingCancellable {
                    val loader = openCurrentArtwork()
                    if (loader == null) {
                        retryLater()
                    } else if (isActive && !hasPendingReload) {
                        queuedLoader = loader
                        queueWallpaper(loader, skipCrossfade)
                    } else {
                        loader.releasePendingFile()
                    }
                }.onFailure { e ->
                    Log.e(TAG, "Error reloading wallpaper", e)
                    retryLater()
                }
            } finally {
                isLoading = false
                if (isActive && hasPendingReload && visible) {
                    reloadCurrentArtwork()
                }
            }
        }
    }

    private fun resetRetries() {
        decodeFailures = 0
        retryDelay = FIRST_RETRY_DELAY
    }

    private fun retryLater() {
        retryJob = controllerScope.launch {
            delay(retryDelay)
            retryDelay = (retryDelay * 2).coerceAtMost(MAX_RETRY_DELAY)
            requestReload()
        }
    }

    private companion object {
        const val TAG = "PaperizeRenderController"
        val FIRST_RETRY_DELAY = 1.seconds
        val MAX_RETRY_DELAY = 1.minutes
    }
}
