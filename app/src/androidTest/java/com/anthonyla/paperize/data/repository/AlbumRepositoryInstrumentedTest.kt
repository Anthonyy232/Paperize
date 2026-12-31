package com.anthonyla.paperize.data.repository

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.StaticScreen
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.data.database.entities.AlbumEntity
import com.anthonyla.paperize.data.database.entities.QueuePolicy
import com.anthonyla.paperize.data.mapper.toEntity
import com.anthonyla.paperize.data.source.AndroidDocumentSource
import com.anthonyla.paperize.di.AppModule
import com.anthonyla.paperize.domain.model.AlbumSummary
import com.anthonyla.paperize.domain.model.PlaybackOrder
import com.anthonyla.paperize.domain.model.SortOption
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.model.WallpaperFrame
import com.anthonyla.paperize.domain.model.frame
import com.anthonyla.paperize.domain.source.ChildDirectory
import com.anthonyla.paperize.domain.source.DocumentSource
import com.anthonyla.paperize.domain.source.SourceImage
import com.anthonyla.paperize.domain.usecase.ImportWallpapersUseCase
import com.anthonyla.paperize.testFolder
import com.anthonyla.paperize.testWallpaper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AlbumRepositoryInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, PaperizeDatabase::class.java).build()
    private val wallpapers = WallpaperRepositoryImpl(db)
    private var missing: (String) -> Boolean = { false }
    private val documents =
        object : DocumentSource by AndroidDocumentSource(context) {
            override suspend fun isMissing(uri: String, isTree: Boolean) = missing(uri)
        }
    private val albums = AlbumRepositoryImpl(documents, db)

    @After fun close() = db.close()

    @Test
    fun addingImagesKeepsTheLockPickAsTheSharedRotationPosition() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "A", null))
        fun image(n: Int) = testWallpaper("$n", "album", "content://$n").copy(fileName = "$n.jpg")
        addImages((1..5).map(::image))
        for ((index, order) in listOf(PlaybackOrder.Album, PlaybackOrder.Sorted(SortOption.NAME_ASC)).withIndex()) {
            wallpapers.startSequenceAfter("album", ScreenType.HOME, "1", order)
            wallpapers.startSequenceAfter("album", ScreenType.LOCK, "4", order, advanceHome = true)
            addImages(listOf(image(6 + index)))
            assertEquals("1", wallpapers.displayedWallpaper(StaticScreen.HOME).first()?.id)
            assertEquals("5", wallpapers.getAndDequeueWallpaper("album", ScreenType.HOME, order)?.id)
        }
    }

    @Test
    fun shortcutOnlyOpensTheSoleFolderWithoutLooseImages() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "A", null))
        assertNull(albums.singleFolderId("album"))
        albums.addFolderToAlbum(testFolder("one", "album")) { _, _ -> }
        assertEquals("one", albums.singleFolderId("album"))
        addImages(listOf(testWallpaper("loose", "album", "uri")))
        assertNull(albums.singleFolderId("album"))
        albums.removeWallpaper("loose")
        assertEquals("one", albums.singleFolderId("album"))
        albums.addFolderToAlbum(testFolder("two", "album").copy(uri = "other")) { _, _ -> }
        assertNull(albums.singleFolderId("album"))
    }

    private val tree = "content://test/tree/root"
    private val grants = mutableListOf<String>()

    private fun bulkImporter(vararg names: String, onGrant: () -> Unit = {}): ImportWallpapersUseCase {
        val source =
            object : DocumentSource by documents {
                override fun retainReadPermission(uri: String) {
                    grants.add(uri)
                    onGrant()
                }

                override suspend fun childDirectories(uri: String) = names.map {
                    ChildDirectory("$tree/document/$it", it)
                }

                override suspend fun scanFolder(uri: String, onProgress: (Int) -> Unit): List<SourceImage> =
                    when {
                        uri.endsWith("empty") -> emptyList()
                        uri.endsWith("blocked") -> throw SecurityException("No access")
                        else -> listOf(SourceImage("$uri/image", "1.jpg", 1))
                    }
            }
        return ImportWallpapersUseCase(source, AlbumRepositoryImpl(source, db))
    }

    @Test
    fun bulkImportSkipsEmptyExistingAndDuplicateFolders() = runBlocking {
        assertTrue(albums.createAlbum("SAME"))
        val imports = bulkImporter("A", "a", "B", "empty", "same")
        val plan = imports.newSubfolders(tree)
        assertEquals(listOf("A", "B", "empty"), plan.children.map { it.name })
        assertTrue(grants.isEmpty())
        assertTrue(imports.addSubfolders(plan, {}, { _, _ -> }))
        assertFalse(imports.addSubfolders(imports.newSubfolders(tree), {}, { _, _ -> }))
        assertEquals(listOf(tree), grants)
        val imported = albums.getAlbumSummariesFlow().first().filter { it.wallpaperCount > 0 }
        assertEquals(setOf("A", "B"), imported.map { it.name }.toSet())
        assertEquals(3, albums.getAlbumIds().size)
        for (album in imported) {
            val standalone = "content://test/tree/" + album.name
            assertEquals("$tree/document/" + album.name, albums.matchingFolderUri(album.id, standalone))
            assertFalse(imports.addFolder(album.id, standalone, {}, { _, _ -> }))
            assertEquals(listOf(tree), grants)
            assertEquals(1, album.wallpaperCount)
        }
    }

    @Test
    fun unreadableChildReportsFailureAfterImportingAccessibleSiblings() = runBlocking {
        val imports = bulkImporter("A", "blocked", "C")
        val result = runCatching { imports.addSubfolders(imports.newSubfolders(tree), {}, { _, _ -> }) }
        assertTrue(result.exceptionOrNull() is SecurityException)
        assertEquals(setOf("A", "C"), albums.getAlbumSummariesFlow().first().map { it.name }.toSet())
        assertEquals(listOf(tree), grants)
    }

    @Test
    fun cancellingFirstSaveRollsBackAlbumWithoutTakingPermission() = runBlocking {
        val imports = bulkImporter("A")
        val result = runCatching {
            imports.addSubfolders(imports.newSubfolders(tree), {}) { _, _ -> throw CancellationException() }
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertTrue(grants.isEmpty())
        assertTrue(albums.getAlbumIds().isEmpty())
    }

    @Test
    fun cancellationAtGrantAcquisitionKeepsTheFirstCommittedAlbum() = runBlocking {
        lateinit var job: Job
        val imports = bulkImporter("A", "B") { job.cancel() }
        val plan = imports.newSubfolders(tree)
        job = launch { imports.addSubfolders(plan, {}, { _, _ -> }) }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(listOf(tree), grants)
        assertEquals("A", albums.getAlbumSummariesFlow().first().single().name)
    }

    @Test
    fun cancelledImportKeepsOnlyCompletedAlbumsAndRetrySkipsThem() = runBlocking {
        val imports = bulkImporter("A", "B", "C")
        val plan = imports.newSubfolders(tree)
        var scans = 0
        val result = runCatching {
            imports.addSubfolders(plan, { if (++scans == 2) throw CancellationException() }, { _, _ -> })
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(listOf(tree), grants)
        assertEquals("A", albums.getAlbumSummariesFlow().first().single().name)
        val retry = imports.newSubfolders(tree)
        assertEquals(listOf("B", "C"), retry.children.map { it.name })
        assertTrue(imports.addSubfolders(retry, {}, { _, _ -> }))
        assertEquals(3, albums.getAlbumIds().size)
    }

    @Test
    fun competingPreviewsRecheckCommittedFoldersWithoutRetainingAnotherGrant() = runBlocking {
        val imports = bulkImporter("A")
        val first = imports.newSubfolders(tree)
        val second = imports.newSubfolders(tree)
        assertTrue(grants.isEmpty())
        assertTrue(imports.addSubfolders(first, {}, { _, _ -> }))
        assertFalse(imports.addSubfolders(second, {}, { _, _ -> }))
        assertEquals(listOf(tree), grants)
        assertEquals(1, albums.getAlbumIds().size)
    }

    @Test
    fun sortedPlaybackMatchesLibraryAndPreservesSkipsRestoresAndWraparound() = runBlocking {
        for (order in SortOption.entries) {
            db.clearAllTables()
            db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
            addImages(
                listOf("b", "c", "a", "d").mapIndexed { i, name ->
                    testWallpaper(name, "album", "content://$name")
                        .copy(
                            fileName = "$name.jpg",
                            addedAt = (i % 2).toLong(),
                            dateModified = (3 - i).toLong(),
                        )
                }
            )
            val expected =
                when (order) {
                    SortOption.NAME_ASC -> listOf("a", "b", "c", "d")
                    SortOption.NAME_DESC -> listOf("d", "c", "b", "a")
                    SortOption.DATE_ADDED_ASC -> listOf("b", "a", "c", "d")
                    SortOption.DATE_ADDED_DESC -> listOf("c", "d", "b", "a")
                    SortOption.DATE_MODIFIED_ASC -> listOf("d", "a", "c", "b")
                    SortOption.DATE_MODIFIED_DESC -> listOf("b", "c", "a", "d")
                }
            assertEquals(expected, albums.albumContents("album", order).first().wallpapers.load(0, 4).map { it.id })
            suspend fun next() =
                wallpapers.getAndDequeueWallpaper("album", ScreenType.HOME, PlaybackOrder.Sorted(order))?.id
            assertEquals(expected.first(), next())
            wallpapers.recordAppliedAndSkip("album", ScreenType.HOME, expected[2], PlaybackOrder.Sorted(order))
            assertEquals(expected[1], next())
            wallpapers.restoreWallpaperToQueueFront("album", ScreenType.HOME, expected[1], PlaybackOrder.Sorted(order))
            assertEquals(expected[1], next())
            assertEquals(expected.last(), next())
            assertEquals(expected.first(), next())
            wallpapers.startSequenceAfter("album", ScreenType.HOME, expected[1], PlaybackOrder.Sorted(order))
            assertEquals(expected[2], next())
            assertEquals(
                expected.first(),
                wallpapers.getAndDequeueWallpaper("album", ScreenType.LIVE, PlaybackOrder.Sorted(order))?.id,
            )
        }
    }

    @Test
    fun concurrentAlbumCreationRejectsCaseVariants() = runBlocking {
        val requests = listOf("Été", "ÉTÉ").map { async { albums.createAlbum(it) } }
        assertEquals(1, requests.count { it.await() })
        assertEquals(1, albums.getAlbumIds().size)
        assertTrue(albums.createAlbum("Winter"))
    }

    @Test
    fun theLibraryOpensInItsOwnV5File() {
        val library = AppModule.providePaperizeDatabase(context)
        try {
            assertEquals("paperize_v5.db", library.openHelper.databaseName)
        } finally {
            library.close()
        }
    }

    @Test
    fun existingImagesOnlyMatchDirectItemsInTheSelectedAlbum() = runBlocking {
        for (id in listOf("album", "other")) db.albumDao().insertAlbum(AlbumEntity(id, id, null))
        val selection = (0..1200).map { "content://image-$it" }
        addImages(listOf(testWallpaper("direct", "album", selection.last())))
        albums.addWallpapersToAlbum("other", listOf(testWallpaper("other", "other", selection[500]))) { _, _ -> }
        val image = testWallpaper("nested", "album", selection.first(), "folder")
        albums.addFolderToAlbum(testFolder("folder", "album").copy(wallpapers = listOf(image))) { _, _ -> }
        assertEquals(selection.dropLast(1).toSet(), albums.newDirectUris("album", selection))
    }

    @Test
    fun bulkImportsMatchExactUrisWhetherTheAlbumOrTheSelectionIsLarger() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val images =
            List(1025) { testWallpaper("id-$it", "album", "content://photos/$it") } +
                testWallpaper("long", "album", "content://photos/" + "été/".repeat(90))
        val collision = testWallpaper("collision", "album", "content://photos/Aa")
        assertEquals(images.size + 1, addImages(images + collision))
        val selected = images.takeLast(501).map { it.uri }
        val newUri = "content://photos/BB"
        assertEquals(collision.uri.hashCode(), newUri.hashCode())
        for (extra in listOf(0, 600)) {
            val fresh = listOf(newUri) + List(extra) { "content://new/$it" }
            assertEquals(fresh.toSet(), albums.newDirectUris("album", selected + fresh))
        }
        val addition = testWallpaper("added", "album", newUri)
        assertEquals(1, addImages(images + addition + addition))
        assertEquals(images.size + 2, albums.getDirectWallpaperIds("album").size)
        val reversed = (images + collision + addition).map { it.uri }.reversed()
        assertTrue(albums.newDirectUris("album", reversed).isEmpty())
    }

    @Test
    fun uriHashCollisionsNeverMatchOrDeleteADifferentPhoto() = runBlocking {
        val first = testWallpaper("first", "album", "content://images/Aa")
        val other = testWallpaper("other", "album", "content://images/BB")
        assertEquals(first.uri.hashCode(), other.uri.hashCode())
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        addImages(listOf(first))
        assertEquals(setOf(other.uri), albums.newDirectUris("album", listOf(other.uri)))
        assertFalse(db.wallpaperDao().containsUri("album", null, other.uri))
        albums.restoreWallpaper(other)
        assertEquals(setOf(first.id, other.id), albums.getDirectWallpaperIds("album"))
        missing = { it == first.uri }
        albums.pruneMissingEntries("album")
        assertEquals(setOf(other.id), albums.getDirectWallpaperIds("album"))
        assertTrue(db.wallpaperDao().containsUri("album", null, other.uri))
    }

    @Test
    fun partialInsertBatchesPreserveMetadataOrderProgressAndUniqueness() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        addImages(listOf(testWallpaper("existing", "album", "content://old")))
        val images =
            List(537) { index ->
                testWallpaper("image-$index", "album", "content://image-$index")
                    .copy(
                        fileName = "Photo $index.jpg",
                        dateModified = 1000L + index,
                        addedAt = 2000L + index,
                        horizontalBias = if (index % 2 == 0) 0.25f else 0.75f,
                        verticalBias = 0.125f,
                        zoom = 2f,
                    )
            }
        val progress = mutableListOf<Pair<Int, Int>>()
        assertEquals(
            537,
            albums.addWallpapersToAlbum("album", images + images.first()) { saved, total ->
                progress.add(saved to total)
            },
        )
        assertTrue(progress.size > 1)
        assertTrue(progress.all { (saved, total) -> saved in 1..images.size && total == images.size })
        assertTrue(progress.zipWithNext().all { (a, b) -> a.first < b.first })
        assertEquals(images.size, progress.last().first)
        for (index in listOf(0, 99, 100, 499, 500, 536)) {
            val image = images[index]
            assertEquals(image.toEntity(index + 1), db.wallpaperDao().getWallpaperById(image.id))
        }
        assertEquals(538, albums.getDirectWallpaperIds("album").size)
    }

    @Test
    fun cancellingAChunkedFolderImportRollsBackAllRows() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val folder =
            testFolder("folder", "album")
                .copy(
                    wallpapers =
                        (0..599).map {
                            testWallpaper("image-$it", "album", uri = "content://image-$it", folderId = "folder")
                        }
                )
        val failure = runCatching {
            albums.addFolderToAlbum(folder) { saved, total ->
                if (saved < total) throw CancellationException("User cancelled")
            }
        }
            .exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertEquals(0, db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album").size)
        assertNull(albums.folderContents("folder", SortOption.DATE_ADDED_DESC).first().folder)
        assertNull(db.albumDao().getAlbumById("album")?.coverUri)
    }

    @Test
    fun albumSummariesListMostRecentlyModifiedFirstWithTheirImageCounts() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("old", "Old", null, modifiedAt = 1))
        db.albumDao().insertAlbum(AlbumEntity("new", "New", null, modifiedAt = 2))
        db.wallpaperDao().insertWallpapers((1..2).map { testWallpaper("$it", "old", uri = "content://$it").toEntity() })

        assertEquals(
            listOf(AlbumSummary("new", "New", null, 0), AlbumSummary("old", "Old", null, 2)),
            albums.getAlbumSummariesFlow().first(),
        )
    }

    @Test
    fun removingNothingLeavesTheModifiedTimeAlone() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("old", "Old", null, modifiedAt = 1))

        albums.removeWallpapersFromAlbum("old", listOf("gone"))
        albums.removeFoldersFromAlbum("old", listOf("gone"))

        assertEquals(1L, db.albumDao().getAlbumById("old")?.modifiedAt)
    }

    @Test
    fun albumGridReturnsDirectImagesAndFolderCoversWithoutLoadingFolderContents() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val nested = testWallpaper("nested", "album", "content://nested", "folder")
        addFolder(listOf(nested))
        addImages(listOf(testWallpaper("direct", "album", "content://direct")))
        val contents = albums.albumContents("album", SortOption.DATE_ADDED_DESC).first()
        val album = checkNotNull(contents.album)
        assertEquals(listOf("direct"), contents.wallpapers.page().data.map { it.id })
        assertEquals(setOf("direct"), albums.getDirectWallpaperIds("album"))
        assertEquals(nested.uri, album.folders.single().coverUri)
        assertEquals("folder", album.folders.single().id)
        assertEquals(listOf(nested), folderImages())
        assertEquals(2, albums.getAlbumSummariesFlow().first().single().wallpaperCount)
    }

    @Test
    fun refreshingAFolderUpdatesCoverAndRotationQueueTogether() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val first = testWallpaper("first", "album", uri = "content://first")
        db.wallpaperDao().insertWallpapers(listOf(first.toEntity()))
        db.wallpaperQueueDao().restoreQueueItem("album", ScreenType.HOME, "first")
        db.folderDao().insertFolder(testFolder("folder", "album").toEntity())
        val second = first.copy(id = "second", uri = "content://second", folderId = "folder")

        syncFolder(listOf(second))
        assertTrue(db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.HOME).isEmpty())
        assertEquals(2, db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album").size)
        assertEquals("content://second", db.folderDao().getFolderById("folder")?.coverUri)
    }

    @Test
    fun removingCoverUsesOnlyWallpapersFromThatAlbum() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("one", "One", "content://shared"))
        db.albumDao().insertAlbum(AlbumEntity("two", "Two", "content://shared"))
        val cover = testWallpaper("cover", "one", uri = "content://shared")
        val replacement = cover.copy(id = "replacement", uri = "content://replacement", displayOrder = 1)
        db.wallpaperDao()
            .insertWallpapers(
                listOf(cover, replacement, cover.copy(id = "other", albumId = "two")).map { it.toEntity() }
            )

        albums.removeWallpapersFromAlbum("one", listOf("cover", "other"))
        assertEquals("content://replacement", db.albumDao().getAlbumById("one")?.coverUri)
        assertEquals("content://shared", db.albumDao().getAlbumById("two")?.coverUri)
        assertNotNull(db.wallpaperDao().getWallpaperById("other"))
    }

    @Test
    fun coverRefreshUsesDisplayOrderAndClearsEmptyFolders() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        db.folderDao().insertFolder(testFolder("folder", "album").toEntity())
        val later = testWallpaper("later", "album", uri = "content://later", folderId = "folder", displayOrder = 9)
        val first = later.copy(id = "first", uri = "content://first", displayOrder = 1)
        val direct = later.copy(id = "direct", folderId = null, uri = "content://direct", displayOrder = 99)
        db.wallpaperDao().insertWallpapers(listOf(later, first, direct).map { it.toEntity() })

        db.folderDao().refreshFolderCovers("album")
        assertEquals("content://first", db.folderDao().getFolderById("folder")?.coverUri)
        assertEquals("content://direct", db.wallpaperDao().getAlbumCoverUri("album"))

        db.wallpaperDao().deleteAlbumWallpapers("album", listOf("later", "first"))
        db.folderDao().refreshFolderCovers("album")
        assertNull(db.folderDao().getFolderById("folder")?.coverUri)
    }

    @Test
    fun restoringAnEarlierCoverLeavesUnchangedFoldersAlone() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val first = testWallpaper("first", "album", "content://first", "folder")
        val second = first.copy(id = "second", uri = "content://second")
        addFolder(listOf(first, second))
        albums.addFolderToAlbum(
            testFolder("other", "album")
                .copy(
                    uri = "content://other",
                    wallpapers = listOf(first.copy(id = "other", folderId = "other")),
                )
        ) { _, _ ->
        }
        db.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER no_unrelated_update BEFORE UPDATE ON folders WHEN OLD.id = 'other'
            BEGIN SELECT RAISE(ABORT, 'Unrelated cover rewrite'); END
        """
        )
        val removed = checkNotNull(albums.removeWallpaper(first.id))
        assertEquals(second.uri, albums.getFolderSummary("folder")?.coverUri)
        albums.restoreWallpaper(removed)
        assertEquals(first.uri, albums.getFolderSummary("folder")?.coverUri)
    }

    @Test
    fun concurrentImportsDeduplicateInsideTheTransaction() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val image = testWallpaper("one", "album", uri = "content://same")
        val first = async(Dispatchers.IO) { addImages(listOf(image)) }
        val second = async(Dispatchers.IO) { addImages(listOf(image.copy(id = "two"), image.copy(id = "again"))) }
        assertEquals(1, first.await() + second.await())
        assertEquals(1, db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album").size)
    }

    @Test
    fun refreshAddsAFolderCopyOfADirectImageButNothingToARemovedFolder() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val image = testWallpaper("direct", "album", uri = "content://same")
        addImages(listOf(image))
        db.folderDao().insertFolder(testFolder("folder", "album").toEntity())

        syncFolder(listOf(image))
        assertEquals(listOf("content://same"), db.wallpaperDao().getUrisInCollection("album", "folder"))

        db.folderDao().deleteAlbumFolders("album", listOf("folder"))
        syncFolder(listOf(image))
        assertEquals(listOf("direct"), db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album"))
    }

    @Test
    fun concurrentQueueCreationKeepsBothScreensInSyncAndDoesNotRefillConsumedItems() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        addImages(
            (1..8).map {
                testWallpaper("image-$it", "album", uri = "content://image-$it")
            }
        )
        val home =
            async(Dispatchers.IO) { wallpapers.getAndDequeueWallpaper("album", ScreenType.HOME, PlaybackOrder.Shuffle) }
        val lock =
            async(Dispatchers.IO) { wallpapers.getAndDequeueWallpaper("album", ScreenType.LOCK, PlaybackOrder.Shuffle) }
        assertEquals(home.await(), lock.await())
        val expected = db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.HOME)
        assertEquals(7, expected.toSet().size)
        assertEquals(expected, db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.LOCK))
        wallpapers.recordAppliedAndSkip("album", ScreenType.HOME, expected.first(), PlaybackOrder.Shuffle)
        assertEquals(expected.drop(1), db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.HOME))
    }

    @Test
    fun shuffledRefillKeepsTheOtherScreensRemainingOrderThenAddsEachMissingImageOnce() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        addImages((1..4).map { testWallpaper("image-$it", "album", uri = "content://photo-$it") })
        val queue = db.wallpaperQueueDao()
        val remaining = listOf("image-3", "image-1")
        queue.savePolicy(QueuePolicy("album", ScreenType.LOCK, "SHUFFLE"))
        remaining.asReversed().forEach { queue.restoreQueueItem("album", ScreenType.LOCK, it) }
        assertEquals("image-3", wallpapers.getAndDequeueWallpaper("album", ScreenType.HOME, PlaybackOrder.Shuffle)?.id)
        val home = queue.getQueuedWallpaperIds("album", ScreenType.HOME)
        assertEquals("image-1", home.first())
        assertEquals(listOf("image-2", "image-4"), home.drop(1).sorted())
        assertEquals(remaining, queue.getQueuedWallpaperIds("album", ScreenType.LOCK))
    }

    @Test
    fun orderedRefillBreaksTiesByIdAndSkipsGaps() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val images = listOf("z" to 1, "c" to 9, "a" to 9)
        db.wallpaperDao()
            .insertWallpapers(
                images.map { (id, order) ->
                    testWallpaper(id, "album", uri = "content://$id", displayOrder = order).toEntity()
                }
            )
        val ids = List(4) { wallpapers.getAndDequeueWallpaper("album", ScreenType.LIVE, PlaybackOrder.Album)?.id }
        assertEquals(listOf("z", "a", "c", "z"), ids)
        val queue = db.wallpaperQueueDao()
        wallpapers.startSequenceAfter("album", ScreenType.LIVE, "a")
        assertEquals(listOf("c"), queue.getQueuedWallpaperIds("album", ScreenType.LIVE))
        wallpapers.startSequenceAfter("album", ScreenType.LIVE, "c")
        assertTrue(queue.getQueuedWallpaperIds("album", ScreenType.LIVE).isEmpty())
        wallpapers.startSequenceAfter("album", ScreenType.LIVE, "missing")
        assertEquals(listOf("z", "a", "c"), queue.getQueuedWallpaperIds("album", ScreenType.LIVE))
    }

    @Test
    fun dequeuingRefillsAClearedQueueAndFindsNothingOnlyInAnEmptyAlbum() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        assertNull(wallpapers.getAndDequeueWallpaper("album", ScreenType.HOME, PlaybackOrder.Album))
        addImages(listOf(testWallpaper("image", "album")))

        db.wallpaperQueueDao().clearAllQueues()
        assertEquals("image", wallpapers.getAndDequeueWallpaper("album", ScreenType.HOME, PlaybackOrder.Album)?.id)
    }

    @Test
    fun rescanningTheSameUrisPreservesIdentityAndQueueEvenIfOrderChanges() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val images = (1..3).map { testWallpaper("id-$it", "album", uri = "content://$it", folderId = "folder") }
        addFolder(images)
        wallpapers.getAndDequeueWallpaper("album", ScreenType.HOME, PlaybackOrder.Album)
        syncFolder(images)
        syncFolder(images.reversed())
        assertEquals(images.map { it.id }, db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album"))
        assertEquals(listOf("id-2", "id-3"), db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.HOME))
    }

    @Test
    fun refreshUpdatesStableDocumentsAndResortsOnlyPendingImages() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val a =
            testWallpaper("a", "album", "content://a", "folder")
                .copy(
                    fileName = "C.jpg",
                    dateModified = 10,
                    addedAt = 1,
                    horizontalBias = 0.25f,
                    zoom = 2f,
                )
        val b =
            testWallpaper("b", "album", "content://b", "folder")
                .copy(fileName = "B.jpg", dateModified = 20, addedAt = 3)
        val c =
            testWallpaper("c", "album", "content://c", "folder")
                .copy(fileName = "A.jpg", dateModified = 30, addedAt = 2)
        addFolder(listOf(a, c, b))
        val byDate = PlaybackOrder.Sorted(SortOption.DATE_MODIFIED_DESC)
        val byName = PlaybackOrder.Sorted(SortOption.NAME_ASC)
        assertEquals("c", wallpapers.getAndDequeueWallpaper("album", ScreenType.HOME, byDate)?.id)
        assertEquals("c", wallpapers.getAndDequeueWallpaper("album", ScreenType.LOCK, byName)?.id)
        wallpapers.getAndDequeueWallpaper("album", ScreenType.LIVE, PlaybackOrder.Album)
        wallpapers.setCurrentWallpaper("album", ScreenType.LIVE, "a")

        val edited = a.copy(dateModified = 40)
        syncFolder(listOf(edited, b.copy(fileName = "Z.jpg"), c))

        assertEquals(edited, wallpapers.getCurrentWallpaperFlow("album", ScreenType.LIVE).first())
        assertEquals("Z.jpg", wallpapers.getWallpaperById("b")?.fileName)
        val newest = albums.folderContents("folder", SortOption.DATE_MODIFIED_DESC).first().wallpapers
        assertEquals(listOf("a", "c", "b"), newest.page().data.map { it.id })
        assertEquals("a", wallpapers.getAndDequeueWallpaper("album", ScreenType.HOME, byDate)?.id)
        assertEquals("a", wallpapers.getAndDequeueWallpaper("album", ScreenType.LOCK, byName)?.id)
        assertEquals("b", wallpapers.getAndDequeueWallpaper("album", ScreenType.HOME, byDate)?.id)
        assertEquals(listOf("c", "b"), db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.LIVE))
    }

    @Test
    fun refreshHandlesTiedRowsLongUrisAndEditsAcrossReadBoundaries() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        db.folderDao().insertFolder(testFolder("folder", "album").toEntity())
        val images =
            List(4096) { index ->
                val suffix = if (index % 128 == 0) "壁紙%20".repeat(80) else "photo"
                val uri = "content://photos/${index.toString().padStart(4, '0')}/$suffix.jpg"
                testWallpaper("image-$index", "album", uri, "folder").copy(addedAt = 0L)
            }
        db.wallpaperDao().insertWallpapers(images.map { it.toEntity() })
        syncFolder(images)
        assertEquals(images.size, db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album").size)
        val hidden = images[2048]
        albums.removeWallpaper(hidden.id)
        val fresh = images.first().copy(uri = "content://photos/0000/a.jpg")
        val changed = listOf(fresh) + images.drop(1)
        syncFolder(changed)
        syncFolder(changed.reversed() + fresh)
        val visible = db.wallpaperDao().getUrisInCollection("album", "folder")
        assertEquals(changed.size - 1, visible.size)
        assertEquals(changed.map { it.uri }.toSet() - hidden.uri, visible.toSet())
        assertEquals(listOf(hidden.uri), db.excludedWallpaperDao().getExcludedUris("folder"))
        assertNotNull(db.wallpaperDao().getWallpaperById(images.last().id))
        assertNull(db.wallpaperDao().getWallpaperById(images.first().id))
    }

    @Test
    fun syncFolderWallpapersRemovesOnlyThatFoldersMissingFilesAndAddsNewOnes() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        addFolder((1..5).map { testWallpaper("image-$it", "album", uri = "content://photo-$it", folderId = "folder") })
        addImages(listOf(testWallpaper("direct", "album", uri = "content://photo-3")))

        val scanned =
            listOf(1, 2, 4, 5, 6).map {
                testWallpaper("image-$it", "album", uri = "content://photo-$it", folderId = "folder")
            }
        syncFolder(scanned)

        assertEquals(
            listOf(1, 2, 4, 5, 6).map { "content://photo-$it" }.toSet(),
            db.wallpaperDao().getUrisInCollection("album", "folder").toSet(),
        )
        assertEquals(listOf("content://photo-3"), db.wallpaperDao().getUrisInCollection("album", null))
    }

    @Test
    fun folderAndAlbumCoversFollowTheFirstRemainingFolderImage() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val images =
            (1..3).map { testWallpaper("image-$it", "album", uri = "content://photo-$it", folderId = "folder") }
        addFolder(images)
        suspend fun covers() =
            db.folderDao().getFolderById("folder")?.coverUri to db.albumDao().getAlbumById("album")?.coverUri
        assertEquals("content://photo-1" to "content://photo-1", covers())

        albums.removeWallpaper("image-1")
        assertEquals("content://photo-2" to "content://photo-2", covers())

        syncFolder(images.drop(2))
        assertEquals("content://photo-3" to "content://photo-3", covers())
    }

    @Test
    fun anEmptyFolderScanRemovesOnlyImagesConfirmedMissing() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        addFolder((1..2).map { testWallpaper("image-$it", "album", uri = "content://photo-$it", folderId = "folder") })
        addImages(listOf(testWallpaper("direct", "album", uri = "content://photo-1")))

        syncFolder(emptyList())
        assertEquals(2, db.wallpaperDao().getUrisInCollection("album", "folder").size)

        missing = { it == "content://photo-1" }
        syncFolder(emptyList())
        assertEquals(listOf("content://photo-2"), db.wallpaperDao().getUrisInCollection("album", "folder"))
        assertEquals("content://photo-2", db.folderDao().getFolderById("folder")?.coverUri)
        assertEquals(listOf("content://photo-1"), db.wallpaperDao().getUrisInCollection("album", null))

        missing = { it == "content://photo-2" }
        syncFolder(emptyList())
        assertTrue(db.wallpaperDao().getUrisInCollection("album", "folder").isEmpty())
        assertNull(db.folderDao().getFolderById("folder")?.coverUri)
    }

    @Test
    fun emptyScanForgetsTheLastExclusionOnlyAfterConfirmedDeletion() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val image = testWallpaper("image", "album", "content://photo", "folder")
        addFolder(listOf(image))
        val removed = albums.removeWallpaper(image.id)!!

        syncFolder(emptyList())
        assertEquals(listOf(removed), folderImages(removed = true))

        missing = { it == image.uri }
        syncFolder(emptyList())
        assertTrue(folderImages(removed = true).isEmpty())

        missing = { false }
        syncFolder(listOf(image))
        assertEquals(image.uri, folderImages().single().uri)
    }

    @Test
    fun refreshChecksDirectImagesOneByOneButNotThoseOfAReadableFolder() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val images =
            (1..3).map { testWallpaper("image-$it", "album", uri = "content://photo-$it", folderId = "folder") }
        addFolder(images)
        addImages((1..2).map { testWallpaper("direct-$it", "album", uri = "content://direct-$it") })
        val checked = mutableListOf<String>()
        missing = {
            checked += it
            it == "content://direct-1"
        }

        albums.pruneMissingEntries("album")
        syncFolder(images.drop(1))
        assertEquals(listOf(testFolder().uri, "content://direct-1", "content://direct-2"), checked.sorted())
        assertEquals(listOf("image-2", "image-3", "direct-2"), db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album"))
    }

    @Test
    fun pruningRemovesAMissingFolderWithItsImages() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        addFolder(listOf(testWallpaper("image", "album", uri = "content://photo", folderId = "folder")))
        missing = { it == testFolder().uri }

        albums.pruneMissingEntries("album")
        assertNull(db.folderDao().getFolderById("folder"))
        assertTrue(db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album").isEmpty())
    }

    @Test
    fun removedFolderImageStaysOutOfRescansUntilRestoredInPlace() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val images =
            (1..3).map { testWallpaper("image-$it", "album", uri = "content://photo-$it", folderId = "folder") }
        addFolder(images)
        wallpapers.setFrame("image-2", WallpaperFrame(0.25f, 0.75f, 2f))
        val removed = albums.removeWallpaper("image-2")!!

        syncFolder(images)
        assertEquals(setOf("image-1", "image-3"), folderImages().map { it.id }.toSet())
        assertEquals(listOf(removed), folderImages(removed = true))

        albums.restoreWallpaper(removed)
        assertEquals(WallpaperFrame(0.25f, 0.75f, 2f), wallpapers.getWallpaperById("image-2")?.frame)
        assertEquals(listOf("image-1", "image-2", "image-3"), db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album"))
        assertTrue(folderImages(removed = true).isEmpty())
    }

    @Test
    fun rescanForgetsRemovedImagesWhoseFilesAreGone() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val images =
            (1..2).map { testWallpaper("image-$it", "album", uri = "content://photo-$it", folderId = "folder") }
        addFolder(images)
        albums.removeWallpaper("image-1")

        syncFolder(images.drop(1))
        assertTrue(folderImages(removed = true).isEmpty())
        syncFolder(images)
        assertEquals(2, db.wallpaperDao().getUrisInCollection("album", "folder").size)
    }

    @Test
    fun undoingADirectImageImportedAgainAddsNoDuplicate() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val image = testWallpaper("image", "album", uri = "content://photo")
        addImages(listOf(image))
        val removed = albums.removeWallpaper("image")!!
        addImages(listOf(image.copy(id = "again")))

        albums.restoreWallpaper(removed)
        assertEquals(listOf("again"), db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album"))
    }

    @Test
    fun cleanupHandlesManyImagesAndDuplicateUrisWithoutTouchingOtherAlbums() = runBlocking {
        val uri = "content://photo"
        db.albumDao().insertAlbum(AlbumEntity("one", "One", uri, modifiedAt = 0L))
        db.albumDao().insertAlbum(AlbumEntity("two", "Two", null, modifiedAt = 0L))
        val image = testWallpaper("first", "one", uri = uri).toEntity()
        db.wallpaperDao().insertWallpapers((1..501).map { image.copy(id = "missing-$it", uri = "$uri-$it") })
        db.wallpaperDao()
            .insertWallpapers(
                listOf(image, image.copy(id = "duplicate"), image.copy(id = "other-album", albumId = "two"))
            )
        missing = { true }

        albums.pruneMissingEntries("one")
        assertEquals(0, db.wallpaperDao().getOrderedWallpaperIdsByAlbum("one").size)
        assertNull(db.albumDao().getAlbumById("one")?.coverUri)
        assertNotNull(db.wallpaperDao().getWallpaperById("other-album"))
    }

    @Test
    fun cancelledCleanupDoesNotLeavePartialDeletions() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", "content://1"))
        db.wallpaperDao()
            .insertWallpapers(listOf("1", "2").map { testWallpaper(it, "album", uri = "content://$it").toEntity() })
        cancelSecondMissingCheck()

        assertTrue(runCatching { albums.pruneMissingEntries("album") }.exceptionOrNull() is CancellationException)
        assertEquals(2, db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album").size)
        assertEquals("content://1", db.albumDao().getAlbumById("album")?.coverUri)
    }

    @Test
    fun deletingAnAlbumTakesItsFoldersImagesQueuesCurrentAndRemovedImagesWithIt() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        addFolder((1..2).map { testWallpaper("image-$it", "album", uri = "content://photo-$it", folderId = "folder") })
        albums.removeWallpaper("image-2")
        wallpapers.getAndDequeueWallpaper("album", ScreenType.HOME, PlaybackOrder.Album)
        wallpapers.setCurrentWallpaper("album", ScreenType.HOME, "image-1")

        albums.deleteAlbum("album")
        assertNull(db.folderDao().getFolderById("folder"))
        assertNull(db.wallpaperDao().getWallpaperById("image-1"))
        assertTrue(db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.HOME).isEmpty())
        assertNull(wallpapers.getCurrentWallpaperFlow("album", ScreenType.HOME).first())
        assertTrue(db.excludedWallpaperDao().getExcludedUris("folder").isEmpty())
    }

    @Test
    fun folderBatchesAreAtomicAndConfinedToTheRequestedAlbum() = runBlocking {
        val ids = List(501) { "folder-$it" }
        db.withTransaction {
            db.albumDao().insertAlbum(AlbumEntity("album", "Album", "content://first"))
            db.albumDao().insertAlbum(AlbumEntity("other", "Other", null))
            db.folderDao().insertFolder(testFolder("untouched", "other").toEntity())
            ids.forEach { db.folderDao().insertFolder(testFolder(it, "album").toEntity()) }
            db.wallpaperDao()
                .insertWallpapers(listOf(testWallpaper("first", "album", "content://first", ids.first()).toEntity()))
        }
        val sql = db.openHelper.writableDatabase
        sql.execSQL(
            """
            CREATE TRIGGER reject_last BEFORE DELETE ON folders WHEN OLD.id = 'folder-500'
            BEGIN SELECT RAISE(ABORT, 'failed final batch'); END
        """
        )
        val selected = ids + "untouched"
        assertTrue(runCatching { albums.removeFoldersFromAlbum("album", selected) }.isFailure)
        assertEquals(ids.size, db.folderDao().getFolderLocations("album").size)
        assertNotNull(db.wallpaperDao().getWallpaperById("first"))
        sql.execSQL("DROP TRIGGER reject_last")
        albums.removeFoldersFromAlbum("album", selected)
        assertTrue(db.folderDao().getFolderLocations("album").isEmpty())
        assertNull(db.wallpaperDao().getWallpaperById("first"))
        assertNull(db.albumDao().getAlbumById("album")?.coverUri)
        assertNotNull(db.folderDao().getFolderById("untouched"))
    }

    @Test
    fun removingAFolderForgetsItsRemovedImagesSoAReaddedFolderShowsThemAgain() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val images =
            (1..2).map { testWallpaper("image-$it", "album", uri = "content://photo-$it", folderId = "folder") }
        addFolder(images)
        albums.removeWallpaper("image-2")

        albums.removeFoldersFromAlbum("album", listOf("folder"))
        assertTrue(db.excludedWallpaperDao().getExcludedUris("folder").isEmpty())
        addFolder(images)
        assertEquals(listOf("image-1", "image-2"), db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album"))
    }

    @Test
    fun aRemovedImageLeavesEveryQueueAndStopsBeingCurrent() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        addImages((1..3).map { testWallpaper("image-$it", "album", uri = "content://photo-$it", displayOrder = it) })
        wallpapers.getAndDequeueWallpaper("album", ScreenType.HOME, PlaybackOrder.Album)
        wallpapers.getAndDequeueWallpaper("album", ScreenType.LOCK, PlaybackOrder.Album)
        wallpapers.setCurrentWallpaper("album", ScreenType.LOCK, "image-2")

        albums.removeWallpapersFromAlbum("album", listOf("image-2"))
        assertEquals(listOf("image-3"), db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.HOME))
        assertEquals(listOf("image-3"), db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.LOCK))
        assertNull(wallpapers.getCurrentWallpaperFlow("album", ScreenType.LOCK).first())
    }

    private suspend fun syncFolder(images: List<Wallpaper>) =
        albums.syncFolderToCompleteScan("folder", images.map { SourceImage(it.uri, it.fileName, it.dateModified) })

    private fun cancelSecondMissingCheck() {
        var checked = 0
        missing = {
            if (++checked == 2) throw CancellationException()
            true
        }
    }

    @Test
    fun aTemporaryCountMismatchDoesNotPoisonSubsequentPageLoads() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val images = List(3) { testWallpaper("image-$it", "album", "content://photo-$it") }
        addImages(images)
        val pages = albums.albumContents("album", SortOption.NAME_ASC).first().wallpapers
        val removed = checkNotNull(albums.removeWallpaper(images.last().id))
        assertTrue(pages.load(1, 2).isEmpty())
        albums.restoreWallpaper(removed)
        assertEquals(images.drop(1).map { it.id }, pages.load(1, 2).map { it.id })
    }

    @Test
    fun sameSizeReplacementInvalidatesCachedPages() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val images =
            List(130) { index ->
                testWallpaper("image-$index", "album", "content://photo-$index").copy(dateModified = index.toLong())
            }
        addImages(images)
        val old = images.last()
        val replacement = old.copy(id = "new", uri = "content://new")
        val observed =
            withTimeout(5000) {
                albums
                    .albumContents("album", SortOption.DATE_MODIFIED_ASC)
                    .map { it.wallpapers.load(128, 2).last().id }
                    .onEach { id ->
                        if (id == old.id)
                            db.withTransaction {
                                db.wallpaperDao().deleteAlbumWallpapers("album", listOf(old.id))
                                db.wallpaperDao().insertWallpapers(listOf(replacement.toEntity()))
                            }
                    }
                    .take(2)
                    .toList()
            }
        assertEquals(listOf(old.id, replacement.id), observed)
    }

    @Test
    fun folderPagesRespectSortOrderAndKeepTiesStableAcrossPageBoundaries() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val images =
            List(175) {
                testWallpaper("image-$it", "album", "content://photo-$it", "folder")
                    .copy(
                        fileName = "Photo-${(it * 31 % 175).toString().padStart(3, '0')}.jpg",
                        addedAt = it / 15L,
                        dateModified = it % 7L,
                    )
            }
        addFolder(images)
        for (sort in SortOption.entries) {
            val expected =
                when (sort) {
                    SortOption.NAME_ASC -> images.sortedBy { it.fileName }
                    SortOption.NAME_DESC -> images.sortedByDescending { it.fileName }
                    SortOption.DATE_ADDED_ASC -> images.sortedBy { it.addedAt }
                    SortOption.DATE_ADDED_DESC -> images.sortedByDescending { it.addedAt }
                    SortOption.DATE_MODIFIED_ASC -> images.sortedBy { it.dateModified }
                    SortOption.DATE_MODIFIED_DESC -> images.sortedByDescending { it.dateModified }
                }
            val source = albums.folderContents("folder", sort).first().wallpapers
            val first = source.page()
            assertEquals(64, first.data.size)
            assertEquals(111, first.itemsAfter)
            val next = source.page(start = checkNotNull(first.nextKey))
            val last = source.page(start = checkNotNull(next.nextKey))
            assertEquals(sort.name, expected.map { it.id }, (first.data + next.data + last.data).map { it.id })
        }
    }

    private suspend fun folderImages(removed: Boolean = false) =
        albums.folderContents("folder", SortOption.DATE_ADDED_DESC).first().let {
            (if (removed) it.removed else it.wallpapers).page().data
        }

    private suspend fun addImages(images: List<Wallpaper>) = albums.addWallpapersToAlbum("album", images) { _, _ -> }

    private suspend fun addFolder(images: List<Wallpaper>) =
        albums.addFolderToAlbum(testFolder("folder", "album").copy(wallpapers = images)) { _, _ -> }
}
