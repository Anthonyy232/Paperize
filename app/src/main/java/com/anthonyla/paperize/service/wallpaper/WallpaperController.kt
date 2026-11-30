package com.anthonyla.paperize.service.wallpaper

import android.app.WallpaperManager
import android.graphics.Bitmap
import com.anthonyla.paperize.core.EmptyAlbumException
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.util.setBitmapChecked
import com.anthonyla.paperize.domain.model.PreparedWallpaper
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.usecase.ChangeWallpaperUseCase
import com.anthonyla.paperize.service.LiveWallpaperReload
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class WallpaperChangeOutcome(val changed: Boolean = false, val emptyAlbums: Set<String> = emptySet())

/** Call while holding WallpaperChangeLock so applying and resetting schedules stay ordered. */
class WallpaperController @Inject constructor(
    private val wallpaperManager: WallpaperManager,
    private val prepare: ChangeWallpaperUseCase,
    private val liveWallpaperReload: LiveWallpaperReload
) {
    suspend fun change(screen: ScreenType, settings: ScheduleSettings): WallpaperChangeOutcome = when (screen) {
        ScreenType.LIVE -> {
            liveWallpaperReload.request()
            WallpaperChangeOutcome(changed = true)
        }
        ScreenType.HOME, ScreenType.LOCK -> changeSelected(settings.albumId(screen), screen, settings)
        ScreenType.BOTH -> {
            val home = settings.homeAlbumId
            if (home != null && home == settings.lockAlbumId && !settings.separateSchedules) {
                changeSynchronized(home, settings)
            } else {
                combine(
                    changeSelected(home, ScreenType.HOME, settings),
                    changeSelected(settings.lockAlbumId, ScreenType.LOCK, settings)
                )
            }
        }
    }

    private suspend fun changeSelected(
        albumId: String?,
        screen: ScreenType,
        settings: ScheduleSettings
    ): WallpaperChangeOutcome {
        if (albumId == null) return WallpaperChangeOutcome()
        val prepared = prepareOrNull(albumId, screen, settings)
            ?: return WallpaperChangeOutcome(emptyAlbums = setOf(albumId))
        applyPrepared(prepared, screen)
        return WallpaperChangeOutcome(changed = true)
    }

    private suspend fun changeSynchronized(albumId: String, settings: ScheduleSettings): WallpaperChangeOutcome {
        val prepared = prepareOrNull(albumId, ScreenType.HOME, settings)
            ?: return WallpaperChangeOutcome(emptyAlbums = setOf(albumId))
        if (settings.sameStaticPresentation()) {
            applyPrepared(prepared, ScreenType.BOTH)
        } else {
            applyPrepared(prepared, ScreenType.HOME)
            val lockBitmap = renderOrThrow(prepared.wallpaper, ScreenType.LOCK, settings)
            applyBitmap(lockBitmap, ScreenType.LOCK) { prepare.complete(prepared, ScreenType.LOCK) }
        }
        return WallpaperChangeOutcome(changed = true)
    }

    /** Null if the album is empty. */
    private suspend fun prepareOrNull(
        albumId: String,
        screen: ScreenType,
        settings: ScheduleSettings
    ): PreparedWallpaper? = try {
        prepare(albumId, screen, settings)
    } catch (_: EmptyAlbumException) {
        null
    }

    private suspend fun applyPrepared(prepared: PreparedWallpaper, screen: ScreenType) {
        var accepted = false
        try {
            currentCoroutineContext().ensureActive()
            wallpaperManager.setBitmapChecked(prepared.bitmap, screen.flags())
            accepted = true
            // Once Android accepts the bitmap, cancellation must not leave our current item stale.
            withContext(NonCancellable) {
                screen.staticScreens().forEach { prepare.complete(prepared, it) }
            }
        } catch (e: Exception) {
            if (!accepted) withContext(NonCancellable) { prepare.restore(prepared) }
            throw e
        } finally {
            prepared.bitmap.recycle()
        }
    }

    suspend fun applySpecific(
        wallpaper: Wallpaper,
        screen: ScreenType,
        settings: ScheduleSettings,
        startSequenceHere: Boolean
    ) {
        val targets = if (screen == ScreenType.BOTH && !settings.sameStaticPresentation()) {
            listOf(ScreenType.HOME, ScreenType.LOCK)
        } else listOf(screen)
        for (target in targets) {
            val renderScreen = if (target == ScreenType.BOTH) ScreenType.HOME else target
            val bitmap = renderOrThrow(wallpaper, renderScreen, settings)
            applyBitmap(bitmap, target) {
                target.staticScreens().forEach {
                    prepare.completeSpecific(wallpaper.albumId, it, wallpaper.id, settings.shuffleEnabled, startSequenceHere)
                }
            }
        }
    }

    suspend fun reapply(screen: ScreenType, settings: ScheduleSettings): WallpaperChangeOutcome {
        if (screen == ScreenType.LIVE) return WallpaperChangeOutcome()
        var outcome = WallpaperChangeOutcome()
        for (target in screen.staticScreens()) {
            val albumId = settings.albumId(target) ?: continue
            val bitmap = prepare.renderCurrent(albumId, target, settings)
            val result = if (bitmap == null) changeSelected(albumId, target, settings) else {
                applyBitmap(bitmap, target)
                WallpaperChangeOutcome(changed = true)
            }
            outcome = combine(outcome, result)
        }
        return outcome
    }

    private suspend fun renderOrThrow(wallpaper: Wallpaper, screen: ScreenType, settings: ScheduleSettings): Bitmap =
        prepare.render(wallpaper, screen, settings) ?: error("Unreadable wallpaper ${wallpaper.uri}")

    private suspend fun applyBitmap(bitmap: Bitmap, screen: ScreenType, onApplied: suspend () -> Unit = {}) {
        try {
            currentCoroutineContext().ensureActive()
            wallpaperManager.setBitmapChecked(bitmap, screen.flags())
            withContext(NonCancellable) { onApplied() }
        } finally {
            bitmap.recycle()
        }
    }

    private fun combine(first: WallpaperChangeOutcome, second: WallpaperChangeOutcome) = WallpaperChangeOutcome(
        changed = first.changed || second.changed, emptyAlbums = first.emptyAlbums + second.emptyAlbums
    )

    private fun ScheduleSettings.sameStaticPresentation() =
        homeEffects == lockEffects && !homeScrollingEnabled

    private fun ScreenType.staticScreens() = if (this == ScreenType.BOTH) listOf(ScreenType.HOME, ScreenType.LOCK) else listOf(this)

    private fun ScreenType.flags(): Int = when (this) {
        ScreenType.HOME -> WallpaperManager.FLAG_SYSTEM
        ScreenType.LOCK -> WallpaperManager.FLAG_LOCK
        ScreenType.BOTH -> WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
        ScreenType.LIVE -> error("Live wallpaper is applied by its engine")
    }
}
