package com.anthonyla.paperize.domain.usecase

import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.source.DocumentSource
import javax.inject.Inject

class RefreshFolderUseCase @Inject constructor(
    private val albumRepository: AlbumRepository,
    private val documents: DocumentSource
) {
    suspend operator fun invoke(folderId: String) {
        val folder = albumRepository.getFolderSummary(folderId) ?: return
        val source = documents.readFolder(folder.uri)
        albumRepository.syncFolderWallpapers(
            folder.albumId, folderId, source.images.map { it.toWallpaper(folder.albumId, folderId) }
        )
    }
}
