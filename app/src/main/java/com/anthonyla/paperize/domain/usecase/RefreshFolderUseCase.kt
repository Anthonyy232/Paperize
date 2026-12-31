package com.anthonyla.paperize.domain.usecase

import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.FolderSummary
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.source.DocumentSource
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class RefreshFolderUseCase
@Inject
constructor(
    private val albumRepository: AlbumRepository,
    private val documents: DocumentSource,
) {
    private val refreshLock = Mutex()

    suspend operator fun invoke(folderId: String) = refreshLock.withLock {
        val folder = albumRepository.getFolderSummary(folderId) ?: return@withLock
        albumRepository.syncFolderToCompleteScan(folderId, documents.scanFolder(folder.uri))
    }

    suspend fun refreshAll(onError: (FolderSummary, Throwable) -> Unit) {
        for ((uri, folders) in albumRepository.getAllFolders().groupBy { it.uri }) {
            refreshLock.withLock {
                val scan =
                    runCatchingCancellable { documents.scanFolder(uri) }
                        .onFailure { onError(folders.first(), it) }
                        .getOrNull() ?: return@withLock
                for (folder in folders) {
                    runCatchingCancellable { albumRepository.syncFolderToCompleteScan(folder.id, scan) }
                        .onFailure { onError(folder, it) }
                }
            }
        }
    }
}
