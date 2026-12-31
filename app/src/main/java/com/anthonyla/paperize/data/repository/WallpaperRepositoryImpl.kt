package com.anthonyla.paperize.data.repository

import androidx.room.withTransaction
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.StaticScreen
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.data.database.dao.otherScreen
import com.anthonyla.paperize.data.database.entities.DisplayedWallpaper
import com.anthonyla.paperize.data.database.entities.OrderedQueuePosition
import com.anthonyla.paperize.data.database.entities.QueuePolicy
import com.anthonyla.paperize.data.database.entities.WallpaperCurrentEntity
import com.anthonyla.paperize.data.database.entities.WallpaperEntity
import com.anthonyla.paperize.data.mapper.toDomainModel
import com.anthonyla.paperize.domain.model.PlaybackOrder
import com.anthonyla.paperize.domain.model.SortOption
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.model.WallpaperFrame
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Singleton
class WallpaperRepositoryImpl @Inject constructor(private val database: PaperizeDatabase) : WallpaperRepository {

    private val wallpaperDao = database.wallpaperDao()
    private val wallpaperQueueDao = database.wallpaperQueueDao()
    private val wallpaperCurrentDao = database.wallpaperCurrentDao()

    override suspend fun setFrame(wallpaperId: String, frame: WallpaperFrame) =
        wallpaperDao.setFrame(wallpaperId, frame.x, frame.y, frame.zoom)

    override fun getWallpaperAlbums(wallpaperId: String, currentAlbumId: String?) =
        wallpaperDao.getWallpaperAlbums(wallpaperId, currentAlbumId)

    override suspend fun getWallpaperById(wallpaperId: String): Wallpaper? =
        wallpaperDao.getWallpaperById(wallpaperId)?.toDomainModel()

    override suspend fun getAndDequeueWallpaper(
        albumId: String,
        screenType: ScreenType,
        order: PlaybackOrder,
    ): Wallpaper? = consume(albumId, screenType, order)?.toDomainModel()

    override suspend fun recordAppliedAndSkip(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String,
        order: PlaybackOrder,
        frame: WallpaperFrame?,
    ) {
        consume(albumId, screenType, order, wallpaperId, frame)
    }

    override suspend fun restoreWallpaperToQueueFront(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String,
        order: PlaybackOrder,
    ) {
        database.withTransaction {
            if (wallpaperQueueDao.policy(albumId, screenType) == order.key) {
                wallpaperQueueDao.restoreQueueItem(albumId, screenType, wallpaperId)
            }
        }
    }

    private suspend fun consume(
        albumId: String,
        screenType: ScreenType,
        order: PlaybackOrder,
        specificId: String? = null,
        frame: WallpaperFrame? = null,
    ): WallpaperEntity? = database.withTransaction {
        val previous = wallpaperQueueDao.policy(albumId, screenType)
        if (previous == null && database.albumDao().getAlbumById(albumId) == null) return@withTransaction null
        if (previous != order.key) {
            resetQueue(albumId, screenType, order)
            if (order !is PlaybackOrder.Shuffled) {
                wallpaperCurrentDao.currentId(albumId, screenType)?.let { resumeAfter(albumId, screenType, it, order) }
            }
        }
        if (order == PlaybackOrder.SingleScreenShuffle && specificId == null) {
            val other = screenType.otherScreen
            if (other != null && wallpaperQueueDao.policy(albumId, other) == order.key) {
                invalidateQueue(albumId, other)
            }
        }
        if (specificId != null) {
            if (frame != null) setFrame(specificId, frame)
            setCurrentWallpaper(albumId, screenType, specificId)
        }
        var queued = wallpaperQueueDao.getNextWallpaperInQueue(albumId, screenType)
        if (queued == null) {
            when (order) {
                PlaybackOrder.Album ->
                    return@withTransaction consumeOrdered(
                        albumId,
                        screenType,
                        wallpaperQueueDao.getNextOrderedWallpaper(albumId, screenType),
                        specificId,
                    )
                PlaybackOrder.Shuffle -> fillShuffledQueue(albumId, screenType)
                PlaybackOrder.SingleScreenShuffle -> wallpaperQueueDao.fillShuffledQueue(albumId, screenType)
                is PlaybackOrder.Sorted -> fillSortedQueue(albumId, screenType, order.option)
            }
            queued = wallpaperQueueDao.getNextWallpaperInQueue(albumId, screenType) ?: return@withTransaction null
        }
        wallpaperQueueDao.removeQueueItem(albumId, screenType, specificId ?: queued.id)
        if (order == PlaybackOrder.Album && specificId != null && specificId != queued.id)
            wallpaperQueueDao.skipInOrderedQueue(albumId, screenType, specificId)
        queued
    }

    private suspend fun consumeOrdered(
        albumId: String,
        screenType: ScreenType,
        remaining: WallpaperEntity?,
        specificId: String?,
    ): WallpaperEntity? {
        val next = remaining ?: wallpaperQueueDao.getWallpaperAt(albumId) ?: return null
        if (specificId != null && specificId != next.id) {
            if (remaining == null) wallpaperQueueDao.startOrderedQueue(OrderedQueuePosition(albumId, screenType))
            wallpaperQueueDao.skipInOrderedQueue(albumId, screenType, specificId)
        } else if (remaining == null) {
            wallpaperQueueDao.startOrderedQueue(next.position(screenType))
        } else {
            wallpaperQueueDao.advanceOrderedQueue(albumId, screenType, next.displayOrder, next.id)
        }
        return next
    }

    private fun WallpaperEntity.position(screen: ScreenType) =
        OrderedQueuePosition(albumId, screen, displayOrder.toLong(), id)

