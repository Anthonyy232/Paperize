package com.anthonyla.paperize.service.wallpaper

import android.app.WallpaperManager
import android.graphics.Bitmap
import android.util.Log
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.StaticScreen
import com.anthonyla.paperize.core.staticScreens
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.Wallpaper
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class WallpaperChangeOutcome(
    val changed: Boolean = false,
    val emptyAlbums: Set<String> = emptySet(),
    val failed: Boolean = false
)

class WallpaperController @Inject constructor(
    private val wallpaperManager: WallpaperManager,
    private val prepare: WallpaperPreparer,
    private val liveWallpaperReload: LiveWallpaperReload
) {
    suspend fun change(screen: ScreenType, settings: ScheduleSettings): WallpaperChangeOutcome {
        return when {
            screen == ScreenType.LIVE -> {
                liveWallpaperReload.request()
                WallpaperChangeOutcome(changed = true)
            }
            screen == ScreenType.BOTH && screen in settings.activeScreens(WallpaperMode.STATIC) ->
                attempt(screen.staticScreens) { changeSynchronized(settings.albumId(screen)!!, settings) }
            else -> attemptEach(screen.staticScreens.map(::listOf)) { (target) ->
                changeSelected(settings.albumId(target.screenType), target, settings)
            }
        }
    }

    private suspend fun changeSelected(
        albumId: String?,
        screen: StaticScreen,
        settings: ScheduleSettings
    ): WallpaperChangeOutcome {
        if (albumId == null) return WallpaperChangeOutcome()
        val prepared = prepareOrNull(albumId, screen, settings)
            ?: return WallpaperChangeOutcome(emptyAlbums = setOf(albumId))
        applyPrepared(prepared, listOf(screen))
        return WallpaperChangeOutcome(changed = true)
    }

    private suspend fun changeSynchronized(albumId: String, settings: ScheduleSettings): WallpaperChangeOutcome {
        val prepared = prepareOrNull(albumId, StaticScreen.HOME, settings)
            ?: return WallpaperChangeOutcome(emptyAlbums = setOf(albumId))
        if (settings.sameStaticPresentation()) {
            applyPrepared(prepared, StaticScreen.entries)
            return WallpaperChangeOutcome(changed = true)
        }
        applyPrepared(prepared, listOf(StaticScreen.HOME))
        val lockOutcome = attempt(listOf(StaticScreen.LOCK)) {
            val lockBitmap = renderOrThrow(prepared.wallpaper, StaticScreen.LOCK, settings)
            applyBitmap(lockBitmap, listOf(StaticScreen.LOCK)) { prepare.complete(prepared, StaticScreen.LOCK) }
            WallpaperChangeOutcome(changed = true)
        }
        return combine(WallpaperChangeOutcome(changed = true), lockOutcome)
    }

    private suspend fun prepareOrNull(
        albumId: String,
        screen: StaticScreen,
        settings: ScheduleSettings
    ): PreparedWallpaper? = try {
        prepare(albumId, screen, settings)
    } catch (_: EmptyAlbumException) {
        null
    }

    private suspend fun applyPrepared(prepared: PreparedWallpaper, screens: List<StaticScreen>) {
        var accepted = false
        try {
            currentCoroutineContext().ensureActive()
            setBitmap(prepared.bitmap, screens)
            accepted = true
            withContext(NonCancellable) {
                screens.forEach { prepare.complete(prepared, it) }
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
    ): WallpaperChangeOutcome {
        val screens = screen.staticScreens.ifEmpty { return WallpaperChangeOutcome() }
        val targets = if (settings.sameStaticPresentation()) listOf(screens) else screens.map(::listOf)
        return attemptEach(targets) { target ->
            val bitmap = renderOrThrow(wallpaper, target.first(), settings)
            applyBitmap(bitmap, target) {
                target.forEach {
                    prepare.completeSpecific(wallpaper.albumId, it, wallpaper.id, settings.shuffleEnabled, startSequenceHere)
                }
            }
            WallpaperChangeOutcome(changed = true)
        }
    }

    suspend fun previous(screen: ScreenType, settings: ScheduleSettings): WallpaperChangeOutcome {
        val synchronized = screen == ScreenType.BOTH && screen in settings.activeScreens(WallpaperMode.STATIC)
        val targets = if (synchronized) listOf(StaticScreen.entries) else screen.staticScreens.map(::listOf)
        return attemptEach(targets) { target -> stepBack(target, settings) }
    }

    private suspend fun stepBack(screens: List<StaticScreen>, settings: ScheduleSettings): WallpaperChangeOutcome {
        val first = screens.first()
        val albumId = settings.albumId(first.screenType) ?: return WallpaperChangeOutcome()
        val (wallpaper, bitmap) = prepare.previousReadable(albumId, first.screenType) { candidate ->
            prepare.render(candidate, first, settings)?.let { candidate to it }
        } ?: return WallpaperChangeOutcome()
        val complete = suspend { prepare.completePrevious(albumId, screens, wallpaper.id) }
        if (screens.size == 1 || settings.sameStaticPresentation()) {
            applyBitmap(bitmap, screens, complete)
        } else {
            applyBitmap(bitmap, listOf(first))
            applyBitmap(renderOrThrow(wallpaper, StaticScreen.LOCK, settings), listOf(StaticScreen.LOCK), complete)
        }
        return WallpaperChangeOutcome(changed = true)
    }

    suspend fun reapply(screen: ScreenType, settings: ScheduleSettings): WallpaperChangeOutcome =
        attemptEach(screen.staticScreens.map(::listOf)) { (target) ->
            val albumId = settings.albumId(target.screenType) ?: return@attemptEach WallpaperChangeOutcome()
            val bitmap = prepare.renderCurrent(albumId, target, settings)
            if (bitmap == null) changeSelected(albumId, target, settings) else {
                applyBitmap(bitmap, listOf(target))
                WallpaperChangeOutcome(changed = true)
            }
        }

    private suspend fun attemptEach(
        targets: List<List<StaticScreen>>,
        action: suspend (List<StaticScreen>) -> WallpaperChangeOutcome
    ): WallpaperChangeOutcome = targets.fold(WallpaperChangeOutcome()) { outcome, target ->
        combine(outcome, attempt(target) { action(target) })
    }

    private suspend fun attempt(
        screens: List<StaticScreen>,
        action: suspend () -> WallpaperChangeOutcome
    ): WallpaperChangeOutcome = runCatchingCancellable { action() }.getOrElse { e ->
        Log.e(TAG, "Error changing ${screens.joinToString(" and ")} wallpaper", e)
        WallpaperChangeOutcome(failed = true)
    }

    private suspend fun renderOrThrow(wallpaper: Wallpaper, screen: StaticScreen, settings: ScheduleSettings): Bitmap =
        prepare.render(wallpaper, screen, settings) ?: error("Unreadable wallpaper ${wallpaper.uri}")

    private suspend fun applyBitmap(bitmap: Bitmap, screens: List<StaticScreen>, onApplied: suspend () -> Unit = {}) {
        try {
            currentCoroutineContext().ensureActive()
            setBitmap(bitmap, screens)
            withContext(NonCancellable) { onApplied() }
        } finally {
            bitmap.recycle()
        }
    }

    private fun combine(first: WallpaperChangeOutcome, second: WallpaperChangeOutcome) = WallpaperChangeOutcome(
        changed = first.changed || second.changed,
        emptyAlbums = first.emptyAlbums + second.emptyAlbums,
        failed = first.failed || second.failed
    )

    private fun ScheduleSettings.sameStaticPresentation() =
        homeEffects == lockEffects && !homeScrollingEnabled

    private val StaticScreen.flag: Int
        get() = when (this) {
            StaticScreen.HOME -> WallpaperManager.FLAG_SYSTEM
            StaticScreen.LOCK -> WallpaperManager.FLAG_LOCK
        }

    /** Zero is setBitmap's documented failure result. */
    private fun setBitmap(bitmap: Bitmap, screens: List<StaticScreen>) {
        val flags = screens.fold(0) { acc, screen -> acc or screen.flag }
        if (wallpaperManager.setBitmap(bitmap, null, true, flags) == 0) {
            throw IOException("WallpaperManager rejected the wallpaper")
        }
    }

    private companion object {
        const val TAG = "WallpaperController"
    }
}
