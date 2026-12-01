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

    /** Number of new images; progress counts rows written in the transaction. */
    suspend fun addWallpapersToAlbum(
        albumId: String,
        wallpapers: List<Wallpaper>,
        onProgress: (saved: Int, total: Int) -> Unit
    ): Int

    /** False for an existing folder URI; progress counts images written in the transaction. */
    suspend fun addFolderToAlbum(
        albumId: String,
        folder: Folder,
        onProgress: (saved: Int, total: Int) -> Unit
    ): Boolean

    /** [wallpapers] is a complete scan; an empty one only removes images confirmed missing. */
    suspend fun syncFolderWallpapers(folderId: String, wallpapers: List<Wallpaper>)

    suspend fun removeWallpapersFromAlbum(albumId: String, wallpaperIds: List<String>)

    /** Keeps a folder image out of later rescans; the result is for [restoreWallpaper]. */
    suspend fun removeWallpaper(wallpaperId: String): Wallpaper?

    suspend fun restoreWallpaper(wallpaper: Wallpaper)

    suspend fun removeFolderFromAlbum(albumId: String, folderId: String)

    suspend fun deleteAllAlbums()

    /** Only folders and direct images confirmed missing. */
    suspend fun pruneMissingEntries(albumId: String)
}
