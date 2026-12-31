package com.anthonyla.paperize.data.repository

import androidx.collection.MutableIntObjectMap
import androidx.collection.MutableScatterSet
import androidx.room.RoomRawQuery
import androidx.room.useReaderConnection
import androidx.room.withTransaction
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.data.database.dao.insertBatches
import com.anthonyla.paperize.data.database.entities.AlbumEntity
import com.anthonyla.paperize.data.mapper.toDomainModel
import com.anthonyla.paperize.data.mapper.toEntity
import com.anthonyla.paperize.data.mapper.toExcludedEntity
import com.anthonyla.paperize.domain.model.AlbumSummary
import com.anthonyla.paperize.domain.model.Folder
import com.anthonyla.paperize.domain.model.FolderSummary
import com.anthonyla.paperize.domain.model.SortOption
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.model.newLibraryId
import com.anthonyla.paperize.domain.repository.AlbumContents
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.FolderAlbumPlan
import com.anthonyla.paperize.domain.repository.FolderContents
import com.anthonyla.paperize.domain.repository.WallpaperPages
import com.anthonyla.paperize.domain.source.ChildDirectory
import com.anthonyla.paperize.domain.source.DocumentSource
import com.anthonyla.paperize.domain.source.SourceImage
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Singleton
class AlbumRepositoryImpl
@Inject
constructor(
    private val documents: DocumentSource,
    private val database: PaperizeDatabase,
) : AlbumRepository {
    private val albumDao = database.albumDao()
    private val wallpaperDao = database.wallpaperDao()
    private val folderDao = database.folderDao()
    private val queueDao = database.wallpaperQueueDao()
    private val excludedDao = database.excludedWallpaperDao()
    private var insertionVersion = 0L

    override suspend fun getAlbumIds() = albumDao.getAlbumIds()

    override fun getAlbumSummariesFlow(): Flow<List<AlbumSummary>> = albumDao.getAlbumSummariesFlow()

    override suspend fun singleFolderId(albumId: String) = albumDao.singleFolderId(albumId)

    override fun albumContents(albumId: String, sort: SortOption) =
        albumDao.getAlbumWithDetailsFlow(albumId).map { row ->
            AlbumContents(
                row?.toDomainModel(sort),
                pages(albumId, row?.directCount ?: 0, sort, "w.albumId = ? AND w.folderId IS NULL"),
            )
        }

    override suspend fun getDirectWallpaperIds(albumId: String) =
        withContext(Dispatchers.IO) {
            wallpaperDao.getDirectWallpaperIds(albumId).use { cursor ->
                val ids = MutableScatterSet<String>(cursor.count)
                while (cursor.moveToNext()) {
                    ensureActive()
                    ids.add(cursor.getString(0))
                }
                ids.asSet()
            }
        }

    override fun folderContents(folderId: String, sort: SortOption) =
        folderDao.getFolderWithCounts(folderId).map { row ->
            FolderContents(
                row?.folder,
                pages(folderId, row?.wallpaperCount ?: 0, sort, "w.folderId = ?"),
                pages(folderId, row?.removedCount ?: 0, sort, "w.folderId = ?", removed = true),
            )
        }

    private fun pages(
        id: String,
        count: Int,
        sort: SortOption,
        where: String,
        removed: Boolean = false,
    ): WallpaperPages {
        val order = "ORDER BY ${sort.wallpaperOrder()}"
        val table = if (removed) "excluded_wallpapers" else "wallpapers"
        val columns = if (removed) "w.*, (SELECT albumId FROM folders WHERE id = w.folderId) AS albumId" else "w.*"
        val select = "SELECT $columns FROM $table w"
        val rowIdQuery = "SELECT w.rowid FROM $table w WHERE $where $order"
        val mutex = Mutex()
        var rowIds: LongArray? = null
        return WallpaperPages(count) { offset, limit ->
            val rows = mutex.withLock {
                if (offset > 0 && rowIds == null) {
                    rowIds = sortedRowIds(rowIdQuery, id, count) ?: return@WallpaperPages emptyList()
                }
                rowIds
            }
            if (rows == null) {
                wallpaperDao.getWallpapers(
                    RoomRawQuery("$select WHERE $where $order LIMIT ?") {
                        it.bindText(1, id)
                        it.bindLong(2, limit.toLong())
                    }
                )
            } else {
                val size = minOf(limit, rows.size - offset)
                if (size <= 0) return@WallpaperPages emptyList()
                val binds = "?,".repeat(size - 1) + "?"
                wallpaperDao.getWallpapers(
                    RoomRawQuery("$select NOT INDEXED WHERE $where AND w.rowid IN ($binds) $order") {
                        it.bindText(1, id)
                        for (i in size - 1 downTo 0) it.bindLong(i + 2, rows[offset + i])
                    }
                )
            }
        }
    }

    private suspend fun sortedRowIds(query: String, id: String, count: Int): LongArray? =
        database.useReaderConnection { connection ->
            val context = currentCoroutineContext()
            connection.usePrepared(query) { statement ->
                statement.bindText(1, id)
                val rows = LongArray(count)
                var i = 0
                while (i < count && statement.step()) {
                    context.ensureActive()
                    rows[i++] = statement.getLong(0)
                }
                rows.takeIf { i == count && !statement.step() }
            }
        }

    override suspend fun getAllFolders() = folderDao.getAllFolders()

    override suspend fun getFolderSummary(folderId: String): FolderSummary? = folderDao.getFolderById(folderId)

    override suspend fun matchingFolderUri(albumId: String, uri: String): String? {
        val key = documents.directoryKey(uri)
        return folderDao.getFolderLocations(albumId).firstOrNull { documents.directoryKey(it.uri) == key }?.uri
    }

    override suspend fun newDirectUris(albumId: String, uris: List<String>) =
        withContext(Dispatchers.IO) {
            pendingDirectUris(albumId, uris).asSet()
        }

    private suspend fun pendingDirectUris(albumId: String, uris: List<String>): MutableScatterSet<String> {
        val pending = MutableScatterSet<String>(uris.size)
        pending.addAll(uris)
        if (uris.size > QUERY_BATCH_SIZE) {
            wallpaperDao.getDirectUris(albumId, uris.size + 1).use { cursor ->
                if (cursor.count == 0) return pending
                if (cursor.count <= uris.size) {
                    val context = currentCoroutineContext()
                    val candidates = MutableIntObjectMap<String>(uris.size)
                    for (uri in uris) candidates[uri.hashCode()] = uri
                    val comparison = CursorTextComparison()
                    while (cursor.moveToNext()) {
                        context.ensureActive()
                        val candidate = candidates[cursor.getInt(1)] ?: continue
                        pending.remove(if (comparison.matches(cursor, 0, candidate)) candidate else cursor.getString(0))
                    }
                    return pending
                }
            }
        }
        for (start in uris.indices step QUERY_BATCH_SIZE) {
            currentCoroutineContext().ensureActive()
            val batch = uris.subList(start, minOf(start + QUERY_BATCH_SIZE, uris.size))
            wallpaperDao.getExistingDirectUris(albumId, batch).use { cursor ->
                while (cursor.moveToNext()) pending.remove(cursor.getString(0))
            }
        }
        return pending
    }

    private suspend fun eligibleChildren(children: Collection<ChildDirectory>): List<ChildDirectory> {
        val names = albumDao.getAlbumNames().toSortedSet(String.CASE_INSENSITIVE_ORDER)
        val known = folderDao.getFolderUris().mapTo(hashSetOf(), documents::directoryKey)
        return children.filter { child ->
            if (child.name.isBlank() || child.name in names) return@filter false
            if (!known.add(documents.directoryKey(child.uri))) return@filter false
            names.add(child.name)
        }
    }

    override suspend fun planFolderAlbums(parentUri: String, children: List<ChildDirectory>) =
        database.withTransaction {
            val eligible = eligibleChildren(children)
            var pending = eligible.toMutableSet()
            var version = insertionVersion
            var retained = false
            FolderAlbumPlan(eligible) { folder, onSaving ->
                database.withTransaction save@{
                    if (version != insertionVersion) {
                        pending = eligibleChildren(pending).toMutableSet()
                        version = insertionVersion
                    }
                    val child = ChildDirectory(folder.uri, folder.name)
                    if (child !in pending || folder.wallpapers.isEmpty()) return@save false
                    albumDao.insertAlbum(AlbumEntity(id = folder.albumId, name = folder.name, coverUri = null))
                    insertFolder(folder, onSaving)
                    if (!retained) {
                        currentCoroutineContext().ensureActive()
                        documents.retainReadPermission(parentUri)
                        retained = true
                    }
                    pending.remove(child)
                    version = insertionVersion
                    true
                }
            }
        }

    override suspend fun createAlbum(name: String): Boolean = database.withTransaction {
        if (albumDao.getAlbumNames().any { it.equals(name, ignoreCase = true) }) return@withTransaction false
        albumDao.insertAlbum(AlbumEntity(id = newLibraryId(), name = name, coverUri = null))
        insertionVersion++
        true
    }

    override suspend fun deleteAlbum(albumId: String) {
        albumDao.deleteAlbum(albumId)
    }

    override suspend fun addWallpapersToAlbum(
        albumId: String,
        wallpapers: List<Wallpaper>,
        onProgress: (saved: Int, total: Int) -> Unit,
    ): Int = database.withTransaction {
        checkNotNull(albumDao.getAlbumById(albumId))
        val pending = pendingDirectUris(albumId, wallpapers.map { it.uri })
        if (pending.isEmpty()) return@withTransaction 0
        val additions =
            if (pending.size == wallpapers.size) wallpapers else wallpapers.filter { pending.remove(it.uri) }
        appendWallpapers(albumId, additions, onProgress)
        refreshAlbum(albumId)
        additions.size
    }

    override suspend fun addFolderToAlbum(
        folder: Folder,
        onProgress: (saved: Int, total: Int) -> Unit,
    ): Boolean = database.withTransaction {
        val albumId = folder.albumId
        checkNotNull(albumDao.getAlbumById(albumId))
        if (matchingFolderUri(albumId, folder.uri) != null) return@withTransaction false
        insertFolder(folder, onProgress)
        true
    }

    private suspend fun insertFolder(folder: Folder, onProgress: (Int, Int) -> Unit) {
        val albumId = folder.albumId
        folderDao.insertFolder(folder.toEntity())
        insertionVersion++
        val images = folder.wallpapers
        if (images.isNotEmpty()) {
            val unique = if (images.hasSortedUniqueUris { it.uri }) images else images.distinctBy { it.uri }
            appendWallpapers(albumId, unique, onProgress)
        }
        refreshAlbum(albumId, folder.id)
    }

    override suspend fun syncFolderToCompleteScan(folderId: String, completeScan: List<SourceImage>) {
        // An unavailable provider can return an empty scan.
        if (completeScan.isEmpty()) return pruneMissingFolderImages(folderId)
        database.withTransaction {
            val albumId = folderDao.getFolderById(folderId)?.albumId ?: return@withTransaction
            val scan = FolderScan(completeScan)
            val stale = scan.reconcile(wallpaperDao, albumId, folderId)
            deleteExclusions(folderId, excludedDao.getExcludedUris(folderId).filterNot(scan::matchExcluded))
            val removed = deleteImages(albumId, folderId, stale)
            val additions = scan.additions(albumId, folderId)
            if (additions.isNotEmpty()) {
                appendWallpapers(albumId, additions) { _, _ -> }
            } else {
                reorderPendingImages(albumId, scan)
            }
            if (removed > 0 || additions.isNotEmpty()) refreshAlbum(albumId)
        }
    }

    private suspend fun reorderPendingImages(albumId: String, scan: FolderScan) {
        val affectedOrders = SortOption.entries.filter(scan::affects)
        if (affectedOrders.isEmpty()) return
        for (screen in ScreenType.entries) {
            val policy = queueDao.policy(albumId, screen)
            val order = affectedOrders.firstOrNull { it.name == policy } ?: continue
            val first = queueDao.getFirstQueuePosition(albumId, screen) ?: continue
            database.openHelper.writableDatabase.execSQL(
                """
                    WITH ranked AS (
                        SELECT q.id, q.wallpaperId, q.queuePosition, ROW_NUMBER() OVER (ORDER BY ${order.wallpaperOrder()}) + ? AS position
                        FROM wallpaper_queue q JOIN wallpapers w ON w.id = q.wallpaperId
                        WHERE q.albumId = ? AND q.screenType = ?
                    )
                    INSERT OR REPLACE INTO wallpaper_queue (id, albumId, wallpaperId, screenType, queuePosition)
                    SELECT id, ?, wallpaperId, ?, position FROM ranked WHERE position <> queuePosition
                """
                    .trimIndent(),
                arrayOf<Any>(first - 1, albumId, screen.name, albumId, screen.name),
            )
        }
    }

    private suspend fun pruneMissingFolderImages(folderId: String) {
        val albumId = folderDao.getFolderById(folderId)?.albumId ?: return
        val missing = confirmedMissing(wallpaperDao.getUrisInCollection(albumId, folderId))
        val forgotten = confirmedMissing(excludedDao.getExcludedUris(folderId))
        if (missing.isEmpty() && forgotten.isEmpty()) return
        database.withTransaction {
            deleteExclusions(folderId, forgotten)
            if (deleteImages(albumId, folderId, missing) > 0) refreshAlbum(albumId)
        }
    }

    private suspend fun deleteExclusions(folderId: String, uris: List<String>) {
        uris.queryBatches().forEach { excludedDao.deleteExcludedUris(folderId, it) }
    }

    private suspend fun appendWallpapers(
        albumId: String,
        wallpapers: List<Wallpaper>,
        onProgress: (saved: Int, total: Int) -> Unit,
    ) {
        val firstOrder = wallpaperDao.getMaxOrder(albumId) + 1
        database.openHelper.writableDatabase.insertBatches(wallpapers, firstOrder, onProgress)
        queueDao.clearAlbumQueues(albumId)
    }

    override suspend fun removeWallpapersFromAlbum(
        albumId: String,
        wallpaperIds: Collection<String>,
    ) {
        database.withTransaction {
            val removed = wallpaperIds.queryBatches().sumOf { wallpaperDao.deleteAlbumWallpapers(albumId, it) }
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
        if (wallpaperDao.containsUri(albumId, folderId, wallpaper.uri)) return@withTransaction
        wallpaperDao.insertWallpapers(listOf(wallpaper.toEntity()))
        queueDao.clearAlbumQueues(albumId)
        refreshAlbum(albumId, folderId)
    }

    override suspend fun removeFoldersFromAlbum(albumId: String, folderIds: Collection<String>) {
        database.withTransaction {
            if (deleteFolders(albumId, folderIds) > 0) refreshAlbum(albumId)
        }
    }

    private suspend fun deleteFolders(albumId: String, ids: Collection<String>): Int =
        ids.queryBatches().sumOf { folderDao.deleteAlbumFolders(albumId, it) }

    override suspend fun deleteAllAlbums() {
        albumDao.deleteAllAlbums()
    }

    override suspend fun pruneMissingEntries(albumId: String) {
        val missingFolders =
            folderDao.getFolderLocations(albumId).mapNotNull { folder ->
                currentCoroutineContext().ensureActive()
                folder.id.takeIf { documents.isMissing(folder.uri, isTree = true) }
            }
        val missingImages = confirmedMissing(wallpaperDao.getUrisInCollection(albumId, null))
        if (missingFolders.isEmpty() && missingImages.isEmpty()) return
        database.withTransaction {
            val removed = deleteFolders(albumId, missingFolders) + deleteImages(albumId, null, missingImages)
            if (removed > 0) refreshAlbum(albumId)
        }
    }

    private suspend fun confirmedMissing(uris: List<String>): List<String> =
        withContext(Dispatchers.IO) {
            uris.filter {
                currentCoroutineContext().ensureActive()
                documents.isMissing(it)
            }
        }

    private suspend fun deleteImages(albumId: String, folderId: String?, uris: List<String>): Int =
        uris.queryBatches().sumOf { wallpaperDao.deleteUrisInCollection(albumId, folderId, it) }

    private suspend fun refreshAlbum(albumId: String, reorderedFolderId: String? = null) {
        folderDao.refreshFolderCovers(albumId, reorderedFolderId)
        albumDao.updateAlbumCover(albumId, wallpaperDao.getAlbumCoverUri(albumId), System.currentTimeMillis())
    }

    private fun Collection<String>.queryBatches() = asSequence().chunked(QUERY_BATCH_SIZE)

    private companion object {
        const val QUERY_BATCH_SIZE = 480
    }
}
