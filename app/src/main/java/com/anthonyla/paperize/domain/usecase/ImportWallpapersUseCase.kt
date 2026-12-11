package com.anthonyla.paperize.domain.usecase

import com.anthonyla.paperize.domain.model.Folder
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.source.DocumentSource
import com.anthonyla.paperize.domain.source.SourceImage
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.first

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
        if (albumRepository.getFolderSummaries(albumId).any { it.uri == uri }) return false
        val source = documents.readFolder(uri, onScanning)
        val folderId = UUID.randomUUID().toString()
        val folder = Folder(
            id = folderId, albumId = albumId, uri = uri, name = source.name, coverUri = null,
            wallpapers = source.images.map { it.toWallpaper(albumId, folderId) }
        )
        return albumRepository.addFolderToAlbum(albumId, folder, onSaving)
    }

    /** One album per direct subfolder that has images; images beside the subfolders are left out. */
    suspend fun addSubfolderAlbums(
        uri: String,
        onScanning: (Int) -> Unit,
        onSaving: (Int, Int) -> Unit
    ): Boolean {
        documents.retainReadPermission(uri)
        val albums = albumRepository.getAlbumSummariesFlow().first()
        val takenNames = albums.mapTo(HashSet()) { it.name.lowercase() }
        val addedUris = albums.flatMapTo(HashSet()) { album ->
            albumRepository.getFolderSummaries(album.id).map { it.uri }
        }
        var found = 0
        val folders = documents.readSubfolders(uri)
            .filter { it.uri !in addedUris && takenNames.add(it.name.lowercase()) }
            .mapNotNull { subfolder ->
                val before = found
                val images = documents.readFolder(subfolder.uri) { onScanning(before + it) }.images
                found += images.size
                if (images.isEmpty()) return@mapNotNull null
                val albumId = UUID.randomUUID().toString()
                val folderId = UUID.randomUUID().toString()
                Folder(
                    id = folderId, albumId = albumId, uri = subfolder.uri, name = subfolder.name, coverUri = null,
                    wallpapers = images.map { it.toWallpaper(albumId, folderId) }
                )
            }
        if (folders.isEmpty()) return false
        albumRepository.addFolderAlbums(folders, onSaving)
        return true
    }
}

internal fun SourceImage.toWallpaper(albumId: String, folderId: String? = null) = Wallpaper(
    id = UUID.randomUUID().toString(), albumId = albumId, folderId = folderId, uri = uri,
    fileName = name, dateModified = modifiedAt
)
