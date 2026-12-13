package com.anthonyla.paperize.data.repository

import androidx.room.withTransaction
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.data.database.PaperizeDatabase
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

    override suspend fun getWallpaperById(wallpaperId: String): Wallpaper? =
        wallpaperDao.getWallpaperById(wallpaperId)?.toDomainModel()

    override fun getHorizontalBiasFlow(wallpaperId: String): Flow<Float?> =
        wallpaperDao.getHorizontalBiasFlow(wallpaperId)

    override suspend fun setHorizontalBias(wallpaperId: String, horizontalBias: Float) =
        wallpaperDao.setHorizontalBias(wallpaperId, horizontalBias)

    override suspend fun getAndDequeueWallpaper(albumId: String, screenType: ScreenType, shuffle: Boolean): Wallpaper? =
        withFilledQueue(albumId, screenType, shuffle) { next ->
            if (next == null) return@withFilledQueue null
            wallpaperQueueDao.deleteQueueItem(albumId, screenType, next.id)
            next.toDomainModel()
        }

    override suspend fun removeWallpaperFromQueue(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String,
        shuffle: Boolean
    ) {
        withFilledQueue(albumId, screenType, shuffle) {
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

    private suspend fun <T> withFilledQueue(
        albumId: String,
        screenType: ScreenType,
        shuffle: Boolean,
        edit: suspend (WallpaperEntity?) -> T
    ): T = database.withTransaction {
        val head = wallpaperQueueDao.getNextWallpaperInQueue(albumId, screenType) ?: run {
            fillQueue(albumId, screenType, shuffle)
            wallpaperQueueDao.getNextWallpaperInQueue(albumId, screenType)
        }
        edit(head)
    }

    private suspend fun fillQueue(albumId: String, screenType: ScreenType, shuffle: Boolean) {
        val otherScreen = if (shuffle) when (screenType) {
            ScreenType.HOME -> ScreenType.LOCK
            ScreenType.LOCK -> ScreenType.HOME
            else -> null
        } else null
        val otherQueue = otherScreen?.let { wallpaperQueueDao.getQueuedWallpaperIds(albumId, it) }.orEmpty()
        val ordered = wallpaperDao.getOrderedWallpaperIdsByAlbum(albumId)
        val ids = if (shuffle) QueueBuilder.mergeWithExistingQueue(otherQueue, ordered) else ordered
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
