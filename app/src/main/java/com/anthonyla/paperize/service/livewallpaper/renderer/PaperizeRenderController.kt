package com.anthonyla.paperize.service.livewallpaper.renderer

import android.util.Log
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.service.wallpaper.LiveWallpaperReload.Reason
import com.anthonyla.paperize.service.wallpaper.MAX_WALLPAPER_LOAD_RETRIES
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class LiveSelection(
    val loader: ImageLoader,
    val applied: (suspend () -> Unit)? = null,
    val restore: (suspend () -> Unit)? = null,
    val nextSampleIndex: Int = 0,
)

internal class PaperizeRenderController(
    private val queueWallpaper: (ImageLoader, Boolean) -> Unit,
    private val controllerScope: CoroutineScope,
    private val openWallpaper: suspend (Reason, Int?) -> LiveSelection?,
    private val cancelPending: (ImageLoader) -> Unit,
) {
    var visible = false
        set(value) {
            field = value
            if (value) pending?.let { requestReload(it) }
        }

    var rotationEnabled = false
        set(value) {
            field = value
            if (value) return
            if (pending == Reason.AUTOMATIC) pending = null
            if (restoreOnPause && pending == null && !restoring) pending = Reason.RESTORE
            if (currentReason == Reason.AUTOMATIC) {
                resetRetries()
                selectionJob?.cancel()
                queued?.let {
                    cancelPending(it.loader)
                    it.restore?.let(::finish)
                }
                queued = null
                if (visible) pending?.let { requestReload(it) }
            }
        }

    private var pending: Reason? = null
    private var restoreOnPause = false
    private var currentReason = Reason.RESTORE
    private val restoring: Boolean
        get() = currentReason == Reason.RESTORE && (selectionJob?.isActive == true || queued != null)

    private var selectionJob: Job? = null
    private var queued: LiveSelection? = null
    private var decodeFailures = 0
    private var sampleIndex: Int? = null
    private var retryJob: Job? = null
    private var retryDelay = FIRST_RETRY_DELAY

    fun onDecodeResult(loader: ImageLoader, success: Boolean) {
        val selection = queued ?: return
        if (selection.loader !== loader) return
        queued = null
        if (loader === EmptyImageLoader) return
        if (success) {
            restoreOnPause = false
            resetRetries()
            selection.applied?.let(::finish)
        } else {
            cancelPending(loader)
            if (pending == null && ++decodeFailures < MAX_WALLPAPER_LOAD_RETRIES) {
                sampleIndex = selection.nextSampleIndex
                retryLater(if (currentReason == Reason.RESTORE && rotationEnabled) Reason.AUTOMATIC else currentReason)
            }
        }
    }

    private fun finish(action: suspend () -> Unit) {
        controllerScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) { action() }
        }
    }

    fun reload(reason: Reason, skipCrossfade: Boolean = false) {
        if (reason == Reason.AUTOMATIC && (!rotationEnabled || pending == Reason.MANUAL)) return
        resetRetries()
        requestReload(reason, skipCrossfade)
    }

    private fun requestReload(reason: Reason, skipCrossfade: Boolean = false) {
        if (reason == Reason.AUTOMATIC && !rotationEnabled) return
        restoreOnPause = reason == Reason.AUTOMATIC && (pending == Reason.RESTORE || restoring || restoreOnPause)
        if (selectionJob?.isActive == true || (!visible && !skipCrossfade)) {
            pending = reason
            return
        }
        pending = null
        queued?.let { cancelPending(it.loader) }
        queued = null
        currentReason = reason
        selectionJob = controllerScope.launch {
            try {
                runCatchingCancellable {
                    val selection = openWallpaper(reason, sampleIndex)
                    if (selection == null) {
                        sampleIndex = null
                        if (isActive && pending == null) retryLater(reason)
                    } else if (isActive && pending == null) {
                        queued = selection
                        queueWallpaper(selection.loader, skipCrossfade)
                    } else {
                        selection.loader.releasePendingFile()
                    }
                }
                    .onFailure { e ->
                        Log.e(TAG, "Error reloading wallpaper", e)
                        if (isActive && pending == null) retryLater(reason)
                    }
            } finally {
                if (isActive) {
                    selectionJob = null
                    if (visible) pending?.let { requestReload(it) }
                }
            }
        }
    }

    private fun resetRetries() {
        retryJob?.cancel()
        decodeFailures = 0
        sampleIndex = null
        retryDelay = FIRST_RETRY_DELAY
    }

    private fun retryLater(reason: Reason) {
        currentReason = reason
        retryJob = controllerScope.launch {
            delay(retryDelay)
            retryDelay = (retryDelay * 2).coerceAtMost(MAX_RETRY_DELAY)
            requestReload(reason)
        }
    }

    private companion object {
        const val TAG = "PaperizeRenderController"
        val FIRST_RETRY_DELAY = 1.seconds
        val MAX_RETRY_DELAY = 1.minutes
    }
}
