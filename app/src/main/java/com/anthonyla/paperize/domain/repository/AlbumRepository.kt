package com.anthonyla.paperize.domain.repository

import com.anthonyla.paperize.domain.model.Album
import com.anthonyla.paperize.domain.model.AlbumSummary
import com.anthonyla.paperize.domain.model.Folder
import com.anthonyla.paperize.domain.model.FolderSummary
import com.anthonyla.paperize.domain.model.SortOption
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.source.ChildDirectory
import com.anthonyla.paperize.domain.source.SourceImage
import kotlinx.coroutines.flow.Flow

class WallpaperPages(val count: Int, val load: suspend (offset: Int, limit: Int) -> List<Wallpaper>)

class AlbumContents(val album: Album?, val wallpapers: WallpaperPages)

class FolderContents(val folder: FolderSummary?, val wallpapers: WallpaperPages, val removed: WallpaperPages)

class FolderAlbumPlan(
    val children: List<ChildDirectory>,
    val save: suspend (Folder, (Int, Int) -> Unit) -> Boolean,
)

interface AlbumRepository {
    suspend fun getAlbumIds(): List<String>

    fun getAlbumSummariesFlow(): Flow<List<AlbumSummary>>

    suspend fun singleFolderId(albumId: String): String?

    fun albumContents(albumId: String, sort: SortOption): Flow<AlbumContents>

    suspend fun getDirectWallpaperIds(albumId: String): Set<String>

    fun folderContents(folderId: String, sort: SortOption): Flow<FolderContents>

    suspend fun getAllFolders(): List<FolderSummary>

    suspend fun getFolderSummary(folderId: String): FolderSummary?

    suspend fun matchingFolderUri(albumId: String, uri: String): String?

    suspend fun newDirectUris(albumId: String, uris: List<String>): Set<String>

    suspend fun planFolderAlbums(parentUri: String, children: List<ChildDirectory>): FolderAlbumPlan

    suspend fun createAlbum(name: String): Boolean

    suspend fun deleteAlbum(albumId: String)

    suspend fun addWallpapersToAlbum(
        albumId: String,
        wallpapers: List<Wallpaper>,
        onProgress: (saved: Int, total: Int) -> Unit,
    ): Int

    suspend fun addFolderToAlbum(
        folder: Folder,
        onProgress: (saved: Int, total: Int) -> Unit,
    ): Boolean

    suspend fun syncFolderToCompleteScan(folderId: String, completeScan: List<SourceImage>)

    suspend fun removeWallpapersFromAlbum(albumId: String, wallpaperIds: Collection<String>)

    suspend fun removeWallpaper(wallpaperId: String): Wallpaper?

    suspend fun restoreWallpaper(wallpaper: Wallpaper)

    suspend fun removeFoldersFromAlbum(albumId: String, folderIds: Collection<String>)

    suspend fun deleteAllAlbums()

    suspend fun pruneMissingEntries(albumId: String)
}
