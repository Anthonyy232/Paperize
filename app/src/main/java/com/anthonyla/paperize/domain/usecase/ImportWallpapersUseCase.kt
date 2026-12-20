package com.anthonyla.paperize.domain.usecase

import com.anthonyla.paperize.domain.model.Folder
import com.anthonyla.paperize.domain.model.newLibraryId
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.source.ChildDirectory
import com.anthonyla.paperize.domain.source.DocumentSource
import com.anthonyla.paperize.domain.source.SourceFolder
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
        albumRepository.addFolderToAlbum(source.toFolder(albumId, uri), onSaving)
    }

    suspend fun newSubfolders(uri: String): List<ChildDirectory> = withContext(Dispatchers.IO) {
        documents.retainReadPermission(uri)
        val known = albumRepository.getAllFolders().mapTo(hashSetOf()) { documents.directoryKey(it.uri) }
        documents.childDirectories(uri).filter { it.name.isNotBlank() && known.add(documents.directoryKey(it.uri)) }
    }

    suspend fun addSubfolders(
        children: List<ChildDirectory>,
        onScanning: (Int) -> Unit,
        onSaving: (Int, Int) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        var added = false
        for (child in children) {
            onScanning(0)
            val source = documents.readFolder(child.uri, onScanning)
            if (source.images.isEmpty()) continue
            val folder = source.copy(name = child.name).toFolder(newLibraryId(), child.uri)
            if (albumRepository.createFolderAlbum(folder, onSaving)) added = true
        }
        added
    }

    private fun SourceFolder.toFolder(albumId: String, uri: String): Folder {
        val folderId = newLibraryId()
        return Folder(
            id = folderId, albumId = albumId, uri = uri, name = name, coverUri = null,
            wallpapers = images.map { it.toWallpaper(albumId, folderId) }
        )
    }
}
