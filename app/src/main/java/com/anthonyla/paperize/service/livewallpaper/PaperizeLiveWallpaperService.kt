package com.anthonyla.paperize.service.livewallpaper

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.os.PowerManager
import android.util.Log
import android.view.MotionEvent
import android.view.SurfaceHolder
import androidx.core.net.toUri
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.model.frame
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.service.livewallpaper.gl.GLWallpaperService
import com.anthonyla.paperize.service.livewallpaper.renderer.ContentUriImageLoader
import com.anthonyla.paperize.service.livewallpaper.renderer.EmptyImageLoader
import com.anthonyla.paperize.service.livewallpaper.renderer.ImageLoader
import com.anthonyla.paperize.service.livewallpaper.renderer.LiveSelection
import com.anthonyla.paperize.service.livewallpaper.renderer.PaperizeRenderController
import com.anthonyla.paperize.service.livewallpaper.renderer.PaperizeWallpaperRenderer
import com.anthonyla.paperize.service.wallpaper.EmptyAlbumException
import com.anthonyla.paperize.service.wallpaper.LiveWallpaperReload
import com.anthonyla.paperize.service.wallpaper.LiveWallpaperReload.Reason
import com.anthonyla.paperize.service.wallpaper.MAX_WALLPAPER_LOAD_RETRIES
import com.anthonyla.paperize.service.wallpaper.WallpaperPreparer
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@AndroidEntryPoint
class PaperizeLiveWallpaperService : GLWallpaperService() {

    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var wallpaperPreparer: WallpaperPreparer
    @Inject lateinit var liveWallpaperReload: LiveWallpaperReload

    private val engines = mutableSetOf<PaperizeLiveWallpaperEngine>()

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        engines.forEach { it.requestRender() }
    }

    override fun onCreateEngine(): Engine {
        return PaperizeLiveWallpaperEngine()
    }

    inner class PaperizeLiveWallpaperEngine : GLEngine(), PaperizeWallpaperRenderer.Callbacks {

        private lateinit var renderer: PaperizeWallpaperRenderer
        private lateinit var renderController: PaperizeRenderController
        private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        private var currentAlbumId: String? = null
        private var liveIntervalMinutes: Int? = null
        private var liveIntervalJob: Job? = null
        private val engineVisible = MutableStateFlow(false)

        private lateinit var events: LiveWallpaperEvents

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)

            renderer = PaperizeWallpaperRenderer(applicationContext, this)
            renderController =
                PaperizeRenderController(
                    renderer::queueWallpaper,
                    engineScope,
                    ::openWallpaper,
                    cancelPending = renderer::cancelPending,
                )

            events =
                LiveWallpaperEvents(
                    applicationContext,
                    ::setTouchEventsEnabled,
                    ::setOffsetNotificationsEnabled,
                    doubleTap = {
                        renderController.reload(Reason.MANUAL)
                        restartLiveIntervalTimer()
                    },
                    screenOff = ::handleScreenOff,
                )

            setRenderer(renderer)
            engines += this

            observeSettings()

            if (!isPreview)
                engineScope.launch {
                    liveWallpaperReload.requests.collect {
                        renderController.reload(it)
                        restartLiveIntervalTimer()
                    }
                }
        }

        private suspend fun openWallpaper(reason: Reason, sampleIndex: Int?): LiveSelection? {
            if (settingsRepository.getWallpaperMode() != WallpaperMode.LIVE) return LiveSelection(EmptyImageLoader)
            val settings = settingsRepository.getScheduleSettings()
            return try {
                wallpaperPreparer.selectLive(settings, reason, isPreview, sampleIndex) {
                    ContentUriImageLoader.open(contentResolver, it.uri.toUri(), it.frame)
                }
            } catch (_: EmptyAlbumException) {
                Log.w(TAG, "No wallpapers in album ${settings.liveAlbumId}")
                LiveSelection(EmptyImageLoader)
            }
        }

        private fun observeSettings() {
            engineScope.launch {
                combine(
                        settingsRepository.getScheduleSettingsFlow(),
                        settingsRepository.getWallpaperModeFlow(),
                    ) { settings, mode ->
                        Pair(settings, mode)
                    }
                    .collect { (settings, mode) ->
                        val interval = settings.visibleLiveInterval(mode)
                        if (interval != liveIntervalMinutes || settings.liveAlbumId != currentAlbumId) {
                            liveIntervalMinutes = interval
                            restartLiveIntervalTimer()
                        }

                        renderController.rotationEnabled =
                            !isPreview && settings.isRotating(mode) && mode == WallpaperMode.LIVE
                        events.update(settings, mode, isPreview)
                        if (mode != WallpaperMode.LIVE) {
                            currentAlbumId = null
                            return@collect
                        }

                        val albumId = settings.liveAlbumId
                        renderer.updateEffects(settings.liveEffects)
                        renderer.updateParallax(settings.liveParallax, settings.liveParallaxIntensity)
                        renderer.updateScalingType(settings.liveScalingType)
                        renderer.updateAdaptiveBrightness(settings.adaptiveBrightness)
                        renderer.updateBlurFitBackground(settings.blurFitBackground)

                        if (albumId != currentAlbumId) {
                            currentAlbumId = albumId
                            renderController.reload(Reason.RESTORE)
                        }
                    }
            }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            renderController.visible = visible
            engineVisible.value = visible
            restartLiveIntervalTimer()
            super.onVisibilityChanged(visible)
        }

        override fun onOffsetsChanged(
            xOffset: Float,
            yOffset: Float,
            xOffsetStep: Float,
            yOffsetStep: Float,
            xPixelOffset: Int,
            yPixelOffset: Int,
        ) {
            super.onOffsetsChanged(xOffset, yOffset, xOffsetStep, yOffsetStep, xPixelOffset, yPixelOffset)
            renderer.setNormalOffsetX(xOffset)
        }

        override fun onTouchEvent(event: MotionEvent) {
            events.onTouchEvent(event)
            super.onTouchEvent(event)
        }

        override fun onDestroy() {
            engines -= this
            events.close()

            renderer.cancelLoading()

            engineScope.cancel()
            super.onDestroy()
        }

        override fun onDecodeResult(loader: ImageLoader, success: Boolean) =
            renderController.onDecodeResult(loader, success)

        override fun queueEventOnGlThread(event: () -> Unit): Boolean = queueEvent(event)

        private fun handleScreenOff() = engineScope.launch {
            // Some skins draw through the screen-off animation; an always-on display never hides it
            val hidden = withTimeoutOrNull(2.seconds) { engineVisible.first { !it } } != null
            if (!hidden && getSystemService(PowerManager::class.java).isInteractive) {
                Log.d(TAG, "Screen turned back on before wallpaper hid - skipping change")
                return@launch
            }
            renderController.reload(Reason.AUTOMATIC, skipCrossfade = true)
        }

        private fun restartLiveIntervalTimer() {
            liveIntervalJob?.cancel()
            liveIntervalJob = null

            val intervalMinutes = liveIntervalMinutes ?: return
            if (!renderController.visible || isPreview) return

            liveIntervalJob = engineScope.launch {
                while (isActive) {
                    delay(intervalMinutes.minutes)
                    renderController.reload(Reason.AUTOMATIC)
                }
            }
        }
    }

    companion object {
        private const val TAG = "PaperizeLiveWallpaperService"

        fun isActive(context: Context): Boolean =
            WallpaperManager.getInstance(context).wallpaperInfo?.component ==
                ComponentName(context, PaperizeLiveWallpaperService::class.java)
    }
}

