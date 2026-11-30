package com.anthonyla.paperize.data.repository

import androidx.room.withTransaction
import com.anthonyla.paperize.core.util.generateId
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.data.database.entities.AlbumEntity
import com.anthonyla.paperize.data.mapper.toDomainModel
import com.anthonyla.paperize.data.mapper.toEntity
import com.anthonyla.paperize.data.mapper.toExcludedEntity
import com.anthonyla.paperize.data.mapper.toSummary
import com.anthonyla.paperize.domain.model.Album
import com.anthonyla.paperize.domain.model.AlbumSummary
import com.anthonyla.paperize.domain.model.Folder
import com.anthonyla.paperize.domain.model.FolderSummary
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.source.DocumentSource
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Singleton
class AlbumRepositoryImpl @Inject constructor(
    private val documents: DocumentSource,
    private val database: PaperizeDatabase
) : AlbumRepository {
    private val albumDao = database.albumDao()
    private val wallpaperDao = database.wallpaperDao()
    private val folderDao = database.folderDao()
    private val queueDao = database.wallpaperQueueDao()
    private val excludedDao = database.excludedWallpaperDao()

    companion object {
        private const val WALLPAPER_BATCH_SIZE = 500
    }

    override fun getAlbumSummariesFlow(): Flow<List<AlbumSummary>> =
        albumDao.getAlbumSummariesFlow()

    override fun getAlbumByIdFlow(albumId: String): Flow<Album?> =
        albumDao.getAlbumWithDetailsFlow(albumId).map { it?.toDomainModel() }

    override fun getFolderByIdFlow(folderId: String): Flow<Folder?> =
        folderDao.getFolderWithWallpapersFlow(folderId).map { it?.toDomainModel() }

    override suspend fun getFolderSummaries(albumId: String): List<FolderSummary> =
        folderDao.getFoldersByAlbum(albumId).map { it.toSummary() }

    override suspend fun getFolderSummary(folderId: String): FolderSummary? =
        folderDao.getFolderById(folderId)?.toSummary()

    override suspend fun createAlbum(name: String) {
        albumDao.insertAlbum(AlbumEntity(id = generateId(), name = name, coverUri = null))
    }

    override suspend fun deleteAlbum(albumId: String) {
        albumDao.deleteAlbum(albumId)
    }

    override suspend fun addWallpapersToAlbum(
        albumId: String,
        wallpapers: List<Wallpaper>,
        onProgress: (saved: Int, total: Int) -> Unit
    ): Int = database.withTransaction {
        checkNotNull(albumDao.getAlbumById(albumId))
        insertNewWallpapers(albumId, null, wallpapers, onProgress).also { if (it > 0) refreshAlbum(albumId) }
    }

    override suspend fun addFolderToAlbum(
        albumId: String,
        folder: Folder,
        onProgress: (saved: Int, total: Int) -> Unit
    ): Boolean = database.withTransaction {
        checkNotNull(albumDao.getAlbumById(albumId))
        if (folderDao.containsUri(albumId, folder.uri)) return@withTransaction false
        folderDao.insertFolder(folder.toEntity().copy(displayOrder = folderDao.getMaxOrder(albumId) + 1))
        insertNewWallpapers(albumId, folder.id, folder.wallpapers, onProgress)
        refreshAlbum(albumId)
        true
    }

    override suspend fun syncFolderWallpapers(
        albumId: String,
        folderId: String,
        wallpapers: List<Wallpaper>
    ) = database.withTransaction {
        checkNotNull(albumDao.getAlbumById(albumId))
        val scanned = wallpapers.mapTo(HashSet()) { it.uri }
        // An empty scan can be an unavailable provider, so it removes nothing.
        val stale = if (scanned.isEmpty()) emptyList()
            else wallpaperDao.getUrisInCollection(albumId, folderId).filterNot { it in scanned }
        val excluded = excludedDao.getExcludedUris(folderId).toHashSet()
        if (scanned.isNotEmpty()) excluded.filterNot { it in scanned }.chunked(WALLPAPER_BATCH_SIZE).forEach {
            excludedDao.deleteExcludedUris(folderId, it)
        }
        var removed = 0
        stale.chunked(WALLPAPER_BATCH_SIZE).forEach {
            removed += wallpaperDao.deleteFolderWallpapersByUris(albumId, folderId, it)
        }
        val added = insertNewWallpapers(albumId, folderId, wallpapers.filterNot { it.uri in excluded }) { _, _ -> }
        if (removed > 0 || added > 0) refreshAlbum(albumId)
    }

    private suspend fun insertNewWallpapers(
        albumId: String,
        folderId: String?,
        wallpapers: List<Wallpaper>,
        onProgress: (Int, Int) -> Unit
    ): Int {
        // A folder can be removed while its provider scan is in flight.
        if (folderId != null && folderDao.getFolderById(folderId)?.albumId != albumId) return 0
        val existing = wallpaperDao.getUrisInCollection(albumId, folderId).toHashSet()
        val firstOrder = wallpaperDao.getMaxOrder(albumId) + 1
        val additions = wallpapers.filter { existing.add(it.uri) }
            .mapIndexed { index, wallpaper -> wallpaper.copy(displayOrder = firstOrder + index) }
        if (additions.isEmpty()) return 0
        insertWallpapersChunked(additions, onProgress)
        queueDao.clearAlbumQueues(albumId)
        return additions.size
    }

    /** Report chunk progress within the caller's transaction; cancellation rolls back every chunk. */
    private suspend fun insertWallpapersChunked(
        wallpapers: List<Wallpaper>,
        onProgress: (saved: Int, total: Int) -> Unit
    ) {
        val total = wallpapers.size
        var saved = 0
        wallpapers.chunked(WALLPAPER_BATCH_SIZE).forEach { chunk ->
            wallpaperDao.insertWallpapers(chunk.map { it.toEntity() })
            saved += chunk.size
            onProgress(saved, total)
        }
    }

    override suspend fun removeWallpapersFromAlbum(
        albumId: String,
        wallpaperIds: List<String>
    ) {
        database.withTransaction {
            val removed = wallpaperIds.chunked(WALLPAPER_BATCH_SIZE)
                .sumOf { wallpaperDao.deleteAlbumWallpapers(albumId, it) }
            if (removed > 0) refreshAlbum(albumId)
        }
    }

    override suspend fun removeWallpaper(wallpaperId: String): Wallpaper? = database.withTransaction {
        val wallpaper = wallpaperDao.getWallpaperById(wallpaperId)?.toDomainModel() ?: return@withTransaction null
        wallpaper.folderId?.let { excludedDao.insertExcludedWallpaper(wallpaper.toExcludedEntity(it)) }
        removeWallpapersFromAlbum(wallpaper.albumId, listOf(wallpaperId))
        wallpaper
    }

    override suspend fun restoreWallpaper(wallpaper: Wallpaper) = database.withTransaction {
        val albumId = wallpaper.albumId
        val folderId = wallpaper.folderId
        if (folderId != null) excludedDao.deleteExcludedUris(folderId, listOf(wallpaper.uri))
        // The same image can be imported again before an undo.
        if (wallpaper.uri in wallpaperDao.getUrisInCollection(albumId, folderId)) return@withTransaction
        wallpaperDao.insertWallpapers(listOf(wallpaper.toEntity()))
        queueDao.clearAlbumQueues(albumId)
        refreshAlbum(albumId)
    }

    override suspend fun removeFolderFromAlbum(albumId: String, folderId: String) {
        database.withTransaction {
            if (folderDao.deleteAlbumFolder(albumId, folderId) > 0) refreshAlbum(albumId)
        }
    }

    override suspend fun deleteAllAlbums() {
        albumDao.deleteAllAlbums()
    }

    override suspend fun pruneMissingEntries(albumId: String): Int {
        val missingFolders = folderDao.getFoldersByAlbum(albumId)
            .filter { documents.isMissing(it.uri, isTree = true) }.map { it.id }.toSet()
        val missingImages = mutableListOf<String>()
        var afterId: String? = null
        while (true) {
            val batch = wallpaperDao.getWallpapersByAlbumPage(albumId, WALLPAPER_BATCH_SIZE, afterId)
            if (batch.isEmpty()) break
            batch.filter { it.folderId !in missingFolders && documents.isMissing(it.uri) }
                .mapTo(missingImages) { it.id }
            afterId = batch.last().id
        }
        return database.withTransaction {
            var removed = missingFolders.sumOf { folderDao.deleteAlbumFolder(albumId, it) }
            missingImages.chunked(WALLPAPER_BATCH_SIZE).forEach {
                removed += wallpaperDao.deleteAlbumWallpapers(albumId, it)
            }
            if (removed > 0) refreshAlbum(albumId)
            removed
        }
    }

    /** Within the caller's transaction. */
    private suspend fun refreshAlbum(albumId: String) {
        folderDao.refreshFolderCovers(albumId)
        albumDao.updateAlbumCover(albumId, wallpaperDao.getAlbumCoverUri(albumId), System.currentTimeMillis())
    }
}
