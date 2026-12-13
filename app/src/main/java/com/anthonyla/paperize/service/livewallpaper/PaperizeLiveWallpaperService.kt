package com.anthonyla.paperize.service.livewallpaper

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.PowerManager
import android.util.Log
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.widget.Toast
import androidx.core.net.toUri
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.service.livewallpaper.gl.GLWallpaperService
import com.anthonyla.paperize.service.livewallpaper.renderer.ContentUriImageLoader
import com.anthonyla.paperize.service.livewallpaper.renderer.EmptyImageLoader
import com.anthonyla.paperize.service.livewallpaper.renderer.ImageLoader
import com.anthonyla.paperize.service.livewallpaper.renderer.PaperizeRenderController
import com.anthonyla.paperize.service.livewallpaper.renderer.PaperizeWallpaperRenderer
import com.anthonyla.paperize.service.wallpaper.EmptyAlbumException
import com.anthonyla.paperize.service.wallpaper.LiveWallpaperReload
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

    inner class PaperizeLiveWallpaperEngine : GLEngine(),
        PaperizeWallpaperRenderer.Callbacks {

        private lateinit var renderer: PaperizeWallpaperRenderer
        private lateinit var renderController: PaperizeRenderController
        private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        private var currentAlbumId: String? = null
        private var hasShownParallaxWarning = false
        private var liveIntervalMinutes: Int? = null
        private var liveIntervalJob: Job? = null
        private val engineVisible = MutableStateFlow(false)

        private lateinit var events: LiveWallpaperEvents

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)

            renderer = PaperizeWallpaperRenderer(applicationContext, this)
            renderController =
                PaperizeRenderController(renderer::queueWallpaper, engineScope, ::openNextWallpaper)

            events = LiveWallpaperEvents(
                applicationContext, ::setTouchEventsEnabled, ::setOffsetNotificationsEnabled,
                doubleTap = {
                    renderController.reloadCurrentArtwork()
                    restartLiveIntervalTimer()
                },
                screenOff = ::handleScreenOff
            )

            setRenderer(renderer)
            engines += this

            observeSettings()

            engineScope.launch {
                liveWallpaperReload.requests.collect {
                    renderController.reloadCurrentArtwork()
                    restartLiveIntervalTimer()
                }
            }
        }

        private suspend fun openNextWallpaper(): ImageLoader? {
            if (settingsRepository.getWallpaperMode() != WallpaperMode.LIVE) return EmptyImageLoader
            val settings = settingsRepository.getScheduleSettings()
            val albumId = settings.liveAlbumId ?: return EmptyImageLoader

            return try {
                val loader = wallpaperPreparer.dequeueReadable(albumId, ScreenType.LIVE, settings.shuffleEnabled) { candidate ->
                    ContentUriImageLoader.open(contentResolver, candidate.uri.toUri())
                }
                if (loader == null) Log.w(TAG, "No readable wallpaper in album $albumId")
                loader
            } catch (_: EmptyAlbumException) {
                Log.w(TAG, "No wallpapers in album $albumId")
                EmptyImageLoader
            }
        }

        private fun observeSettings() {
            engineScope.launch {
                combine(
                    settingsRepository.getScheduleSettingsFlow(),
                    settingsRepository.getWallpaperModeFlow()
                ) { settings, mode ->
                    Pair(settings, mode)
                }.collect { (settings, mode) ->
                    val interval = settings.visibleLiveInterval(mode)
                    if (interval != liveIntervalMinutes || settings.liveAlbumId != currentAlbumId) {
                        liveIntervalMinutes = interval
                        restartLiveIntervalTimer()
                    }

                    events.update(settings, mode)
                    if (mode != WallpaperMode.LIVE) {
                        return@collect
                    }

                    val albumId = settings.liveAlbumId
                    renderer.updateEffects(settings.liveEffects)
                    renderer.updateParallax(settings.liveParallax, settings.liveParallaxIntensity)
                    renderer.updateScalingType(settings.liveScalingType)
                    renderer.updateAdaptiveBrightness(settings.adaptiveBrightness)
                    renderer.updateBlurFitBackground(settings.blurFitBackground)

                    if (settings.liveParallax && !hasShownParallaxWarning && launcherMayIgnoreParallax()) {
                        hasShownParallaxWarning = true
                        Toast.makeText(
                            applicationContext,
                            R.string.parallax_may_not_work,
                            Toast.LENGTH_LONG
                        ).show()
                    }

                    if (albumId != currentAlbumId) {
                        currentAlbumId = albumId
                        renderController.reloadCurrentArtwork()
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
            yPixelOffset: Int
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

        override fun queueEventOnGlThread(event: () -> Unit): Boolean = queueEvent(event)

        private fun handleScreenOff() = engineScope.launch {
            // Some skins draw through the screen-off animation; an always-on display never hides it
            val hidden = withTimeoutOrNull(2.seconds) { engineVisible.first { !it } } != null
            if (!hidden && getSystemService(PowerManager::class.java).isInteractive) {
                Log.d(TAG, "Screen turned back on before wallpaper hid - skipping change")
                return@launch
            }
            renderController.forceReloadCurrentArtwork()
        }

        private fun restartLiveIntervalTimer() {
            liveIntervalJob?.cancel()
            liveIntervalJob = null

            val intervalMinutes = liveIntervalMinutes ?: return
            if (!renderController.visible || isPreview) return

            liveIntervalJob = engineScope.launch {
                while (isActive) {
                    delay(intervalMinutes.minutes)
                    renderController.reloadCurrentArtwork()
                }
            }
        }
    }

    companion object {
        private const val TAG = "PaperizeLiveWallpaperService"

        // Stock launchers that often report no scroll offsets
        private val PARALLAX_ISSUE_MANUFACTURERS =
            setOf("SAMSUNG", "XIAOMI", "HUAWEI", "OPPO", "VIVO", "REALME", "ONEPLUS")

        private fun launcherMayIgnoreParallax(): Boolean =
            Build.MANUFACTURER.uppercase().let { maker -> PARALLAX_ISSUE_MANUFACTURERS.any(maker::contains) }

        fun isActive(context: Context): Boolean =
            WallpaperManager.getInstance(context).wallpaperInfo?.component ==
                ComponentName(context, PaperizeLiveWallpaperService::class.java)
    }
}
