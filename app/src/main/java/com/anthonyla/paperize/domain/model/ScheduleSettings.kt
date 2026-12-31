package com.anthonyla.paperize.domain.model

import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode

const val MIN_LIVE_INTERVAL_MINUTES = 1
const val MIN_INTERVAL_MINUTES = 15
private const val DEFAULT_INTERVAL_MINUTES = 60

data class ScheduleSettings(
    val enableChanger: Boolean = false,
    val separateSchedules: Boolean = false,
    val rotationOrder: SortOption? = null,
    val shuffleEnabled: Boolean = false,
    val homeEnabled: Boolean = false,
    val lockEnabled: Boolean = false,
    val homeAlbumId: String? = null,
    val lockAlbumId: String? = null,
    val homeIntervalMinutes: Int = DEFAULT_INTERVAL_MINUTES,
    val lockIntervalMinutes: Int = DEFAULT_INTERVAL_MINUTES,
    val liveIntervalMinutes: Int = DEFAULT_INTERVAL_MINUTES,
    val scalingType: ScalingType = ScalingType.FILL,
    val homeScrollingEnabled: Boolean = false,
    val blurFitBackground: Boolean = false,
    val homeEffects: WallpaperEffects = WallpaperEffects(),
    val lockEffects: WallpaperEffects = WallpaperEffects(),
    val liveAlbumId: String? = null,
    val liveScalingType: ScalingType = ScalingType.FILL,
    val liveEffects: WallpaperEffects = WallpaperEffects(),
    val liveDoubleTap: Boolean = false,
    val liveChangeOnScreenOff: Boolean = false,
    val liveParallax: Boolean = false,
    val liveParallaxIntensity: Int = 50,
    val adaptiveBrightness: Boolean = false,
) {
    val playbackOrder: PlaybackOrder
        get() =
            when {
                shuffleEnabled -> PlaybackOrder.Shuffle
                rotationOrder != null -> PlaybackOrder.Sorted(rotationOrder)
                else -> PlaybackOrder.Album
            }

    fun staticPlaybackOrder(selectedAlbumId: String): PlaybackOrder =
        if (
            shuffleEnabled &&
                (albumId(ScreenType.HOME) != selectedAlbumId || albumId(ScreenType.LOCK) != selectedAlbumId)
        ) {
            PlaybackOrder.SingleScreenShuffle
        } else {
            playbackOrder
        }

    fun activeScreens(mode: WallpaperMode): Set<ScreenType> {
        if (mode == WallpaperMode.LIVE) return if (liveAlbumId != null) setOf(ScreenType.LIVE) else emptySet()
        val target = activeStaticTarget() ?: return emptySet()
        if (target == ScreenType.BOTH && (homeAlbumId != lockAlbumId || separateSchedules)) {
            return setOf(ScreenType.HOME, ScreenType.LOCK)
        }
        return setOf(target)
    }

    fun activeStaticTarget(home: Boolean = true, lock: Boolean = true): ScreenType? {
        val applyHome = home && albumId(ScreenType.HOME) != null
        val applyLock = lock && albumId(ScreenType.LOCK) != null
        return when {
            applyHome && applyLock -> ScreenType.BOTH
            applyHome -> ScreenType.HOME
            applyLock -> ScreenType.LOCK
            else -> null
        }
    }

    fun stoppedIfIdle(mode: WallpaperMode): ScheduleSettings =
        if (activeScreens(mode).isEmpty()) copy(enableChanger = false) else this

    fun isRotating(mode: WallpaperMode): Boolean = enableChanger && activeScreens(mode).isNotEmpty()

    fun albumId(screen: ScreenType): String? =
        when (screen) {
            ScreenType.HOME,
            ScreenType.BOTH -> homeAlbumId.takeIf { homeEnabled }
            ScreenType.LOCK -> lockAlbumId.takeIf { lockEnabled }
            ScreenType.LIVE -> liveAlbumId
        }

    fun withAlbumId(screen: ScreenType, albumId: String?): ScheduleSettings =
        when (screen) {
            ScreenType.HOME -> copy(homeAlbumId = albumId)
            ScreenType.LOCK -> copy(lockAlbumId = albumId)
            ScreenType.BOTH -> copy(homeAlbumId = albumId, lockAlbumId = albumId)
            ScreenType.LIVE -> copy(liveAlbumId = albumId)
        }

    fun withoutAlbum(albumId: String): ScheduleSettings =
        copy(
            homeAlbumId = homeAlbumId.takeUnless { it == albumId },
            lockAlbumId = lockAlbumId.takeUnless { it == albumId },
            liveAlbumId = liveAlbumId.takeUnless { it == albumId },
        )

    val usesSeparateIntervals: Boolean
        get() = homeEnabled && lockEnabled && separateSchedules

    fun intervalMinutes(screen: ScreenType): Int =
        when (screen) {
            ScreenType.HOME,
            ScreenType.BOTH -> homeIntervalMinutes
            ScreenType.LOCK -> if (usesSeparateIntervals) lockIntervalMinutes else homeIntervalMinutes
            ScreenType.LIVE -> liveIntervalMinutes
        }

    fun validate(): ScheduleSettings =
        copy(
            homeIntervalMinutes = homeIntervalMinutes.coerceAtLeast(MIN_INTERVAL_MINUTES),
            lockIntervalMinutes = lockIntervalMinutes.coerceAtLeast(MIN_INTERVAL_MINUTES),
            liveIntervalMinutes = liveIntervalMinutes.coerceAtLeast(MIN_LIVE_INTERVAL_MINUTES),
            homeEffects = homeEffects.validate(),
            lockEffects = lockEffects.validate(),
            liveEffects = liveEffects.validate(),
            liveParallaxIntensity = liveParallaxIntensity.coerceIn(EFFECT_PERCENTAGES),
        )

    fun hasSchedulingChanges(other: ScheduleSettings): Boolean {
        return enableChanger != other.enableChanger ||
            homeAlbumId != other.homeAlbumId ||
            lockAlbumId != other.lockAlbumId ||
            liveAlbumId != other.liveAlbumId ||
            homeEnabled != other.homeEnabled ||
            lockEnabled != other.lockEnabled ||
            homeIntervalMinutes != other.homeIntervalMinutes ||
            lockIntervalMinutes != other.lockIntervalMinutes ||
            separateSchedules != other.separateSchedules ||
            liveIntervalMinutes != other.liveIntervalMinutes
    }

    val scrollsHome: Boolean
        get() = scalingType == ScalingType.FILL && homeScrollingEnabled

    fun changedStaticTarget(previous: ScheduleSettings): ScreenType? {
        val shared =
            scalingType != previous.scalingType ||
                adaptiveBrightness != previous.adaptiveBrightness ||
                (scalingType == ScalingType.FIT && blurFitBackground != previous.blurFitBackground)
        return activeStaticTarget(
            home = shared || scrollsHome != previous.scrollsHome || !homeEffects.hasSameEffects(previous.homeEffects),
            lock = shared || !lockEffects.hasSameEffects(previous.lockEffects),
        )
    }

    /** Below WorkManager's 15-minute minimum: timed by the engine while visible. */
    fun visibleLiveInterval(mode: WallpaperMode): Int? = liveIntervalMinutes.takeIf {
        mode == WallpaperMode.LIVE && isRotating(mode) && it in MIN_LIVE_INTERVAL_MINUTES until MIN_INTERVAL_MINUTES
    }
}
