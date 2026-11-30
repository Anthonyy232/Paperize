package com.anthonyla.paperize.domain.repository

import com.anthonyla.paperize.domain.model.Album
import com.anthonyla.paperize.domain.model.AlbumSummary
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.model.Folder
import com.anthonyla.paperize.domain.model.FolderSummary
import kotlinx.coroutines.flow.Flow

interface AlbumRepository {
    fun getAlbumSummariesFlow(): Flow<List<AlbumSummary>>

    fun getAlbumByIdFlow(albumId: String): Flow<Album?>

    fun getFolderByIdFlow(folderId: String): Flow<Folder?>

    suspend fun getFolderSummaries(albumId: String): List<FolderSummary>

    suspend fun getFolderSummary(folderId: String): FolderSummary?

    suspend fun createAlbum(name: String)

    suspend fun deleteAlbum(albumId: String)

    /** Returns the number of new images. Progress counts rows written within the transaction. */
    suspend fun addWallpapersToAlbum(
        albumId: String,
        wallpapers: List<Wallpaper>,
        onProgress: (saved: Int, total: Int) -> Unit = { _, _ -> }
    ): Int

    /** Returns false for an existing folder URI. Progress counts images written within the transaction. */
    suspend fun addFolderToAlbum(
        albumId: String,
        folder: Folder,
        onProgress: (saved: Int, total: Int) -> Unit = { _, _ -> }
    ): Boolean

    /** Makes a folder match a complete scan of it. */
    suspend fun syncFolderWallpapers(
        albumId: String,
        folderId: String,
        wallpapers: List<Wallpaper>
    )

    suspend fun removeWallpapersFromAlbum(albumId: String, wallpaperIds: List<String>)

    /** Removes one wallpaper; a folder image is also kept out of later rescans. Returns it for [restoreWallpaper]. */
    suspend fun removeWallpaper(wallpaperId: String): Wallpaper?

    /** Puts a removed wallpaper back where it was. */
    suspend fun restoreWallpaper(wallpaper: Wallpaper)

    suspend fun removeFolderFromAlbum(albumId: String, folderId: String)

    suspend fun deleteAllAlbums()

    /** Removes confirmed missing entries and updates covers in the same transaction. */
    suspend fun pruneMissingEntries(albumId: String): Int
}
