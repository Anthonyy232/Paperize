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

    suspend fun addWallpapersToAlbum(
        albumId: String,
        wallpapers: List<Wallpaper>,
        onProgress: (saved: Int, total: Int) -> Unit
    ): Int

    suspend fun addFolderToAlbum(
        albumId: String,
        folder: Folder,
        onProgress: (saved: Int, total: Int) -> Unit
    ): Boolean

    /** One new album per folder, named after it. */
    suspend fun addFolderAlbums(folders: List<Folder>, onProgress: (saved: Int, total: Int) -> Unit)

    suspend fun syncFolderToCompleteScan(folderId: String, completeScan: List<Wallpaper>)

    suspend fun removeWallpapersFromAlbum(albumId: String, wallpaperIds: List<String>)

    suspend fun removeWallpaper(wallpaperId: String): Wallpaper?

    suspend fun restoreWallpaper(wallpaper: Wallpaper)

    suspend fun removeFolderFromAlbum(albumId: String, folderId: String)

    suspend fun deleteAllAlbums()

    suspend fun pruneMissingEntries(albumId: String)
}
