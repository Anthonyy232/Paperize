package com.anthonyla.paperize.service.wallpaper

import android.app.WallpaperManager
import android.graphics.Bitmap
import android.util.Log
import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.StaticScreen
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.core.staticScreens
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.model.WallpaperFrame
import com.anthonyla.paperize.domain.model.frame
import com.anthonyla.paperize.domain.model.withFrame
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.service.image.processBitmap
import java.io.IOException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class WallpaperChangeOutcome(
    val changed: Boolean = false,
    val emptyAlbums: Set<String> = emptySet(),
    val failed: Boolean = false,
)

class WallpaperController
internal constructor(
    private val wallpaperManager: WallpaperManager,
    private val prepare: WallpaperPreparer,
    private val wallpapers: WallpaperRepository,
    private val liveWallpaperReload: LiveWallpaperReload,
) {
    suspend fun change(
        screen: ScreenType,
        settings: ScheduleSettings,
        reason: LiveWallpaperReload.Reason = LiveWallpaperReload.Reason.MANUAL,
    ): WallpaperChangeOutcome {
        return when {
            screen == ScreenType.LIVE -> {
                liveWallpaperReload.request(reason)
                WallpaperChangeOutcome(changed = true)
            }
            screen == ScreenType.BOTH && screen in settings.activeScreens(WallpaperMode.STATIC) ->
                attempt(screen.staticScreens) { changeSynchronized(settings.albumId(screen)!!, settings) }
            else -> changeEach(screen.staticScreens, settings)
        }
    }

    private suspend fun changeEach(screens: List<StaticScreen>, settings: ScheduleSettings): WallpaperChangeOutcome =
        attemptEach(screens.map(::listOf)) { (target) ->
            changeSelected(settings.albumId(target.screenType), target, settings)
        }

    private suspend fun changeSelected(
        albumId: String?,
        screen: StaticScreen,
        settings: ScheduleSettings,
    ): WallpaperChangeOutcome {
        if (albumId == null) return WallpaperChangeOutcome()
        val prepared =
            prepareOrNull(albumId, screen, settings) ?: return WallpaperChangeOutcome(emptyAlbums = setOf(albumId))
        return applyPrepared(prepared, listOf(screen), settings)
    }

    private suspend fun changeSynchronized(albumId: String, settings: ScheduleSettings): WallpaperChangeOutcome {
        val prepared =
            prepareOrNull(albumId, StaticScreen.HOME, settings)
                ?: return WallpaperChangeOutcome(emptyAlbums = setOf(albumId))
        if (settings.canShareDecode()) return applyPrepared(prepared, StaticScreen.entries, settings)
        val homeOutcome = applyPrepared(prepared, listOf(StaticScreen.HOME), settings)
        val lockOutcome =
            attempt(listOf(StaticScreen.LOCK)) {
                val lockBitmap = renderOrThrow(prepared.wallpaper, StaticScreen.LOCK, settings)
                applyBitmap(lockBitmap, listOf(StaticScreen.LOCK), settings) { prepare.complete(prepared, it) }
            }
        return combine(homeOutcome, lockOutcome)
    }

    private suspend fun prepareOrNull(
        albumId: String,
        screen: StaticScreen,
        settings: ScheduleSettings,
    ): PreparedWallpaper? =
        try {
            prepare(albumId, screen, settings)
        } catch (_: EmptyAlbumException) {
            null
        }

    private suspend fun applyPrepared(
        prepared: PreparedWallpaper,
        screens: List<StaticScreen>,
        settings: ScheduleSettings,
    ) =
        applyBitmap(prepared.bitmap, screens, settings, onRejected = { prepare.restore(prepared) }) {
            prepare.complete(prepared, it)
        }

    suspend fun applySpecific(
        wallpaperId: String,
        screen: ScreenType,
        settings: ScheduleSettings,
        startSequenceHere: Boolean,
        frame: WallpaperFrame? = null,
    ): WallpaperChangeOutcome? {
        val screens =
            screen.staticScreens.ifEmpty {
                return WallpaperChangeOutcome()
            }
        val wallpaper = wallpapers.getWallpaperById(wallpaperId) ?: return null
        val newFrame = frame?.takeIf {
            it != wallpaper.frame &&
                settings.scalingType == ScalingType.FILL &&
                (StaticScreen.LOCK in screens || !settings.scrollsHome)
        }
        val selected = newFrame?.let(wallpaper::withFrame) ?: wallpaper
        val targets = if (settings.canShareDecode()) listOf(screens) else screens.map(::listOf)
        val order = settings.staticPlaybackOrder(selected.albumId)
        val advanceHome =
            screen == ScreenType.LOCK &&
                settings.homeAlbumId == selected.albumId &&
                ScreenType.BOTH in settings.activeScreens(WallpaperMode.STATIC)
        val outcome =
            attemptEach(targets) { target ->
                val bitmap = renderOrThrow(selected, target.first(), settings)
                applyBitmap(bitmap, target, settings) {
                    prepare.completeSpecific(selected.albumId, it, selected.id, order, startSequenceHere, advanceHome)
                }
            }
        if (newFrame == null || !outcome.changed || outcome.failed) return outcome
        return runCatchingCancellable {
            withContext(NonCancellable) { wallpapers.setFrame(wallpaperId, newFrame) }
            outcome
        }
            .getOrElse {
                Log.e(TAG, "Could not save framing for $wallpaperId", it)
                outcome.copy(failed = true)
            }
    }

    suspend fun reapply(screen: ScreenType, settings: ScheduleSettings): WallpaperChangeOutcome {
        val screens = screen.staticScreens
        val current = screens.associateWith { target ->
            runCatchingCancellable { wallpapers.displayedWallpaper(target).first() }
        }
        val home = current[StaticScreen.HOME]?.getOrNull()
        val shared = home != null && home == current[StaticScreen.LOCK]?.getOrNull() && settings.canShareDecode()
        val missing = mutableListOf<StaticScreen>()
        val reapplied =
            attemptEach(if (shared) listOf(screens) else screens.map(::listOf)) { targets ->
                val first = targets.first()
                val bitmap = current.getValue(first).getOrThrow()?.let { prepare.render(it, first, settings) }
                if (bitmap != null) return@attemptEach applyBitmap(bitmap, targets, settings)
                missing += targets
                WallpaperChangeOutcome()
            }
        if (missing.isEmpty()) return reapplied
        val replacement = missing.singleOrNull()?.screenType ?: ScreenType.BOTH
        return combine(reapplied, change(replacement, settings))
    }

    private suspend fun attemptEach(
        targets: List<List<StaticScreen>>,
        action: suspend (List<StaticScreen>) -> WallpaperChangeOutcome,
    ): WallpaperChangeOutcome =
        targets.fold(WallpaperChangeOutcome()) { outcome, target ->
            combine(outcome, attempt(target) { action(target) })
        }

    private suspend fun attempt(
        screens: List<StaticScreen>,
        action: suspend () -> WallpaperChangeOutcome,
    ): WallpaperChangeOutcome = runCatchingCancellable {
        action()
    }
        .getOrElse { e ->
            Log.e(TAG, "Error changing ${screens.joinToString(" and ")} wallpaper", e)
            WallpaperChangeOutcome(failed = true)
        }

    private suspend fun renderOrThrow(wallpaper: Wallpaper, screen: StaticScreen, settings: ScheduleSettings): Bitmap =
        prepare.render(wallpaper, screen, settings) ?: error("Unreadable wallpaper ${wallpaper.uri}")

    private suspend fun applyBitmap(
        bitmap: Bitmap,
        screens: List<StaticScreen>,
        settings: ScheduleSettings,
        onRejected: (suspend () -> Unit)? = null,
        onApplied: suspend (StaticScreen) -> Unit = {},
    ): WallpaperChangeOutcome {
        var image = bitmap
        suspend fun write(targets: List<StaticScreen>, restore: (suspend () -> Unit)? = null): WallpaperChangeOutcome {
            try {
                currentCoroutineContext().ensureActive()
                setBitmap(image, targets)
            } catch (e: Exception) {
                if (restore != null) withContext(NonCancellable) { restore() }
                throw e
            }
            withContext(NonCancellable) { targets.forEach { onApplied(it) } }
            return WallpaperChangeOutcome(changed = true)
        }
        try {
            if (screens.size == 1 || settings.homeEffects.hasSameEffects(settings.lockEffects)) {
                return write(screens, onRejected)
            }
            val home = listOf(StaticScreen.HOME)
            val lock = listOf(StaticScreen.LOCK)
            val homeOutcome = if (onRejected != null) write(home, onRejected) else attempt(home) { write(home) }
            val lockOutcome =
                attempt(lock) {
                    currentCoroutineContext().ensureActive()
                    image = processBitmap(bitmap, settings.lockEffects)
                    if (image !== bitmap) bitmap.recycle()
                    write(lock)
                }
            return combine(homeOutcome, lockOutcome)
        } finally {
            image.recycle()
        }
    }

    private fun combine(first: WallpaperChangeOutcome, second: WallpaperChangeOutcome) =
        WallpaperChangeOutcome(
            changed = first.changed || second.changed,
            emptyAlbums = first.emptyAlbums + second.emptyAlbums,
            failed = first.failed || second.failed,
        )

    private fun ScheduleSettings.canShareDecode() =
        !scrollsHome && (homeEffects.hasSameEffects(lockEffects) || (!homeEffects.isActive && !adaptiveBrightness))

    private val StaticScreen.flag: Int
        get() =
            when (this) {
                StaticScreen.HOME -> WallpaperManager.FLAG_SYSTEM
                StaticScreen.LOCK -> WallpaperManager.FLAG_LOCK
            }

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
