package com.anthonyla.paperize.domain.usecase

import com.anthonyla.paperize.domain.model.Folder
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.source.DocumentSource
import com.anthonyla.paperize.domain.source.SourceImage
import java.util.UUID
import javax.inject.Inject

class ImportWallpapersUseCase @Inject constructor(
    private val documents: DocumentSource,
    private val albumRepository: AlbumRepository
) {
    suspend fun addImages(albumId: String, uris: List<String>, onSaving: (Int, Int) -> Unit): Boolean {
        val images = uris.map { uri ->
            documents.retainReadPermission(uri)
            documents.readImage(uri).toWallpaper(albumId)
        }
        return albumRepository.addWallpapersToAlbum(albumId, images, onSaving) > 0
    }

    suspend fun addFolder(
        albumId: String,
        uri: String,
        onScanning: (Int) -> Unit,
        onSaving: (Int, Int) -> Unit
    ): Boolean {
        documents.retainReadPermission(uri)
        // Saves a scan; the insert checks again atomically
        if (albumRepository.getFolderSummaries(albumId).any { it.uri == uri }) return false
        val source = documents.readFolder(uri, onScanning)
        val folderId = UUID.randomUUID().toString()
        val folder = Folder(
            id = folderId, albumId = albumId, uri = uri, name = source.name, coverUri = null,
            wallpapers = source.images.map { it.toWallpaper(albumId, folderId) }
        )
        return albumRepository.addFolderToAlbum(albumId, folder, onSaving)
    }
}

internal fun SourceImage.toWallpaper(albumId: String, folderId: String? = null) = Wallpaper(
    id = UUID.randomUUID().toString(), albumId = albumId, folderId = folderId, uri = uri,
    fileName = name, dateModified = modifiedAt
)
