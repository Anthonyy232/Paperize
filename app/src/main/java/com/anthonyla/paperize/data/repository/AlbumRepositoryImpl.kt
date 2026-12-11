package com.anthonyla.paperize.data.repository

import androidx.room.withTransaction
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
import java.util.UUID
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
        albumDao.insertAlbum(AlbumEntity(id = UUID.randomUUID().toString(), name = name, coverUri = null))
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
        folderDao.insertFolder(folder.toEntity())
        insertNewWallpapers(albumId, folder.id, folder.wallpapers, onProgress)
        refreshAlbum(albumId)
        true
    }

    override suspend fun addFolderAlbums(
        folders: List<Folder>,
        onProgress: (saved: Int, total: Int) -> Unit
    ) = database.withTransaction {
        val total = folders.sumOf { it.wallpapers.size }
        var saved = 0
        folders.forEach { folder ->
            albumDao.insertAlbum(AlbumEntity(id = folder.albumId, name = folder.name, coverUri = null))
            folderDao.insertFolder(folder.toEntity())
            insertNewWallpapers(folder.albumId, folder.id, folder.wallpapers) { inFolder, _ ->
                onProgress(saved + inFolder, total)
            }
            saved += folder.wallpapers.size
            refreshAlbum(folder.albumId)
        }
    }

    override suspend fun syncFolderToCompleteScan(folderId: String, completeScan: List<Wallpaper>) {
        // Empty can also mean an unavailable provider: check each image
        if (completeScan.isEmpty()) return pruneMissingFolderImages(folderId)
        database.withTransaction {
            val albumId = folderDao.getFolderById(folderId)?.albumId ?: return@withTransaction
            val scanned = completeScan.mapTo(HashSet()) { it.uri }
            val stale = wallpaperDao.getUrisInCollection(albumId, folderId).filterNot { it in scanned }
            val excluded = excludedDao.getExcludedUris(folderId).toHashSet()
            excluded.filterNot { it in scanned }.chunked(WALLPAPER_BATCH_SIZE).forEach {
                excludedDao.deleteExcludedUris(folderId, it)
            }
            val removed = deleteImages(albumId, folderId, stale)
            val added = insertNewWallpapers(albumId, folderId, completeScan.filterNot { it.uri in excluded }) { _, _ -> }
            if (removed > 0 || added > 0) refreshAlbum(albumId)
        }
    }

    private suspend fun pruneMissingFolderImages(folderId: String) {
        val albumId = folderDao.getFolderById(folderId)?.albumId ?: return
        val missing = getMissingImages(albumId, folderId)
        database.withTransaction {
            if (deleteImages(albumId, folderId, missing) > 0) refreshAlbum(albumId)
        }
    }

    private suspend fun insertNewWallpapers(
        albumId: String,
        folderId: String?,
        wallpapers: List<Wallpaper>,
        onProgress: (Int, Int) -> Unit
    ): Int {
        val existing = wallpaperDao.getUrisInCollection(albumId, folderId).toHashSet()
        val firstOrder = wallpaperDao.getMaxOrder(albumId) + 1
        val additions = wallpapers.filter { existing.add(it.uri) }
            .mapIndexed { index, wallpaper -> wallpaper.copy(displayOrder = firstOrder + index) }
        if (additions.isEmpty()) return 0
        insertWallpapersChunked(additions, onProgress)
        queueDao.clearAlbumQueues(albumId)
        return additions.size
    }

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

    override suspend fun pruneMissingEntries(albumId: String) {
        val missingFolders = folderDao.getFoldersByAlbum(albumId)
            .filter { documents.isMissing(it.uri, isTree = true) }
        val missingImages = getMissingImages(albumId, null)
        database.withTransaction {
            val removed = missingFolders.sumOf { folderDao.deleteAlbumFolder(albumId, it.id) } +
                deleteImages(albumId, null, missingImages)
            if (removed > 0) refreshAlbum(albumId)
        }
    }

    private suspend fun getMissingImages(albumId: String, folderId: String?): List<String> =
        wallpaperDao.getUrisInCollection(albumId, folderId).filter { documents.isMissing(it) }

    private suspend fun deleteImages(albumId: String, folderId: String?, uris: List<String>): Int =
        uris.chunked(WALLPAPER_BATCH_SIZE).sumOf { wallpaperDao.deleteUrisInCollection(albumId, folderId, it) }

    private suspend fun refreshAlbum(albumId: String) {
        folderDao.refreshFolderCovers(albumId)
        albumDao.updateAlbumCover(albumId, wallpaperDao.getAlbumCoverUri(albumId), System.currentTimeMillis())
    }

    private companion object {
        const val WALLPAPER_BATCH_SIZE = 500
    }
}