internal suspend fun WallpaperPreparer.selectLive(
    settings: ScheduleSettings,
    reason: Reason,
    preview: Boolean,
    sampleIndex: Int? = null,
    open: suspend (Wallpaper) -> ImageLoader?,
): LiveSelection? {
    val albumId = settings.liveAlbumId ?: return LiveSelection(EmptyImageLoader)
    if (preview || reason == Reason.RESTORE) {
        if (sampleIndex == null)
            current(albumId, ScreenType.LIVE)?.let { wallpaper ->
                open(wallpaper)?.let {
                    return LiveSelection(it)
                }
            }
        if (preview || !settings.enableChanger) {
            for (index in (sampleIndex ?: 0) until MAX_WALLPAPER_LOAD_RETRIES) {
                val sample =
                    sampleWallpaper(albumId, index) ?: return if (index == 0) LiveSelection(EmptyImageLoader) else null
                val loader = open(sample) ?: continue
                return LiveSelection(
                    loader,
                    applied = if (preview) null else ({ recordCurrent(albumId, ScreenType.LIVE, sample.id) }),
                    nextSampleIndex = index + 1,
                )
            }
            return null
        }
    }
    if (reason == Reason.AUTOMATIC && !settings.enableChanger) return null
    val order = settings.playbackOrder
    return dequeueReadable(albumId, ScreenType.LIVE, order) { candidate ->
        val loader = open(candidate) ?: return@dequeueReadable null
        LiveSelection(
            loader,
            applied = { recordCurrent(albumId, ScreenType.LIVE, candidate.id) },
            restore = { restoreToQueueFront(albumId, ScreenType.LIVE, candidate.id, order) },
        )
    }
}
