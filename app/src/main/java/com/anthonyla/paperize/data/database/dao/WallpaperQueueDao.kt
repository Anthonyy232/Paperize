package com.anthonyla.paperize.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.data.database.entities.OrderedQueuePosition
import com.anthonyla.paperize.data.database.entities.QueuePolicy
import com.anthonyla.paperize.data.database.entities.WallpaperEntity
import com.anthonyla.paperize.data.database.entities.WallpaperQueueEntity

private const val QUEUE_ITEMS =
    """
    SELECT wallpaperId, queuePosition FROM wallpaper_queue WHERE albumId = :albumId AND screenType = :screenType
    UNION ALL
    SELECT wallpaperId, queuePosition FROM wallpaper_queue
    WHERE albumId = :albumId AND screenType = 'BOTH' AND :screenType IN ('HOME', 'LOCK')
"""

internal const val NEXT_QUEUED_WALLPAPER =
    """
    SELECT * FROM wallpapers WHERE id = (
        SELECT wallpaperId FROM ($QUEUE_ITEMS ORDER BY queuePosition LIMIT 1)
    )
"""

private const val ORDERED_TAIL =
    """
    SELECT * FROM wallpapers WHERE albumId = :albumId AND (displayOrder, id) > (
        SELECT displayOrder, wallpaperId FROM ordered_queue WHERE albumId = :albumId AND screenType = :screenType
    ) AND NOT EXISTS (
        SELECT 1 FROM ordered_queue_skip s
        WHERE s.albumId = :albumId AND s.screenType = :screenType AND s.wallpaperId = wallpapers.id
    )
"""

@Dao
interface WallpaperQueueDao {
    @Query("SELECT policy FROM queue_policy WHERE albumId = :albumId AND screenType = :screenType")
    suspend fun policy(albumId: String, screenType: ScreenType): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun savePolicy(policy: QueuePolicy)

    @Query(NEXT_QUEUED_WALLPAPER)
    suspend fun getNextWallpaperInQueue(albumId: String, screenType: ScreenType): WallpaperEntity?

    @Query(
        """
        SELECT wallpaperId FROM (
            $QUEUE_ITEMS
            UNION ALL
            SELECT id, displayOrder FROM ($ORDERED_TAIL)
        ) ORDER BY queuePosition, wallpaperId
    """
    )
    suspend fun getQueuedWallpaperIds(albumId: String, screenType: ScreenType): List<String>

    @Query("$ORDERED_TAIL ORDER BY displayOrder, id LIMIT 1")
    suspend fun getNextOrderedWallpaper(albumId: String, screenType: ScreenType): WallpaperEntity?

    @Query("SELECT * FROM wallpapers WHERE albumId = :albumId ORDER BY displayOrder, id LIMIT 1 OFFSET :offset")
    suspend fun getWallpaperAt(albumId: String, offset: Int = 0): WallpaperEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun startOrderedQueue(position: OrderedQueuePosition)

    @Query(
        """
        UPDATE ordered_queue SET displayOrder = :displayOrder, wallpaperId = :wallpaperId
        WHERE albumId = :albumId AND screenType = :screenType
    """
    )
    suspend fun advanceOrderedQueue(albumId: String, screenType: ScreenType, displayOrder: Int, wallpaperId: String)

    @Query(
        """
        INSERT OR IGNORE INTO ordered_queue_skip (albumId, screenType, wallpaperId)
        SELECT o.albumId, o.screenType, w.id FROM ordered_queue o JOIN wallpapers w ON w.albumId = o.albumId
        WHERE o.albumId = :albumId AND o.screenType = :screenType AND w.id = :wallpaperId
          AND (w.displayOrder, w.id) > (o.displayOrder, o.wallpaperId)
    """
    )
    suspend fun skipInOrderedQueue(albumId: String, screenType: ScreenType, wallpaperId: String)

    @Query("DELETE FROM ordered_queue WHERE albumId = :albumId AND screenType = :screenType")
    suspend fun clearPosition(albumId: String, screenType: ScreenType)

    @Query("UPDATE wallpaper_queue SET screenType = 'BOTH' WHERE albumId = :albumId AND screenType = :screenType")
    suspend fun sharePendingQueue(albumId: String, screenType: ScreenType)

    @Query(
        """
        INSERT INTO wallpaper_queue (albumId, wallpaperId, screenType, queuePosition)
        SELECT :albumId, id, :screenType, ROW_NUMBER() OVER (ORDER BY RANDOM()) - 1
        FROM wallpapers WHERE albumId = :albumId
    """
    )
    suspend fun fillShuffledQueue(albumId: String, screenType: ScreenType)

