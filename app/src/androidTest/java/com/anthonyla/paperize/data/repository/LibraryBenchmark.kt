package com.anthonyla.paperize.data.repository

import android.content.Context
import android.util.Log
import androidx.paging.PagingSource
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.data.database.entities.AlbumEntity
import com.anthonyla.paperize.data.database.entities.QueuePolicy
import com.anthonyla.paperize.data.mapper.toEntity
import com.anthonyla.paperize.data.source.AndroidDocumentSource
import com.anthonyla.paperize.domain.model.PlaybackOrder
import com.anthonyla.paperize.domain.model.SortOption
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.repository.WallpaperPages
import com.anthonyla.paperize.domain.source.DocumentSource
import com.anthonyla.paperize.domain.source.SourceFolder
import com.anthonyla.paperize.domain.source.SourceImage
import com.anthonyla.paperize.domain.usecase.ImportWallpapersUseCase
import com.anthonyla.paperize.domain.usecase.RefreshFolderUseCase
import com.anthonyla.paperize.logPeakMemory
import com.anthonyla.paperize.measureWork
import com.anthonyla.paperize.presentation.common.WallpaperPageSource
import com.anthonyla.paperize.testFolder
import com.anthonyla.paperize.testWallpaper
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

class LibraryBenchmark {
    @Test
    fun largeLibrary() {
        val arguments = InstrumentationRegistry.getArguments()
        val size = arguments.getString("librarySize")?.toInt() ?: 0
        assumeTrue(size > 20)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val albumId = UUID.randomUUID().toString()
        val folderId = UUID.randomUUID().toString()
        val uri = "content://com.android.externalstorage.documents/tree/primary%3APictures%2FPhotos"
        val images =
            List(size) {
                val name = "IMG_${it.toString().padStart(6, '0')}.jpg"
                testWallpaper(
                        UUID.randomUUID().toString(),
                        albumId,
                        "$uri/document/primary%3APictures%2FPhotos%2F$name",
                        folderId,
                    )
                    .copy(fileName = name)
            }
        val scan = images.map { SourceImage(it.uri, it.fileName, it.dateModified) }
        val documents =
            object : DocumentSource by AndroidDocumentSource(context) {
                override fun retainReadPermission(uri: String) {}

                override suspend fun readFolder(uri: String, onProgress: (Int) -> Unit) = SourceFolder("Photos", scan)

                override suspend fun scanFolder(uri: String, onProgress: (Int) -> Unit) = scan
            }
        val db = Room.databaseBuilder(context, PaperizeDatabase::class.java, "benchmark-$albumId").build()
        try {
            runBlocking {
                val albums = AlbumRepositoryImpl(documents, db)
                val rotation = WallpaperRepositoryImpl(db)
                val refresh = RefreshFolderUseCase(albums, documents)
                val sql = db.openHelper.readableDatabase
                fun pragma(key: String) =
                    sql.query("PRAGMA $key").use {
                        it.moveToFirst()
                        it.getLong(0)
                    }
                fun databaseBytes() = (pragma("page_count") - pragma("freelist_count")) * pragma("page_size")
                if (arguments.getString("importOnly") == "true") {
                    val importer = ImportWallpapersUseCase(documents, albums)
                    measureWork("import-folder", beforeEach = { db.clearAllTables() }) {
                        albums.createAlbum("Album")
                        val id = albums.getAlbumSummariesFlow().first().single().id
                        check(importer.addFolder(id, uri, {}, { _, _ -> }))
                    }
                    val imported = albums.getAlbumSummariesFlow().first().single()
                    assertEquals(size, imported.wallpaperCount)
                    Log.i("PaperizeBench", "import database bytes=" + databaseBytes())
                    logPeakMemory()
                    return@runBlocking
                }
                db.albumDao().insertAlbum(AlbumEntity(albumId, "Album", null))
                if (arguments.getString("foldersOnly") == "true") {
                    val ids = List(size) { UUID.randomUUID().toString() }
                    val folders = ids.mapIndexed { i, id ->
                        testFolder(id, albumId).copy(uri = "$uri-$i", coverUri = images[i].uri).toEntity()
                    }
                    val nested = images.mapIndexed { i, image ->
                        image.copy(folderId = ids[i], displayOrder = i).toEntity()
                    }
                    measureWork(
                        "remove-folders",
                        beforeEach = {
                            db.withTransaction {
                                folders.forEach { db.folderDao().insertFolder(it) }
                                db.wallpaperDao().insertWallpapers(nested)
                            }
                        },
                    ) {
                        albums.removeFoldersFromAlbum(albumId, ids)
                    }
                    assertEquals(0, albums.getAlbumSummariesFlow().first().single().wallpaperCount)
                    return@runBlocking
                }
                if (arguments.getString("directImportOnly") == "true") {
                    val direct = images.map { it.copy(folderId = null) }.shuffled(kotlin.random.Random(1))
                    measureWork(
                        "import-direct",
                        beforeEach = {
                            db.clearAllTables()
                            db.albumDao().insertAlbum(AlbumEntity(albumId, "Album", null))
                        },
                    ) {
                        assertEquals(size, albums.addWallpapersToAlbum(albumId, direct) { _, _ -> })
                    }
                    logPeakMemory()
                    measureWork("reimport-direct") {
                        assertEquals(0, albums.addWallpapersToAlbum(albumId, direct) { _, _ -> })
                    }
                    logPeakMemory()
                    return@runBlocking
                }
                if (arguments.getString("directOnly") == "true") {
                    val direct = images.map { it.copy(folderId = null) }.shuffled(kotlin.random.Random(1))
                    logPeakMemory()
                    albums.addWallpapersToAlbum(albumId, direct) { _, _ -> }
                    logPeakMemory()
                    measureWork("direct-open") {
                        val contents = albums.albumContents(albumId, SortOption.DATE_ADDED_DESC).first()
                        checkNotNull(contents.album)
                        val page = contents.wallpapers.page()
                        assertEquals(minOf(64, size), page.data.size)
                        assertEquals(size, page.data.size + page.itemsAfter)
                    }
                    measureWork("direct-name") {
                        val contents = albums.albumContents(albumId, SortOption.NAME_ASC).first()
                        checkNotNull(contents.album)
                        val page = contents.wallpapers.page()
                        assertEquals(images.first().id, page.data.first().id)
                    }
                    logPeakMemory()
                    measureWork("select-all") { assertEquals(size, albums.getDirectWallpaperIds(albumId).size) }
                    logPeakMemory()
                    return@runBlocking
                }
                albums.addFolderToAlbum(testFolder(folderId, albumId).copy(uri = uri, wallpapers = images)) { _, _ -> }
                if (arguments.getString("shortcutOnly") == "true") {
                    measureWork("shortcut") { assertEquals(folderId, db.albumDao().singleFolderId(albumId)) }
                    db.albumDao().insertAlbum(AlbumEntity("other", "Other", null))
                    db.wallpaperDao()
                        .insertWallpapers(
                            images.map { it.copy(id = "other-" + it.id, albumId = "other", folderId = null).toEntity() }
                        )
                    measureWork("shortcut-mixed") { assertEquals(folderId, db.albumDao().singleFolderId(albumId)) }
                    return@runBlocking
                }
                if (arguments.getString("skewOnly") == "true") {
                    measureWork(
                        "shuffle-lapping-lock",
                        beforeEach = {
                            db.wallpaperQueueDao().clearAllQueues()
                            db.wallpaperQueueDao().savePolicy(QueuePolicy(albumId, ScreenType.LOCK, "SHUFFLE"))
                            sql.execSQL(
                                """
                            INSERT INTO wallpaper_queue (albumId, wallpaperId, screenType, queuePosition)
                            SELECT albumId, id, 'LOCK', ? - displayOrder FROM wallpapers
                            WHERE albumId = ? AND displayOrder >= ?
                        """,
                                arrayOf<Any>(size - 1, albumId, size / 10),
                            )
                        },
                    ) {
                        val home = rotation.getAndDequeueWallpaper(albumId, ScreenType.HOME, PlaybackOrder.Shuffle)
                        assertEquals(images.last().id, home?.id)
                    }
                    assertEquals(
                        images.last().id,
                        rotation.getAndDequeueWallpaper(albumId, ScreenType.LOCK, PlaybackOrder.Shuffle)?.id,
                    )
                    Log.i("PaperizeBench", "uneven queues database bytes=" + databaseBytes())
                    return@runBlocking
                }
                if (arguments.getString("refreshOnly") == "true") {
                    measureWork("refresh") { refresh(folderId) }
                    val reordered = listOf(SourceImage("$uri/document/000.jpg", "000.jpg", 0L)) + scan
                    albums.syncFolderToCompleteScan(folderId, reordered)
                    measureWork("refresh-after-prepend") { albums.syncFolderToCompleteScan(folderId, reordered) }
                    albums.removeWallpaper(images[size / 2].id)
                    measureWork("refresh-after-exclude") { albums.syncFolderToCompleteScan(folderId, reordered) }
                    assertEquals(size, albums.getAlbumSummariesFlow().first().single().wallpaperCount)
                    return@runBlocking
                }
                if (arguments.getString("editsOnly") == "true") {
                    val direct = testWallpaper("direct", albumId, "content://direct")
                    measureWork("direct-edit") {
                        assertEquals(1, albums.addWallpapersToAlbum(albumId, listOf(direct)) { _, _ -> })
                        albums.removeWallpapersFromAlbum(albumId, listOf(direct.id))
                    }
                    measureWork("non-cover-edit") {
                        albums.restoreWallpaper(checkNotNull(albums.removeWallpaper(images.last().id)))
                    }
                    measureWork("cover-edit") {
                        albums.restoreWallpaper(checkNotNull(albums.removeWallpaper(images.first().id)))
                    }
                    assertEquals(images.first().uri, db.folderDao().getFolderById(folderId)?.coverUri)
                    val reduced = scan.dropLast(size / 10)
                    measureWork("replace-tenth") {
                        albums.syncFolderToCompleteScan(folderId, reduced)
                        albums.syncFolderToCompleteScan(folderId, scan)
                    }
                    return@runBlocking
                }
                if (arguments.getString("queueOnly") == "true") {
                    val beforeQueue = databaseBytes()
                    measureWork("sorted-first") {
                        db.wallpaperQueueDao().clearAllQueues()
                        val first =
                            rotation.getAndDequeueWallpaper(
                                albumId,
                                ScreenType.HOME,
                                PlaybackOrder.Sorted(SortOption.NAME_DESC),
                            )
                        assertEquals(images.last().id, first?.id)
                    }
                    Log.i("PaperizeBench", "sorted queue bytes=" + (databaseBytes() - beforeQueue))
                    measureWork("sorted-next") {
                        checkNotNull(
                            rotation.getAndDequeueWallpaper(
                                albumId,
                                ScreenType.HOME,
                                PlaybackOrder.Sorted(SortOption.NAME_DESC),
                            )
                        )
                    }
                    measureWork("sorted-midpoint") {
                        rotation.startSequenceAfter(
                            albumId,
                            ScreenType.HOME,
                            images[size / 2].id,
                            PlaybackOrder.Sorted(SortOption.NAME_ASC),
                        )
                        val next =
                            rotation.getAndDequeueWallpaper(
                                albumId,
                                ScreenType.HOME,
                                PlaybackOrder.Sorted(SortOption.NAME_ASC),
                            )
                        assertEquals(images[size / 2 + 1].id, next?.id)
                    }
                    val ascending = PlaybackOrder.Sorted(SortOption.NAME_ASC)
                    measureWork(
                        "sorted-wrap",
                        beforeEach = {
                            rotation.startSequenceAfter(albumId, ScreenType.HOME, images.last().id, ascending)
                        },
                    ) {
                        assertEquals(
                            images.first().id,
                            rotation.getAndDequeueWallpaper(albumId, ScreenType.HOME, ascending)?.id,
                        )
                    }
                    measureWork("sorted-two-screens") {
                        for (screen in listOf(ScreenType.HOME, ScreenType.LOCK)) {
                            rotation.startSequenceAfter(albumId, screen, images.first().id, ascending)
                            assertEquals(images[1].id, rotation.getAndDequeueWallpaper(albumId, screen, ascending)?.id)
                        }
                    }
                    measureWork("sorted-synchronized") {
                        val home = checkNotNull(rotation.getAndDequeueWallpaper(albumId, ScreenType.HOME, ascending))
                        rotation.startSequenceAfter(albumId, ScreenType.LOCK, home.id, ascending)
                    }
                    assertEquals(null, db.wallpaperQueueDao().getFirstQueuePosition(albumId, ScreenType.LOCK))
                    measureWork(
                        "manual-skip",
                        beforeEach = {
                            db.wallpaperQueueDao().clearAllQueues()
                            rotation.setCurrentWallpaper(albumId, ScreenType.HOME, images.last().id)
                        },
                    ) {
                        rotation.recordAppliedAndSkip(
                            albumId,
                            ScreenType.HOME,
                            images[size / 2].id,
                            PlaybackOrder.Album,
                        )
                        assertEquals(
                            images.first().id,
                            rotation.getAndDequeueWallpaper(albumId, ScreenType.HOME, PlaybackOrder.Album)?.id,
                        )
                    }
                    measureWork("restore-front") {
                        db.wallpaperQueueDao().clearAllQueues()
                        val first =
                            checkNotNull(rotation.getAndDequeueWallpaper(albumId, ScreenType.HOME, PlaybackOrder.Album))
                        rotation.restoreWallpaperToQueueFront(albumId, ScreenType.HOME, first.id)
                        assertEquals(
                            first.id,
                            rotation.getAndDequeueWallpaper(albumId, ScreenType.HOME, PlaybackOrder.Album)?.id,
                        )
                    }
                    return@runBlocking
                }
                measureWork("open-album") {
                    val contents = albums.albumContents(albumId, SortOption.DATE_ADDED_DESC).first()
                    assertEquals(1, checkNotNull(contents.album).folders.size)
                    assertEquals(0, contents.wallpapers.page().data.size)
                }
                logPeakMemory()
                measureWork("folder-first-page") {
                    val contents = albums.folderContents(folderId, SortOption.DATE_ADDED_DESC).first()
                    checkNotNull(contents.folder)
                    val page = contents.wallpapers.page()
                    assertEquals(minOf(size, 64), page.data.size)
                    assertEquals(size, page.data.size + page.itemsAfter)
                    assertEquals(0, contents.removed.page().data.size)
                }
                if (arguments.getString("folderOnly") == "true") {
                    measureWork("folder-name-page") {
                        assertEquals(
                            images.first().id,
                            albums
                                .folderContents(folderId, SortOption.NAME_ASC)
                                .first()
                                .wallpapers
                                .page()
                                .data
                                .first()
                                .id,
                        )
                    }
                    measureWork("folder-middle-page") {
                        val page =
                            albums
                                .folderContents(folderId, SortOption.DATE_ADDED_DESC)
                                .first()
                                .wallpapers
                                .page(start = size / 2)
                        assertEquals(size / 2, page.itemsBefore)
                    }
                    for (sort in
                        listOf(SortOption.DATE_ADDED_DESC, SortOption.NAME_DESC, SortOption.DATE_MODIFIED_ASC)) {
                        val pages = albums.folderContents(folderId, sort).first().wallpapers
                        measureWork("folder-deep-$sort") {
                            val offset = maxOf(0, size - 128)
                            val page = pages.load(offset, 64)
                            assertEquals(minOf(size, 64), page.size)
                            if (sort == SortOption.NAME_DESC)
                                assertEquals(images[size - offset - 1].id, page.first().id)
                        }
                        measureWork("folder-scroll-$sort") {
                            val window = minOf(64, size / 8)
                            for (index in 0 until 4) {
                                val offset = size / 2 + index * window
                                val page = pages.load(offset, window)
                                assertEquals(window, page.size)
                                if (sort == SortOption.NAME_DESC)
                                    assertEquals(images[size - offset - 1].id, page.first().id)
                            }
                        }
                    }
                    return@runBlocking
                }
                measureWork("refresh") { refresh(folderId) }
                measureWork("restore-existing") { albums.restoreWallpaper(images.last()) }
                measureWork("refill") {
                    db.wallpaperQueueDao().clearAllQueues()
                    assertEquals(
                        images.first().id,
                        rotation.getAndDequeueWallpaper(albumId, ScreenType.HOME, PlaybackOrder.Album)?.id,
                    )
                }
                measureWork("rotate") {
                    checkNotNull(rotation.getAndDequeueWallpaper(albumId, ScreenType.HOME, PlaybackOrder.Album))
                }
                fun queueRows() =
                    sql.query("SELECT COUNT(*) FROM wallpaper_queue").use {
                        it.moveToFirst()
                        it.getInt(0)
                    }
                assertEquals(0, queueRows())
                Log.i("PaperizeBench", "one queue database bytes=" + databaseBytes())
                measureWork("pick") {
                    rotation.startSequenceAfter(albumId, ScreenType.HOME, images[size / 2].id)
                    assertEquals(
                        images[size / 2 + 1].id,
                        rotation.getAndDequeueWallpaper(albumId, ScreenType.HOME, PlaybackOrder.Album)?.id,
                    )
                }
                measureWork("shuffle-both") {
                    db.wallpaperQueueDao().clearAllQueues()
                    checkNotNull(rotation.getAndDequeueWallpaper(albumId, ScreenType.HOME, PlaybackOrder.Shuffle))
                }
                assertEquals(size, queueRows())
                Log.i("PaperizeBench", "two queues database bytes=" + databaseBytes())
                checkNotNull(rotation.getAndDequeueWallpaper(albumId, ScreenType.LOCK, PlaybackOrder.Shuffle))
                measureWork("shuffle-rotate-pair") {
                    val home =
                        checkNotNull(rotation.getAndDequeueWallpaper(albumId, ScreenType.HOME, PlaybackOrder.Shuffle))
                    val lock =
                        checkNotNull(rotation.getAndDequeueWallpaper(albumId, ScreenType.LOCK, PlaybackOrder.Shuffle))
                    assertEquals(home.id, lock.id)
                }
                logPeakMemory()
            }
        } finally {
            db.close()
            context.deleteDatabase("benchmark-$albumId")
        }
    }
}

internal suspend fun WallpaperPages.page(start: Int? = null): PagingSource.LoadResult.Page<Int, Wallpaper> {
    val params =
        if (start == null) PagingSource.LoadParams.Refresh<Int>(null, loadSize = 64, placeholdersEnabled = true)
        else PagingSource.LoadParams.Append(start, loadSize = 64, placeholdersEnabled = true)
    val result = WallpaperPageSource(this).load(params)
    if (result is PagingSource.LoadResult.Error) throw result.throwable
    return result as PagingSource.LoadResult.Page
}
