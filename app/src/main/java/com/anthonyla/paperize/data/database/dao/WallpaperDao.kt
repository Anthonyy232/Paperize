package com.anthonyla.paperize.data.database.dao

import android.database.Cursor
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.RoomRawQuery
import androidx.sqlite.db.SupportSQLiteDatabase
import com.anthonyla.paperize.data.database.entities.WallpaperEntity
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.repository.WallpaperAlbums
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow

@Dao
interface WallpaperDao {
    @RawQuery suspend fun getWallpapers(query: RoomRawQuery): List<Wallpaper>

    @Query(
        """
        SELECT id FROM wallpapers
        WHERE albumId = (SELECT :albumId WHERE NOT EXISTS(SELECT 1 FROM folders WHERE albumId = :albumId))
        UNION ALL
        SELECT id FROM wallpapers INDEXED BY index_wallpapers_folderId_albumId_addedAt_displayOrder
        WHERE albumId = (SELECT albumId FROM folders WHERE albumId = :albumId LIMIT 1) AND folderId IS NULL
    """
    )
    fun getDirectWallpaperIds(albumId: String): Cursor

    @Query("DELETE FROM wallpapers WHERE albumId = :albumId AND id IN (:ids)")
    suspend fun deleteAlbumWallpapers(albumId: String, ids: List<String>): Int

    @Query(
        """
        SELECT uri, addedAt, displayOrder, rowid, fileName, dateModified FROM wallpapers
        INDEXED BY index_wallpapers_folderId_albumId_addedAt_displayOrder
        WHERE albumId = :albumId AND folderId = :folderId
          AND (addedAt, displayOrder, rowid) > (:addedAt, :displayOrder, :rowId)
        ORDER BY addedAt, displayOrder, rowid LIMIT :limit
    """
    )
    fun readFolderChunk(
        albumId: String,
        folderId: String,
        addedAt: Long,
        displayOrder: Long,
        rowId: Long,
        limit: Int,
    ): Cursor

    @Query("UPDATE wallpapers SET fileName = :name, dateModified = :modifiedAt WHERE rowid = :rowId")
    suspend fun updateFolderImageMetadata(rowId: Long, name: String, modifiedAt: Long)

    @Query(
        """
        SELECT uri FROM wallpapers INDEXED BY index_wallpapers_folderId_albumId_addedAt_displayOrder
        WHERE albumId = :albumId AND folderId IS :folderId ORDER BY addedAt, displayOrder
    """
    )
    suspend fun getUrisInCollection(albumId: String, folderId: String?): List<String>

    @Query(
        """
        SELECT uri FROM wallpapers INDEXED BY index_wallpapers_uriHash
        WHERE albumId = :albumId AND folderId IS NULL AND uriHash IN (:hashes) AND uri IN (:uris)
    """
    )
    fun getExistingDirectUris(
        albumId: String,
        uris: List<String>,
        hashes: List<Int> = uris.map(String::hashCode),
    ): Cursor

    @Query("SELECT uri, uriHash FROM wallpapers WHERE albumId = :albumId AND folderId IS NULL LIMIT :limit")
    fun getDirectUris(albumId: String, limit: Int): Cursor

    @Query(
        """
        SELECT EXISTS(SELECT 1 FROM wallpapers INDEXED BY index_wallpapers_uriHash
        WHERE uriHash = :hash AND uri = :uri AND albumId = :albumId AND folderId IS :folderId)
    """
    )
    suspend fun containsUri(albumId: String, folderId: String?, uri: String, hash: Int = uri.hashCode()): Boolean

    @Query("SELECT uri FROM wallpapers INDEXED BY index_wallpapers_uriHash WHERE uriHash IN (:hashes)")
    suspend fun referencedUris(hashes: List<Int>): List<String>

    @Query(
        """
        DELETE FROM wallpapers INDEXED BY index_wallpapers_uriHash
        WHERE albumId = :albumId AND folderId IS :folderId AND uriHash IN (:hashes) AND uri IN (:uris)
    """
    )
    suspend fun deleteUrisInCollection(
        albumId: String,
        folderId: String?,
        uris: List<String>,
        hashes: List<Int> = uris.map(String::hashCode),
    ): Int

