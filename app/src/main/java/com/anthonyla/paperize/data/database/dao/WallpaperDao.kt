package com.anthonyla.paperize.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.anthonyla.paperize.data.database.entities.WallpaperEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface WallpaperDao {
    @Query("DELETE FROM wallpapers WHERE albumId = :albumId AND id IN (:ids)")
    suspend fun deleteAlbumWallpapers(albumId: String, ids: List<String>): Int

    @Query("SELECT uri FROM wallpapers WHERE albumId = :albumId AND folderId IS :folderId")
    suspend fun getUrisInCollection(albumId: String, folderId: String?): List<String>

    @Query("DELETE FROM wallpapers WHERE albumId = :albumId AND folderId IS :folderId AND uri IN (:uris)")
    suspend fun deleteUrisInCollection(albumId: String, folderId: String?, uris: List<String>): Int

    @Query("SELECT COALESCE(MAX(displayOrder), -1) FROM wallpapers WHERE albumId = :albumId")
    suspend fun getMaxOrder(albumId: String): Int

    @Query("SELECT uri FROM wallpapers WHERE albumId = :albumId ORDER BY folderId IS NOT NULL, displayOrder, id LIMIT 1")
    suspend fun getAlbumCoverUri(albumId: String): String?

    @Query("SELECT * FROM wallpapers WHERE id = :wallpaperId")
    suspend fun getWallpaperById(wallpaperId: String): WallpaperEntity?

    @Query("SELECT horizontalBias FROM wallpapers WHERE id = :wallpaperId")
    fun getHorizontalBiasFlow(wallpaperId: String): Flow<Float?>

    @Query("UPDATE wallpapers SET horizontalBias = :horizontalBias WHERE id = :wallpaperId")
    suspend fun setHorizontalBias(wallpaperId: String, horizontalBias: Float)

    @Insert
    suspend fun insertWallpapers(wallpapers: List<WallpaperEntity>)

    @Query("SELECT id FROM wallpapers WHERE albumId = :albumId ORDER BY displayOrder, id")
    suspend fun getOrderedWallpaperIdsByAlbum(albumId: String): List<String>
}
