package com.anthonyla.paperize.service.livewallpaper.renderer

import android.util.Log
import com.anthonyla.paperize.core.runCatchingCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * On the engine's main dispatcher, cancelled by its scope.
 * [openCurrentArtwork] returns null while nothing is readable: the shown wallpaper stays, retried with a growing delay.
 */
class PaperizeRenderController(
    private val queueWallpaper: (ImageLoader, Boolean) -> Unit,
    private val controllerScope: CoroutineScope,
    private val openCurrentArtwork: suspend () -> ImageLoader?
) {
    var visible = false
        set(value) {
            field = value
            if (value && hasPendingReload) reloadCurrentArtwork()
        }

    private var isLoading = false
    private var hasPendingReload = false
    private var retryJob: Job? = null
    private var retryDelay = FIRST_RETRY_DELAY

    /** Deferred until visible and any running selection has finished. */
    fun reloadCurrentArtwork() {
        if (!visible || isLoading) {
            hasPendingReload = true
            return
        }
        hasPendingReload = false
        executeReload()
    }

    /** While the screen is dark: no crossfade. */
    fun forceReloadCurrentArtwork() {
        if (isLoading) return
        hasPendingReload = false
        executeReload(skipCrossfade = true)
    }

    private fun executeReload(skipCrossfade: Boolean = false) {
        retryJob?.cancel()
        isLoading = true
        controllerScope.launch {
            try {
                runCatchingCancellable {
                    val loader = openCurrentArtwork()
                    if (loader == null) {
                        retryLater()
                    } else {
                        retryDelay = FIRST_RETRY_DELAY
                        if (isActive && !hasPendingReload) queueWallpaper(loader, skipCrossfade)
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

    private fun retryLater() {
        retryJob = controllerScope.launch {
            delay(retryDelay)
            retryDelay = (retryDelay * 2).coerceAtMost(MAX_RETRY_DELAY)
            reloadCurrentArtwork()
        }
    }

    private companion object {
        const val TAG = "PaperizeRenderController"
        val FIRST_RETRY_DELAY = 1.seconds
        val MAX_RETRY_DELAY = 1.minutes
    }
}
