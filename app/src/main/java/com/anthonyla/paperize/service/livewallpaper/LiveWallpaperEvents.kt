package com.anthonyla.paperize.service.livewallpaper

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.view.GestureDetector
import android.view.MotionEvent
import androidx.core.content.ContextCompat
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.ScheduleSettings
import kotlinx.coroutines.Job

internal class LiveWallpaperEvents(
    private val context: Context,
    private val enableTouch: (Boolean) -> Unit,
    private val enableOffsets: (Boolean) -> Unit,
    private val doubleTap: () -> Unit,
    private val screenOff: () -> Job,
) {
    private var gestureDetector: GestureDetector? = null
    private var screenOffReceiver: BroadcastReceiver? = null
    private var pendingChange: Job? = null
    private var offsets = false

    init {
        enableOffsets(false)
    }

    fun update(settings: ScheduleSettings, mode: WallpaperMode, preview: Boolean = false) {
        val active = mode == WallpaperMode.LIVE && settings.liveAlbumId != null
        enableDoubleTap(!preview && active && settings.liveDoubleTap)
        enableScreenOffChanges(!preview && active && settings.enableChanger && settings.liveChangeOnScreenOff)
        enableParallax(active && settings.liveParallax && settings.liveParallaxIntensity > 0)
    }

    fun onTouchEvent(event: MotionEvent) {
        gestureDetector?.onTouchEvent(event)
    }

    fun close() {
        enableDoubleTap(false)
        enableScreenOffChanges(false)
        enableParallax(false)
    }

    private fun enableParallax(enabled: Boolean) {
        if (enabled == offsets) return
        offsets = enabled
        enableOffsets(enabled)
    }

    private fun enableDoubleTap(enabled: Boolean) {
        if (enabled == (gestureDetector != null)) return
        enableTouch(enabled)
        gestureDetector =
            if (!enabled) null
            else
                GestureDetector(
                    context,
                    object : GestureDetector.SimpleOnGestureListener() {
                        override fun onDoubleTap(e: MotionEvent): Boolean {
                            doubleTap()
                            return true
                        }
                    },
                )
    }

    private fun enableScreenOffChanges(enabled: Boolean) {
        if (enabled == (screenOffReceiver != null)) return
        if (!enabled) {
            context.unregisterReceiver(checkNotNull(screenOffReceiver))
            screenOffReceiver = null
            pendingChange?.cancel()
            pendingChange = null
            return
        }
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    pendingChange?.cancel()
                    pendingChange = screenOff()
                }
            }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        screenOffReceiver = receiver
    }
}
