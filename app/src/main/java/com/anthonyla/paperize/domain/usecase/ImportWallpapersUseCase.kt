package com.anthonyla.paperize.domain.usecase

import com.anthonyla.paperize.domain.model.Folder
import com.anthonyla.paperize.domain.model.newLibraryId
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.source.DocumentSource
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ImportWallpapersUseCase @Inject constructor(
    private val documents: DocumentSource,
    private val albumRepository: AlbumRepository
) {
    suspend fun addImages(albumId: String, uris: List<String>, onSaving: (Int, Int) -> Unit): Boolean =
        withContext(Dispatchers.IO) {
            val selection = uris.distinct()
            selection.forEach { documents.retainReadPermission(it) }
            val pending = albumRepository.newDirectUris(albumId, selection)
            if (pending.isEmpty()) return@withContext false
            val images = selection.mapNotNull { uri ->
                if (uri in pending) documents.readImage(uri).toWallpaper(albumId) else null
            }
            albumRepository.addWallpapersToAlbum(albumId, images, onSaving) > 0
        }

    suspend fun addFolder(
        albumId: String,
        uri: String,
        onScanning: (Int) -> Unit,
        onSaving: (Int, Int) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        documents.retainReadPermission(uri)
        if (albumRepository.containsFolder(albumId, uri)) return@withContext false
        val source = documents.readFolder(uri, onScanning)
        val folderId = newLibraryId()
        val folder = Folder(
            id = folderId, albumId = albumId, uri = uri, name = source.name, coverUri = null,
            wallpapers = source.images.map { it.toWallpaper(albumId, folderId) }
        )
        albumRepository.addFolderToAlbum(albumId, folder, onSaving)
    }
}