    @Query("SELECT COALESCE(MAX(displayOrder), -1) FROM wallpapers WHERE albumId = :albumId")
    suspend fun getMaxOrder(albumId: String): Int

    @Query(
        """
        SELECT CASE WHEN head.folderId IS NULL THEN head.uri ELSE COALESCE(
            (SELECT uri FROM wallpapers INDEXED BY index_wallpapers_folderId_albumId_addedAt_displayOrder
             WHERE albumId = :albumId AND folderId IS NULL ORDER BY displayOrder, id LIMIT 1),
            head.uri
        ) END
        FROM (SELECT uri, folderId FROM wallpapers WHERE albumId = :albumId ORDER BY displayOrder, id LIMIT 1) AS head
    """
    )
    suspend fun getAlbumCoverUri(albumId: String): String?

    @Query("UPDATE wallpapers SET horizontalBias = :x, verticalBias = :y, zoom = :zoom WHERE id = :wallpaperId")
    suspend fun setFrame(wallpaperId: String, x: Float, y: Float, zoom: Float)

    @Query(
        """
        SELECT a.id AS selectedId, a.name AS selectedName,
               (SELECT name FROM albums WHERE id = :currentAlbumId) AS currentName
        FROM wallpapers w JOIN albums a ON a.id = w.albumId
        WHERE w.id = :wallpaperId
    """
    )
    fun getWallpaperAlbums(wallpaperId: String, currentAlbumId: String?): Flow<WallpaperAlbums?>

    @Query("SELECT * FROM wallpapers WHERE id = :wallpaperId")
    suspend fun getWallpaperById(wallpaperId: String): WallpaperEntity?

    @Insert suspend fun insertWallpapers(wallpapers: List<WallpaperEntity>)

    @Query("SELECT id FROM wallpapers WHERE albumId = :albumId ORDER BY displayOrder, id")
    suspend fun getOrderedWallpaperIdsByAlbum(albumId: String): List<String>
}

private const val INSERT_BATCH_SIZE = 80
private const val INSERT_ROW = "(?,?,?,?,?,?,?,?,?,?,?,?)"
private const val INSERT_COLUMNS =
    "INSERT INTO wallpapers(id,albumId,folderId,uri,fileName,dateModified,displayOrder,addedAt,uriHash,horizontalBias,verticalBias,zoom) VALUES "
private const val PROGRESS_INTERVAL = 5 * INSERT_BATCH_SIZE

internal suspend fun SupportSQLiteDatabase.insertBatches(
    wallpapers: List<Wallpaper>,
    firstOrder: Int,
    onProgress: (saved: Int, total: Int) -> Unit,
) {
    var saved = 0
    while (saved < wallpapers.size) {
        val size = minOf(INSERT_BATCH_SIZE, wallpapers.size - saved)
        val sql = INSERT_COLUMNS + "$INSERT_ROW,".repeat(size - 1) + INSERT_ROW
        compileStatement(sql).use { statement ->
            while (wallpapers.size - saved >= size) {
                currentCoroutineContext().ensureActive()
                var field = 1
                repeat(size) {
                    val photo = wallpapers[saved]
                    statement.bindString(field++, photo.id)
                    statement.bindString(field++, photo.albumId)
                    if (photo.folderId == null) statement.bindNull(field++)
                    else statement.bindString(field++, photo.folderId)
                    statement.bindString(field++, photo.uri)
                    statement.bindString(field++, photo.fileName)
                    statement.bindLong(field++, photo.dateModified)
                    statement.bindLong(field++, (firstOrder + saved).toLong())
                    statement.bindLong(field++, photo.addedAt)
                    statement.bindLong(field++, photo.uri.hashCode().toLong())
                    statement.bindDouble(field++, photo.horizontalBias.toDouble())
                    statement.bindDouble(field++, photo.verticalBias.toDouble())
                    statement.bindDouble(field++, photo.zoom.toDouble())
                    saved++
                }
                statement.execute()
                if (saved % PROGRESS_INTERVAL == 0 || saved == wallpapers.size) onProgress(saved, wallpapers.size)
            }
        }
    }
}
