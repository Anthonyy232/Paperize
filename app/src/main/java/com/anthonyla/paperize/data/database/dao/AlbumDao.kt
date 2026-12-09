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
    @Query("""
        SELECT a.id, a.name, a.coverUri, (SELECT COUNT(*) FROM wallpapers w WHERE w.albumId = a.id) AS wallpaperCount,
            (SELECT f.id FROM folders f WHERE f.albumId = a.id
                AND NOT EXISTS (SELECT 1 FROM wallpapers w WHERE w.albumId = a.id AND w.folderId IS NULL)
                GROUP BY f.albumId HAVING COUNT(*) = 1) AS onlyFolderId
        FROM albums a
        ORDER BY a.modifiedAt DESC
    """)
    fun getAlbumSummariesFlow(): Flow<List<AlbumSummary>>

    @Transaction
    @Query("SELECT * FROM albums WHERE id = :albumId")
    fun getAlbumWithDetailsFlow(albumId: String): Flow<AlbumWithDetails?>

    @Query("SELECT * FROM albums WHERE id = :albumId")
    suspend fun getAlbumById(albumId: String): AlbumEntity?

    @Insert
    suspend fun insertAlbum(album: AlbumEntity)

    @Query("DELETE FROM albums WHERE id = :albumId")
    suspend fun deleteAlbum(albumId: String)

    @Query("UPDATE albums SET coverUri = :coverUri, modifiedAt = :modifiedAt WHERE id = :albumId")
    suspend fun updateAlbumCover(albumId: String, coverUri: String?, modifiedAt: Long)

    @Query("DELETE FROM albums")
    suspend fun deleteAllAlbums()
}
