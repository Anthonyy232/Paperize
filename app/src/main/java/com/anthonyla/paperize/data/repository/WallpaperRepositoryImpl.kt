package com.anthonyla.paperize.data.repository

import androidx.room.withTransaction
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.util.QueueBuilder
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.data.database.entities.WallpaperCurrentEntity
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

    override suspend fun getWallpaperById(wallpaperId: String): Wallpaper? =
        wallpaperDao.getWallpaperById(wallpaperId)?.toDomainModel()

    override suspend fun getAndDequeueWallpaper(albumId: String, screenType: ScreenType, shuffle: Boolean): Wallpaper? =
        database.withTransaction {
            ensureWallpaperQueue(albumId, screenType, shuffle)
            val next = wallpaperQueueDao.getNextWallpaperInQueue(albumId, screenType) ?: return@withTransaction null
            wallpaperQueueDao.deleteQueueItem(albumId, screenType, next.id)
            next.toDomainModel()
        }

    override suspend fun removeWallpaperFromQueue(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String,
        shuffle: Boolean
    ) {
        database.withTransaction {
            // Fill first, or a fresh queue would bring the wallpaper back.
            ensureWallpaperQueue(albumId, screenType, shuffle)
            wallpaperQueueDao.deleteQueueItem(albumId, screenType, wallpaperId)
        }
    }

    override suspend fun restoreWallpaperToQueueFront(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String
    ) {
        wallpaperQueueDao.restoreQueueItem(albumId, screenType, wallpaperId)
    }

    /** Within the caller's transaction. */
    private suspend fun ensureWallpaperQueue(albumId: String, screenType: ScreenType, shuffle: Boolean) {
        if (wallpaperQueueDao.getNextWallpaperInQueue(albumId, screenType) != null) return
        val otherScreen = if (shuffle) when (screenType) {
            ScreenType.HOME -> ScreenType.LOCK
            ScreenType.LOCK -> ScreenType.HOME
            else -> null
        } else null
        val otherQueue = otherScreen?.let { wallpaperQueueDao.getQueuedWallpaperIds(albumId, it) }.orEmpty()
        val ids = if (shuffle) {
            val available = wallpaperDao.getOrderedWallpaperIdsByAlbum(albumId)
            if (otherQueue.isEmpty()) available.shuffled()
            else QueueBuilder.mergeWithExistingQueue(otherQueue, available)
        } else {
            wallpaperDao.getOrderedWallpaperIdsByAlbum(albumId)
        }
        wallpaperQueueDao.rebuildQueue(albumId, screenType, ids)
        if (otherScreen != null && otherQueue.isEmpty()) {
            wallpaperQueueDao.rebuildQueue(albumId, otherScreen, ids)
        }
    }

    override suspend fun startSequenceAfter(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String
    ) {
        database.withTransaction {
            val ordered = wallpaperDao.getOrderedWallpaperIdsByAlbum(albumId)
            wallpaperQueueDao.rebuildQueue(albumId, screenType, QueueBuilder.idsAfter(ordered, wallpaperId))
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
