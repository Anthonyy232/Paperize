package com.anthonyla.paperize.domain.usecase

import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.FolderSummary
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.source.DocumentSource
import javax.inject.Inject

class RefreshFolderUseCase @Inject constructor(
    private val albumRepository: AlbumRepository,
    private val documents: DocumentSource
) {
    suspend operator fun invoke(folderId: String) {
        val folder = albumRepository.getFolderSummary(folderId) ?: return
        albumRepository.syncFolderToCompleteScan(folderId, documents.scanFolder(folder.uri))
    }

    suspend fun refreshAll(onError: (FolderSummary, Throwable) -> Unit) {
        for ((uri, folders) in albumRepository.getAllFolders().groupBy { it.uri }) {
            val scan = runCatchingCancellable { documents.scanFolder(uri) }
                .onFailure { onError(folders.first(), it) }
                .getOrNull() ?: continue
            for (folder in folders) {
                runCatchingCancellable { albumRepository.syncFolderToCompleteScan(folder.id, scan) }
                    .onFailure { onError(folder, it) }
            }
        }
    }
}
