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
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class WallpaperChangeOutcome(
    val changed: Boolean = false,
    val emptyAlbums: Set<String> = emptySet(),
    val failed: Boolean = false
)

class WallpaperController @Inject constructor(
    private val wallpaperManager: WallpaperManager,
    private val prepare: WallpaperPreparer,
    private val wallpaperRepository: WallpaperRepository,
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
        startSequenceHere: Boolean,
        horizontalBias: Float
    ): WallpaperChangeOutcome {
        val screens = screen.staticScreens.ifEmpty { return WallpaperChangeOutcome() }
        // A scrolling home shows the full width, so setting it leaves the framing alone
        val reframed = horizontalBias != wallpaper.horizontalBias && screens.any { !settings.keepsOverflow(it) }
        val framed = if (reframed) wallpaper.copy(horizontalBias = horizontalBias) else wallpaper
        if (reframed) wallpaperRepository.setHorizontalBias(framed.id, horizontalBias)
        val targets = if (settings.sameStaticPresentation()) listOf(screens) else screens.map(::listOf)
        val applied = attemptEach(targets) { target ->
            val bitmap = renderOrThrow(framed, target.first(), settings)
            applyBitmap(bitmap, target) {
                target.forEach {
                    prepare.completeSpecific(framed.albumId, it, framed.id, settings.shuffleEnabled, startSequenceHere)
                }
            }
            WallpaperChangeOutcome(changed = true)
        }
        if (!reframed) return applied
        // Another screen showing this image would keep the old framing until its next re-render
        val others = settings.activeScreens(WallpaperMode.STATIC).flatMap { it.staticScreens } - screens
        return others.filterNot(settings::keepsOverflow).map { other ->
            attempt(listOf(other)) {
                val current = wallpaperRepository.getCurrentWallpaperFlow(settings.albumId(other.screenType)!!, other.screenType).first()
                if (current?.id == framed.id) applyBitmap(renderOrThrow(framed, other, settings), listOf(other))
                WallpaperChangeOutcome()
            }
        }.fold(applied, ::combine)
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
