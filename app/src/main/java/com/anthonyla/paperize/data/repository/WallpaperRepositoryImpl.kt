package com.anthonyla.paperize.data.repository

import com.anthonyla.paperize.domain.model.SortOption
import androidx.room.withTransaction
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.data.database.dao.otherScreen
import com.anthonyla.paperize.data.database.entities.OrderedQueuePosition
import com.anthonyla.paperize.data.database.entities.WallpaperCurrentEntity
import com.anthonyla.paperize.data.database.entities.WallpaperEntity
import com.anthonyla.paperize.data.mapper.toDomainModel
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Singleton
class WallpaperRepositoryImpl @Inject constructor(
    private val database: PaperizeDatabase
) : WallpaperRepository {

    private val wallpaperDao = database.wallpaperDao()
    private val wallpaperQueueDao = database.wallpaperQueueDao()
    private val wallpaperCurrentDao = database.wallpaperCurrentDao()

    override suspend fun setHorizontalBias(wallpaperId: String, bias: Float) =
        wallpaperDao.setHorizontalBias(wallpaperId, bias)

    override suspend fun getWallpaperById(wallpaperId: String): Wallpaper? =
        wallpaperDao.getWallpaperById(wallpaperId)?.toDomainModel()

    override suspend fun getAndDequeueWallpaper(albumId: String, screenType: ScreenType, shuffle: Boolean, order: SortOption?): Wallpaper? =
        consume(albumId, screenType, shuffle, order)?.toDomainModel()

    override suspend fun removeWallpaperFromQueue(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String,
        shuffle: Boolean,
        order: SortOption?
    ) {
        consume(albumId, screenType, shuffle, order, wallpaperId)
    }

    override suspend fun restoreWallpaperToQueueFront(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String
    ) {
        wallpaperQueueDao.restoreQueueItem(albumId, screenType, wallpaperId)
    }

    private suspend fun consume(
        albumId: String,
        screenType: ScreenType,
        shuffle: Boolean,
        order: SortOption?,
        specificId: String? = null
    ): WallpaperEntity? = database.withTransaction {
        var queued = wallpaperQueueDao.getNextWallpaperInQueue(albumId, screenType)
        if (queued == null && !shuffle && order != null) {
            fillSortedQueue(albumId, screenType, order)
            queued = wallpaperQueueDao.getNextWallpaperInQueue(albumId, screenType) ?: return@withTransaction null
        }
        if (queued == null) {
            val remaining = wallpaperQueueDao.getNextOrderedWallpaper(albumId, screenType)
            if (remaining != null || !shuffle) {
                return@withTransaction consumeOrdered(albumId, screenType, remaining, specificId)
            }
            fillShuffledQueue(albumId, screenType)
            queued = wallpaperQueueDao.getNextWallpaperInQueue(albumId, screenType) ?: return@withTransaction null
        }
        wallpaperQueueDao.removeQueueItem(albumId, screenType, specificId ?: queued.id)
        if (specificId != null && specificId != queued.id) wallpaperQueueDao.skipInOrderedQueue(albumId, screenType, specificId)
        queued
    }

    private suspend fun consumeOrdered(
        albumId: String,
        screenType: ScreenType,
        remaining: WallpaperEntity?,
        specificId: String?
    ): WallpaperEntity? {
        val next = remaining ?: wallpaperQueueDao.getFirstWallpaper(albumId) ?: return null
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

    private fun WallpaperEntity.position(screen: ScreenType) = OrderedQueuePosition(albumId, screen, displayOrder.toLong(), id)

    private fun fillSortedQueue(albumId: String, screen: ScreenType, order: SortOption, after: String? = null) {
        val ordered = """
            SELECT w.id, ROW_NUMBER() OVER (ORDER BY ${order.wallpaperOrder()}) AS position
            FROM wallpapers w WHERE w.albumId = ?
        """
        val tail = if (after == null) "" else "WHERE position > COALESCE((SELECT position FROM ranked WHERE id = ?), 0)"
        val args = if (after == null) arrayOf(albumId, albumId, screen.name) else arrayOf(albumId, albumId, screen.name, after)
        database.openHelper.writableDatabase.execSQL(
            """
                WITH ranked AS ($ordered)
                INSERT INTO wallpaper_queue (albumId, wallpaperId, screenType, queuePosition)
                SELECT ?, id, ?, position FROM ranked $tail
            """.trimIndent(),
            args
        )
    }

    private suspend fun fillShuffledQueue(albumId: String, screenType: ScreenType) {
        val other = screenType.otherScreen
        wallpaperQueueDao.clearPosition(albumId, screenType)
        if (other == null) {
            wallpaperQueueDao.fillShuffledQueue(albumId, screenType)
            return
        }
        wallpaperQueueDao.sharePendingQueue(albumId, other)
        wallpaperQueueDao.shareOrderedTail(albumId, other)
        wallpaperQueueDao.clearPosition(albumId, other)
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
        order: SortOption?
    ) {
        database.withTransaction {
            wallpaperQueueDao.clearQueue(albumId, screenType)
            screenType.otherScreen?.let { wallpaperQueueDao.keepSharedQueueFor(albumId, it) }
            if (order != null) {
                wallpaperQueueDao.clearPosition(albumId, screenType)
                fillSortedQueue(albumId, screenType, order, wallpaperId)
                return@withTransaction
            }
            val picked = wallpaperDao.getWallpaperById(wallpaperId)
            if (picked?.albumId == albumId) {
                wallpaperQueueDao.startOrderedQueue(picked.position(screenType))
            } else if (wallpaperQueueDao.getFirstWallpaper(albumId) != null) {
                wallpaperQueueDao.startOrderedQueue(OrderedQueuePosition(albumId, screenType))
            } else {
                wallpaperQueueDao.clearPosition(albumId, screenType)
            }
        }
    }

    override suspend fun clearAllQueues() {
        wallpaperQueueDao.clearAllQueues()
    }

    override fun getCurrentWallpaperFlow(albumId: String, screenType: ScreenType): Flow<Wallpaper?> =
        wallpaperCurrentDao.getCurrentWallpaperFlow(albumId, screenType).map { it?.toDomainModel() }

    override suspend fun setCurrentWallpaper(albumId: String, screenType: ScreenType, wallpaperId: String) {
        wallpaperCurrentDao.upsertCurrentWallpaper(
            WallpaperCurrentEntity(albumId = albumId, screenType = screenType, wallpaperId = wallpaperId)
        )
    }
}
