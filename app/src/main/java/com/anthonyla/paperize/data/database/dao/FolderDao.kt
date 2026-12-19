package com.anthonyla.paperize.data.database.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import com.anthonyla.paperize.data.database.entities.FolderEntity
import com.anthonyla.paperize.domain.model.FolderSummary
import kotlinx.coroutines.flow.Flow

data class FolderWithCounts(
    @Embedded val folder: FolderSummary,
    val wallpaperCount: Int,
    val removedCount: Int
)

data class FolderLocation(val id: String, val uri: String)

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders")
    suspend fun getAllFolders(): List<FolderSummary>

    @Query("SELECT id, uri FROM folders WHERE albumId = :albumId")
    suspend fun getFolderLocations(albumId: String): List<FolderLocation>

    @Query("DELETE FROM folders WHERE albumId = :albumId AND id IN (:folderIds)")
    suspend fun deleteAlbumFolders(albumId: String, folderIds: List<String>): Int

    @Query("SELECT EXISTS(SELECT 1 FROM folders WHERE albumId = :albumId AND uri = :uri)")
    suspend fun containsUri(albumId: String, uri: String): Boolean

    @Query("""
        SELECT f.*,
            (SELECT COUNT(*) FROM wallpapers WHERE folderId = :folderId) AS wallpaperCount,
            (SELECT COUNT(*) FROM excluded_wallpapers WHERE folderId = :folderId) AS removedCount
        FROM folders f WHERE f.id = :folderId
    """)
    fun getFolderWithCounts(folderId: String): Flow<FolderWithCounts?>

    @Query("SELECT * FROM folders WHERE id = :folderId")
    suspend fun getFolderById(folderId: String): FolderSummary?

    @Insert
    suspend fun insertFolder(folder: FolderEntity)

    @Query("""
        UPDATE folders SET coverUri = (
            SELECT uri FROM wallpapers WHERE folderId = folders.id ORDER BY displayOrder, id LIMIT 1
        ) WHERE albumId = :albumId
        AND (coverUri IS NOT NULL OR EXISTS(SELECT 1 FROM wallpapers WHERE folderId = folders.id))
        AND (
            id = :reorderedFolderId OR NOT EXISTS(
                SELECT 1 FROM wallpapers
                WHERE uri = folders.coverUri AND folderId = folders.id
            )
        )
    """)
    suspend fun refreshFolderCovers(albumId: String, reorderedFolderId: String? = null)
}
