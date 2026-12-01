package com.anthonyla.paperize.data.repository

import android.content.Context
import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.constants.Constants
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.data.database.entities.AlbumEntity
import com.anthonyla.paperize.data.mapper.toEntity
import com.anthonyla.paperize.data.source.AndroidDocumentSource
import com.anthonyla.paperize.domain.model.AlbumSummary
import com.anthonyla.paperize.domain.model.PreparedWallpaper
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.source.DocumentSource
import com.anthonyla.paperize.domain.source.WallpaperRenderer
import com.anthonyla.paperize.domain.usecase.ChangeWallpaperUseCase
import com.anthonyla.paperize.testFolder
import com.anthonyla.paperize.testWallpaper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
    private val documents = object : DocumentSource by AndroidDocumentSource(context) {
        override suspend fun isMissing(uri: String, isTree: Boolean) = missing(uri)
    }
    private val albums = AlbumRepositoryImpl(documents, db)
    private val change = ChangeWallpaperUseCase(wallpapers, object : WallpaperRenderer {
        override suspend fun render(wallpaper: Wallpaper, screen: ScreenType, settings: ScheduleSettings) = null
    })

    @After fun close() = db.close()

    @Test fun cancellingAChunkedFolderImportRollsBackAllRows() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val folder = testFolder("folder", "album").copy(
            wallpapers = (0..599).map { testWallpaper("image-$it", "album", uri = "content://image-$it", folderId = "folder") }
        )
        val failure = runCatching {
            albums.addFolderToAlbum("album", folder) { saved, _ ->
                if (saved >= 500) throw CancellationException("User cancelled")
            }
        }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertEquals(0, db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album").size)
        assertNull(db.folderDao().getFolderWithWallpapersFlow("folder").first())
        assertNull(db.albumDao().getAlbumById("album")?.coverUri)
    }

    @Test fun albumSummariesListMostRecentlyModifiedFirstWithTheirImageCounts() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("old", "Old", null, modifiedAt = 1))
        db.albumDao().insertAlbum(AlbumEntity("new", "New", null, modifiedAt = 2))
        db.wallpaperDao().insertWallpapers((1..2).map { testWallpaper("$it", "old", uri = "content://$it").toEntity() })

        assertEquals(
            listOf(AlbumSummary("new", "New", null, 0), AlbumSummary("old", "Old", null, 2)),
            albums.getAlbumSummariesFlow().first()
        )
    }

    @Test fun removingNothingLeavesTheModifiedTimeAlone() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("old", "Old", null, modifiedAt = 1))

        albums.removeWallpapersFromAlbum("old", listOf("gone"))
        albums.removeFolderFromAlbum("old", "gone")

        assertEquals(1L, db.albumDao().getAlbumById("old")?.modifiedAt)
    }

    @Test fun refreshingAFolderUpdatesCoverAndRotationQueueTogether() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val first = testWallpaper("first", "album", uri = "content://first")
        db.wallpaperDao().insertWallpapers(listOf(first.toEntity()))
        db.wallpaperQueueDao().rebuildQueue("album", ScreenType.HOME, listOf("first"))
        db.folderDao().insertFolder(testFolder("folder", "album").toEntity())
        val second = first.copy(id = "second", uri = "content://second", folderId = "folder")

        albums.syncFolderWallpapers("folder", listOf(second))
        assertTrue(db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.HOME).isEmpty())
        assertEquals(2, db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album").size)
        assertEquals("content://second", db.folderDao().getFolderById("folder")?.coverUri)
    }

    @Test fun removingCoverUsesOnlyWallpapersFromThatAlbum() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("one", "One", "content://shared"))
        db.albumDao().insertAlbum(AlbumEntity("two", "Two", "content://shared"))
        val cover = testWallpaper("cover", "one", uri = "content://shared")
        val replacement = cover.copy(id = "replacement", uri = "content://replacement", displayOrder = 1)
        db.wallpaperDao().insertWallpapers(listOf(cover, replacement, cover.copy(id = "other", albumId = "two")).map { it.toEntity() })

        albums.removeWallpapersFromAlbum("one", listOf("cover", "other"))
        assertEquals("content://replacement", db.albumDao().getAlbumById("one")?.coverUri)
        assertEquals("content://shared", db.albumDao().getAlbumById("two")?.coverUri)
        assertNotNull(db.wallpaperDao().getWallpaperById("other"))
    }

    @Test fun coverRefreshUsesDisplayOrderAndClearsEmptyFolders() = runBlocking {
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

    @Test fun concurrentImportsDeduplicateInsideTheTransaction() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val image = testWallpaper("one", "album", uri = "content://same")
        val first = async(Dispatchers.IO) { addImages(listOf(image)) }
        val second = async(Dispatchers.IO) { addImages(listOf(image.copy(id = "two"), image.copy(id = "again"))) }
        assertEquals(1, first.await() + second.await())
        assertEquals(1, db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album").size)
    }

    @Test fun refreshAddsAFolderCopyOfADirectImageButNothingToARemovedFolder() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val image = testWallpaper("direct", "album", uri = "content://same")
        addImages(listOf(image))
        db.folderDao().insertFolder(testFolder("folder", "album").toEntity())

        albums.syncFolderWallpapers("folder", listOf(image.copy(id = "copy", folderId = "folder")))
        assertEquals(listOf("direct", "copy"), db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album"))

        db.folderDao().deleteAlbumFolder("album", "folder")
        albums.syncFolderWallpapers("folder", listOf(image.copy(id = "stale", folderId = "folder")))
        assertEquals(listOf("direct"), db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album"))
    }

    @Test fun continuingFromAPickedWallpaperFollowsAlbumOrderAndWraps() = runBlocking {
        insertOrderedWallpapers(5)
        suspend fun next() = dequeue(shuffle = false).id

        change.completeSpecific("album", ScreenType.HOME, "3", shuffle = false, startSequenceHere = true)
        assertEquals("3", wallpapers.getCurrentWallpaperFlow("album", ScreenType.HOME).first()?.id)
        assertEquals(listOf("4", "5", "1"), List(3) { next() })

        change.completeSpecific("album", ScreenType.HOME, "5", shuffle = false, startSequenceHere = true)
        assertEquals("1", next())
    }

    @Test fun restoredQueueItemsAreDequeuedNextInTheirOriginalOrder() = runBlocking {
        val count = Constants.MAX_WALLPAPER_LOAD_RETRIES + 2
        insertOrderedWallpapers(count)
        suspend fun next() = dequeue(shuffle = false).id

        assertEquals("1", next())
        change.restore(prepared(testWallpaper("1", "album"), shuffle = false))
        assertEquals("1", next())

        assertNull(change.dequeueReadable("album", ScreenType.HOME, shuffle = false) { null })
        assertEquals((2..count).map { "$it" }, db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.HOME))
    }

    @Test fun completingKeepsTheAppliedWallpaperOutOfQueuesItRebuilds() = runBlocking {
        insertOrderedWallpapers(3)
        suspend fun queue(screen: ScreenType) = db.wallpaperQueueDao().getQueuedWallpaperIds("album", screen)
        suspend fun applyHome(vararg screens: ScreenType): String {
            val applied = prepared(dequeue(shuffle = false), shuffle = false)
            screens.forEach { change.complete(applied, it) }
            return applied.wallpaper.id
        }

        assertEquals("1", applyHome(ScreenType.HOME, ScreenType.LOCK))
        assertEquals("1", wallpapers.getCurrentWallpaperFlow("album", ScreenType.LOCK).first()?.id)
        assertEquals(listOf("2", "3"), queue(ScreenType.LOCK))

        applyHome(ScreenType.HOME)
        assertEquals("3", applyHome(ScreenType.HOME))
        assertEquals(listOf("1", "2"), queue(ScreenType.HOME))
    }

    @Test fun shuffledBothScreenChangesNeverQueueTheJustAppliedWallpaper() = runBlocking {
        insertOrderedWallpapers(8)
        val all = (1..8).map { "$it" }.toSet()
        suspend fun queue(screen: ScreenType) = db.wallpaperQueueDao().getQueuedWallpaperIds("album", screen)

        repeat(12) {
            val applied = prepared(dequeue(shuffle = true), shuffle = true)
            change.complete(applied, ScreenType.HOME)
            change.complete(applied, ScreenType.LOCK)
            val home = queue(ScreenType.HOME)
            assertFalse(applied.wallpaper.id in home)
            assertFalse(applied.wallpaper.id in queue(ScreenType.LOCK))
            // Both queues are built on the first change, and HOME again when it runs out on the 8th.
            if (it == 0 || it == 7) assertEquals(all - applied.wallpaper.id, home.toSet())
        }
    }

    @Test fun concurrentQueueCreationKeepsBothScreensInSyncAndDoesNotRefillConsumedItems() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        addImages((1..8).map {
            testWallpaper("image-$it", "album", uri = "content://image-$it")
        })
        val home = async(Dispatchers.IO) { wallpapers.ensureWallpaperQueue("album", ScreenType.HOME, true) }
        val lock = async(Dispatchers.IO) { wallpapers.ensureWallpaperQueue("album", ScreenType.LOCK, true) }
        home.await(); lock.await()
        val expected = db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.HOME)
        assertEquals(8, expected.toSet().size)
        assertEquals(expected, db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.LOCK))
        wallpapers.getAndDequeueWallpaper("album", ScreenType.HOME, true)
        wallpapers.ensureWallpaperQueue("album", ScreenType.HOME, true)
        assertEquals(expected.drop(1), db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.HOME))
    }

    @Test fun dequeuingRefillsAClearedQueueAndFindsNothingOnlyInAnEmptyAlbum() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        assertNull(wallpapers.getAndDequeueWallpaper("album", ScreenType.HOME, false))
        addImages(listOf(testWallpaper("image", "album")))

        wallpapers.clearAllQueues()
        assertEquals("image", wallpapers.getAndDequeueWallpaper("album", ScreenType.HOME, false)?.id)
    }

    @Test fun syncFolderWallpapersRemovesOnlyThatFoldersMissingFilesAndAddsNewOnes() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        addFolder((1..5).map { testWallpaper("image-$it", "album", uri = "content://photo-$it", folderId = "folder") })
        addImages(listOf(testWallpaper("direct", "album", uri = "content://photo-3")))

        val scanned = listOf(1, 2, 4, 5, 6).map { testWallpaper("image-$it", "album", uri = "content://photo-$it", folderId = "folder") }
        albums.syncFolderWallpapers("folder", scanned)

        assertEquals(
            listOf(1, 2, 4, 5, 6).map { "content://photo-$it" }.toSet(),
            db.wallpaperDao().getUrisInCollection("album", "folder").toSet()
        )
        assertEquals(listOf("content://photo-3"), db.wallpaperDao().getUrisInCollection("album", null))
    }

    @Test fun folderAndAlbumCoversFollowTheFirstRemainingFolderImage() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val images = (1..3).map { testWallpaper("image-$it", "album", uri = "content://photo-$it", folderId = "folder") }
        addFolder(images)
        suspend fun covers() = db.folderDao().getFolderById("folder")?.coverUri to db.albumDao().getAlbumById("album")?.coverUri
        assertEquals("content://photo-1" to "content://photo-1", covers())

        albums.removeWallpaper("image-1")
        assertEquals("content://photo-2" to "content://photo-2", covers())

        albums.syncFolderWallpapers("folder", images.drop(2))
        assertEquals("content://photo-3" to "content://photo-3", covers())
    }

    @Test fun anEmptyFolderScanRemovesOnlyImagesConfirmedMissing() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        addFolder((1..2).map { testWallpaper("image-$it", "album", uri = "content://photo-$it", folderId = "folder") })
        addImages(listOf(testWallpaper("direct", "album", uri = "content://photo-1")))

        albums.syncFolderWallpapers("folder", emptyList())
        assertEquals(2, db.wallpaperDao().getUrisInCollection("album", "folder").size)

        missing = { it == "content://photo-1" }
        albums.syncFolderWallpapers("folder", emptyList())
        assertEquals(listOf("content://photo-2"), db.wallpaperDao().getUrisInCollection("album", "folder"))
        assertEquals("content://photo-2", db.folderDao().getFolderById("folder")?.coverUri)
        assertEquals(listOf("content://photo-1"), db.wallpaperDao().getUrisInCollection("album", null))

        missing = { it == "content://photo-2" }
        albums.syncFolderWallpapers("folder", emptyList())
        assertTrue(db.wallpaperDao().getUrisInCollection("album", "folder").isEmpty())
        assertNull(db.folderDao().getFolderById("folder")?.coverUri)
    }

    @Test fun cancellingAnEmptyFolderCheckRemovesNothing() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        addFolder((1..2).map { testWallpaper("image-$it", "album", uri = "content://photo-$it", folderId = "folder") })
        cancelSecondMissingCheck()

        assertTrue(runCatching { albums.syncFolderWallpapers("folder", emptyList()) }.exceptionOrNull() is CancellationException)
        assertEquals(2, db.wallpaperDao().getUrisInCollection("album", "folder").size)
    }

    @Test fun refreshChecksDirectImagesOneByOneButNotThoseOfAReadableFolder() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val images = (1..3).map { testWallpaper("image-$it", "album", uri = "content://photo-$it", folderId = "folder") }
        addFolder(images)
        addImages((1..2).map { testWallpaper("direct-$it", "album", uri = "content://direct-$it") })
        val checked = mutableListOf<String>()
        missing = {
            checked += it
            it == "content://direct-1"
        }

        albums.pruneMissingEntries("album")
        albums.syncFolderWallpapers("folder", images.drop(1))
        assertEquals(listOf(testFolder().uri, "content://direct-1", "content://direct-2"), checked.sorted())
        assertEquals(listOf("image-2", "image-3", "direct-2"), db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album"))
    }

    @Test fun pruningRemovesAMissingFolderWithItsImages() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        addFolder(listOf(testWallpaper("image", "album", uri = "content://photo", folderId = "folder")))
        missing = { it == testFolder().uri }

        albums.pruneMissingEntries("album")
        assertNull(db.folderDao().getFolderById("folder"))
        assertTrue(db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album").isEmpty())
    }

    @Test fun removedFolderImageStaysOutOfRescansUntilRestoredInPlace() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val images = (1..3).map { testWallpaper("image-$it", "album", uri = "content://photo-$it", folderId = "folder") }
        addFolder(images)
        val removed = albums.removeWallpaper("image-2")!!

        albums.syncFolderWallpapers("folder", images)
        val folder = albums.getFolderByIdFlow("folder").first()!!
        assertEquals(setOf("image-1", "image-3"), folder.wallpapers.map { it.id }.toSet())
        assertEquals(listOf(removed), folder.removedWallpapers)

        albums.restoreWallpaper(removed)
        assertEquals(listOf("image-1", "image-2", "image-3"), db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album"))
        assertTrue(albums.getFolderByIdFlow("folder").first()!!.removedWallpapers.isEmpty())
    }

    @Test fun rescanForgetsRemovedImagesWhoseFilesAreGone() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val images = (1..2).map { testWallpaper("image-$it", "album", uri = "content://photo-$it", folderId = "folder") }
        addFolder(images)
        albums.removeWallpaper("image-1")

        albums.syncFolderWallpapers("folder", images.drop(1))
        assertTrue(albums.getFolderByIdFlow("folder").first()!!.removedWallpapers.isEmpty())
        // The file coming back later is a new image, not a removed one.
        albums.syncFolderWallpapers("folder", images)
        assertEquals(2, db.wallpaperDao().getUrisInCollection("album", "folder").size)
    }

    @Test fun undoingADirectImageImportedAgainAddsNoDuplicate() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        val image = testWallpaper("image", "album", uri = "content://photo")
        addImages(listOf(image))
        val removed = albums.removeWallpaper("image")!!
        addImages(listOf(image.copy(id = "again")))

        albums.restoreWallpaper(removed)
        assertEquals(listOf("again"), db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album"))
    }

    @Test fun cleanupHandlesManyImagesAndDuplicateUrisWithoutTouchingOtherAlbums() = runBlocking {
        val uri = "content://photo"
        db.albumDao().insertAlbum(AlbumEntity("one", "One", uri, modifiedAt = 0L))
        db.albumDao().insertAlbum(AlbumEntity("two", "Two", null, modifiedAt = 0L))
        val image = testWallpaper("first", "one", uri = uri).toEntity()
        db.wallpaperDao().insertWallpapers((1..501).map { image.copy(id = "missing-$it", uri = "$uri-$it") })
        db.wallpaperDao().insertWallpapers(listOf(image, image.copy(id = "duplicate"), image.copy(id = "other-album", albumId = "two")))
        missing = { true }

        albums.pruneMissingEntries("one")
        assertEquals(0, db.wallpaperDao().getOrderedWallpaperIdsByAlbum("one").size)
        assertNull(db.albumDao().getAlbumById("one")?.coverUri)
        assertNotNull(db.wallpaperDao().getWallpaperById("other-album"))
    }

    @Test fun cancelledCleanupDoesNotLeavePartialDeletions() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", "content://1"))
        db.wallpaperDao().insertWallpapers(listOf("1", "2").map { testWallpaper(it, "album", uri = "content://$it").toEntity() })
        cancelSecondMissingCheck()

        assertTrue(runCatching { albums.pruneMissingEntries("album") }.exceptionOrNull() is CancellationException)
        assertEquals(2, db.wallpaperDao().getOrderedWallpaperIdsByAlbum("album").size)
        assertEquals("content://1", db.albumDao().getAlbumById("album")?.coverUri)
    }

    private fun cancelSecondMissingCheck() {
        var checked = 0
        missing = {
            if (++checked == 2) throw CancellationException()
            true
        }
    }

    private suspend fun addImages(images: List<Wallpaper>) = albums.addWallpapersToAlbum("album", images) { _, _ -> }

    private suspend fun addFolder(images: List<Wallpaper>) =
        albums.addFolderToAlbum("album", testFolder("folder", "album").copy(wallpapers = images)) { _, _ -> }

    private suspend fun insertOrderedWallpapers(count: Int) {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        db.wallpaperDao().insertWallpapers((1..count).map {
            testWallpaper("$it", "album", uri = "content://$it", displayOrder = it).toEntity()
        })
    }

    private suspend fun dequeue(shuffle: Boolean) =
        checkNotNull(change.dequeueReadable("album", ScreenType.HOME, shuffle) { it })

    private fun prepared(wallpaper: Wallpaper, shuffle: Boolean) =
        PreparedWallpaper(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888), wallpaper, ScreenType.HOME, shuffle)
}