    @Query(
        """
        INSERT INTO wallpaper_queue (albumId, wallpaperId, screenType, queuePosition)
        SELECT :albumId, w.id, :screenType, ROW_NUMBER() OVER (ORDER BY RANDOM()) + (
            SELECT MAX(queuePosition) FROM wallpaper_queue WHERE albumId = :albumId AND screenType = 'BOTH'
        )
        FROM wallpapers w
        WHERE w.albumId = :albumId AND NOT EXISTS (
            SELECT 1 FROM wallpaper_queue q INDEXED BY index_wallpaper_queue_wallpaperId
            WHERE q.wallpaperId = w.id AND q.albumId = w.albumId AND q.screenType = 'BOTH'
        )
    """
    )
    suspend fun appendShuffledRemainder(albumId: String, screenType: ScreenType)

    @Insert suspend fun insertQueueItem(item: WallpaperQueueEntity)

    @Query(
        """
        DELETE FROM wallpaper_queue INDEXED BY index_wallpaper_queue_wallpaperId
        WHERE albumId = :albumId AND screenType = :screenType
        AND wallpaperId = :wallpaperId
    """
    )
    suspend fun deleteQueueItem(albumId: String, screenType: ScreenType, wallpaperId: String): Int

    @Query(
        """
        UPDATE wallpaper_queue INDEXED BY index_wallpaper_queue_wallpaperId SET screenType = :remaining
        WHERE albumId = :albumId AND screenType = 'BOTH' AND wallpaperId = :wallpaperId
    """
    )
    suspend fun keepSharedItemFor(albumId: String, remaining: ScreenType, wallpaperId: String)

    @Transaction
    suspend fun removeQueueItem(albumId: String, screenType: ScreenType, wallpaperId: String) {
        if (deleteQueueItem(albumId, screenType, wallpaperId) == 0) {
            screenType.otherScreen?.let { keepSharedItemFor(albumId, it, wallpaperId) }
        }
    }

    @Query("SELECT queuePosition FROM ($QUEUE_ITEMS) ORDER BY queuePosition LIMIT 1")
    suspend fun getFirstQueuePosition(albumId: String, screenType: ScreenType): Long?

    @Transaction
    suspend fun restoreQueueItem(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String,
    ) {
        removeQueueItem(albumId, screenType, wallpaperId)
        skipInOrderedQueue(albumId, screenType, wallpaperId)
        val firstPosition = getFirstQueuePosition(albumId, screenType) ?: 0L
        insertQueueItem(
            WallpaperQueueEntity(
                albumId = albumId,
                wallpaperId = wallpaperId,
                screenType = screenType,
                queuePosition = firstPosition - 1,
            )
        )
    }

    @Query("DELETE FROM wallpaper_queue WHERE albumId = :albumId AND screenType = :screenType")
    suspend fun clearQueue(albumId: String, screenType: ScreenType)

    @Query("UPDATE wallpaper_queue SET screenType = :remaining WHERE albumId = :albumId AND screenType = 'BOTH'")
    suspend fun keepSharedQueueFor(albumId: String, remaining: ScreenType)

    @Query("DELETE FROM queue_policy WHERE albumId = :albumId AND screenType = :screenType")
    suspend fun clearPolicy(albumId: String, screenType: ScreenType)

    @Query("DELETE FROM queue_policy WHERE albumId = :albumId") suspend fun clearAlbumPolicies(albumId: String)

    @Query("DELETE FROM wallpaper_queue WHERE albumId = :albumId") suspend fun clearAlbumItems(albumId: String)

    @Query("DELETE FROM ordered_queue WHERE albumId = :albumId") suspend fun clearAlbumPositions(albumId: String)

    @Transaction
    suspend fun clearAlbumQueues(albumId: String) {
        clearAlbumItems(albumId)
        clearAlbumPositions(albumId)
        clearAlbumPolicies(albumId)
    }

    @Query("DELETE FROM queue_policy") suspend fun clearPolicies()

    @Query("DELETE FROM wallpaper_queue") suspend fun clearAllItems()

    @Query("DELETE FROM ordered_queue") suspend fun clearAllPositions()

    @Transaction
    suspend fun clearAllQueues() {
        clearAllItems()
        clearAllPositions()
        clearPolicies()
    }
}

internal val ScreenType.otherScreen: ScreenType?
    get() =
        when (this) {
            ScreenType.HOME -> ScreenType.LOCK
            ScreenType.LOCK -> ScreenType.HOME
            else -> null
        }