    private fun fillSortedQueue(albumId: String, screen: ScreenType, order: SortOption, after: String? = null) {
        val ordered =
            """
            SELECT w.id, ROW_NUMBER() OVER (ORDER BY ${order.wallpaperOrder()}) AS position
            FROM wallpapers w WHERE w.albumId = ?
        """
        val tail = if (after == null) "" else "WHERE position > COALESCE((SELECT position FROM ranked WHERE id = ?), 0)"
        val args =
            if (after == null) arrayOf(albumId, albumId, screen.name) else arrayOf(albumId, albumId, screen.name, after)
        database.openHelper.writableDatabase.execSQL(
            """
                WITH ranked AS ($ordered)
                INSERT INTO wallpaper_queue (albumId, wallpaperId, screenType, queuePosition)
                SELECT ?, id, ?, position FROM ranked $tail
            """
                .trimIndent(),
            args,
        )
    }

    private suspend fun fillShuffledQueue(albumId: String, screenType: ScreenType) {
        val other = screenType.otherScreen
        if (other == null) {
            wallpaperQueueDao.fillShuffledQueue(albumId, screenType)
            return
        }
        if (wallpaperQueueDao.policy(albumId, other) != PlaybackOrder.Shuffle.key) {
            resetQueue(albumId, other, PlaybackOrder.Shuffle)
        }
        wallpaperQueueDao.sharePendingQueue(albumId, other)
        if (wallpaperQueueDao.getFirstQueuePosition(albumId, other) == null) {
            wallpaperQueueDao.fillShuffledQueue(albumId, ScreenType.BOTH)
        } else {
            wallpaperQueueDao.appendShuffledRemainder(albumId, screenType)
        }
    }

    override suspend fun startSequenceAfter(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String,
        order: PlaybackOrder,
        frame: WallpaperFrame?,
        advanceHome: Boolean,
    ) {
        database.withTransaction {
            require(order !is PlaybackOrder.Shuffled)
            val picked = wallpaperDao.getWallpaperById(wallpaperId)?.takeIf { it.albumId == albumId }
            if (picked != null) {
                if (frame != null) setFrame(wallpaperId, frame)
                setCurrentWallpaper(albumId, screenType, wallpaperId)
                if (advanceHome) {
                    wallpaperCurrentDao.upsertCurrentWallpaper(
                        WallpaperCurrentEntity(albumId, ScreenType.HOME, wallpaperId)
                    )
                    invalidateQueue(albumId, ScreenType.HOME)
                }
            }
            if (order is PlaybackOrder.Sorted) {
                if (wallpaperQueueDao.policy(albumId, screenType) != null) invalidateQueue(albumId, screenType)
            } else {
                resetQueue(albumId, screenType, order)
                wallpaperQueueDao.startOrderedQueue(
                    picked?.position(screenType) ?: OrderedQueuePosition(albumId, screenType)
                )
            }
        }
    }

    private val PlaybackOrder.key: String
        get() =
            when (this) {
                PlaybackOrder.Album -> "ALBUM"
                is PlaybackOrder.Shuffled -> "SHUFFLE"
                is PlaybackOrder.Sorted -> option.name
            }

    private suspend fun resetQueue(albumId: String, screen: ScreenType, order: PlaybackOrder) {
        clearScreenQueue(albumId, screen)
        wallpaperQueueDao.savePolicy(QueuePolicy(albumId, screen, order.key))
    }

    private suspend fun invalidateQueue(albumId: String, screen: ScreenType) {
        clearScreenQueue(albumId, screen)
        wallpaperQueueDao.clearPolicy(albumId, screen)
    }

    private suspend fun clearScreenQueue(albumId: String, screen: ScreenType) {
        wallpaperQueueDao.clearQueue(albumId, screen)
        screen.otherScreen?.let { wallpaperQueueDao.keepSharedQueueFor(albumId, it) }
        wallpaperQueueDao.clearPosition(albumId, screen)
    }

    private suspend fun resumeAfter(albumId: String, screen: ScreenType, wallpaperId: String, order: PlaybackOrder) {
        if (order is PlaybackOrder.Sorted) {
            fillSortedQueue(albumId, screen, order.option, wallpaperId)
        } else {
            val picked = wallpaperDao.getWallpaperById(wallpaperId)
            if (picked?.albumId == albumId) {
                wallpaperQueueDao.startOrderedQueue(picked.position(screen))
            } else if (wallpaperQueueDao.getWallpaperAt(albumId) != null) {
                wallpaperQueueDao.startOrderedQueue(OrderedQueuePosition(albumId, screen))
            }
        }
    }

    override suspend fun sampleWallpaper(albumId: String, offset: Int): Wallpaper? =
        wallpaperQueueDao.getWallpaperAt(albumId, offset)?.toDomainModel()

    override fun getCurrentWallpaperFlow(albumId: String, screenType: ScreenType): Flow<Wallpaper?> =
        wallpaperCurrentDao.getCurrentWallpaperFlow(albumId, screenType).map { it?.toDomainModel() }

    override fun displayedWallpaper(screen: StaticScreen): Flow<Wallpaper?> =
        wallpaperCurrentDao.displayedWallpaper(screen.screenType).map { it?.toDomainModel() }

    override suspend fun setCurrentWallpaper(albumId: String, screenType: ScreenType, wallpaperId: String) {
        database.withTransaction {
            wallpaperCurrentDao.upsertCurrentWallpaper(WallpaperCurrentEntity(albumId, screenType, wallpaperId))
            if (screenType == ScreenType.HOME || screenType == ScreenType.LOCK) {
                wallpaperCurrentDao.setDisplayedWallpaper(DisplayedWallpaper(screenType, wallpaperId))
            }
        }
    }
}
