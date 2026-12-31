package com.anthonyla.paperize.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import com.anthonyla.paperize.data.database.entities.AlbumEntity
import com.anthonyla.paperize.data.database.relations.AlbumWithDetails
import com.anthonyla.paperize.domain.model.AlbumSummary
import kotlinx.coroutines.flow.Flow

@Dao
interface AlbumDao {
    @Query("SELECT name FROM albums") suspend fun getAlbumNames(): List<String>

    @Query("SELECT id FROM albums") suspend fun getAlbumIds(): List<String>

    @Query(
        """
        SELECT a.id, a.name, a.coverUri, (SELECT COUNT(*) FROM wallpapers w WHERE w.albumId = a.id) AS wallpaperCount
        FROM albums a
        ORDER BY a.modifiedAt DESC
    """
    )
    fun getAlbumSummariesFlow(): Flow<List<AlbumSummary>>

    @Query(
        """
        SELECT MIN(id) FROM (SELECT id, albumId FROM folders WHERE albumId = :albumId LIMIT 2)
        GROUP BY albumId
        HAVING COUNT(*) = 1 AND NOT EXISTS (
            SELECT 1 FROM wallpapers INDEXED BY index_wallpapers_folderId_albumId_addedAt_displayOrder
            WHERE folderId IS NULL AND albumId = :albumId
        )
    """
    )
    suspend fun singleFolderId(albumId: String): String?

    @Transaction
    @Query(
        """
        SELECT a.*, CASE WHEN EXISTS(SELECT 1 FROM folders WHERE albumId = :albumId)
            THEN (SELECT COUNT(*) FROM wallpapers INDEXED BY index_wallpapers_folderId_albumId_addedAt_displayOrder
                  WHERE albumId = :albumId AND folderId IS NULL)
            ELSE (SELECT COUNT(*) FROM wallpapers WHERE albumId = :albumId)
        END AS directCount
        FROM albums a WHERE a.id = :albumId
    """
    )
    fun getAlbumWithDetailsFlow(albumId: String): Flow<AlbumWithDetails?>

    @Query("SELECT * FROM albums WHERE id = :albumId") suspend fun getAlbumById(albumId: String): AlbumEntity?

    @Insert suspend fun insertAlbum(album: AlbumEntity)

    @Query("DELETE FROM albums WHERE id = :albumId") suspend fun deleteAlbum(albumId: String)

    @Query("UPDATE albums SET coverUri = :coverUri, modifiedAt = :modifiedAt WHERE id = :albumId")
    suspend fun updateAlbumCover(albumId: String, coverUri: String?, modifiedAt: Long)

    @Query("DELETE FROM albums") suspend fun deleteAllAlbums()
}
