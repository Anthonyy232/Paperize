package com.anthonyla.paperize.service.wallpaper

import android.content.Context
import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.StaticScreen
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.data.database.entities.AlbumEntity
import com.anthonyla.paperize.data.mapper.toEntity
import com.anthonyla.paperize.data.repository.WallpaperRepositoryImpl
import com.anthonyla.paperize.domain.model.PlaybackOrder
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.SortOption
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.testWallpaper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WallpaperPreparerInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, PaperizeDatabase::class.java).build()
    private val wallpapers = WallpaperRepositoryImpl(db)
    private val preparer = WallpaperPreparer(wallpapers, WallpaperRenderer(context))

    @After fun close() = db.close()

    @Test
    fun continuingFromAPickedWallpaperFollowsAlbumOrderAndWraps() = runBlocking {
        insertOrderedWallpapers(5)
        suspend fun next() = dequeue().wallpaper.id

        preparer.completeSpecific("album", StaticScreen.HOME, "3", PlaybackOrder.Album, startSequenceHere = true)
        assertEquals("3", wallpapers.getCurrentWallpaperFlow("album", ScreenType.HOME).first()?.id)
        assertEquals(listOf("4", "5", "1"), List(3) { next() })

        preparer.completeSpecific("album", StaticScreen.HOME, "5", PlaybackOrder.Album, startSequenceHere = true)
        assertEquals("1", next())
    }

    @Test
    fun displayedPickIsIndependentOfAlbumHistoryAndDoesNotRevertAfterDeletion() = runBlocking {
        insertOrderedWallpapers(2)
        db.albumDao().insertAlbum(AlbumEntity("other", "Other", null))
        db.wallpaperDao().insertWallpapers(listOf(testWallpaper("picked", "other").toEntity()))
        wallpapers.setCurrentWallpaper("album", ScreenType.HOME, "1")
        wallpapers.setCurrentWallpaper("album", ScreenType.LOCK, "2")
        preparer.completeSpecific("other", StaticScreen.HOME, "picked", PlaybackOrder.Album)

        assertEquals("picked", wallpapers.displayedWallpaper(StaticScreen.HOME).first()?.id)
        assertEquals("2", wallpapers.displayedWallpaper(StaticScreen.LOCK).first()?.id)
        db.wallpaperDao().deleteAlbumWallpapers("other", listOf("picked"))
        assertNull(wallpapers.displayedWallpaper(StaticScreen.HOME).first())
        assertEquals("2", dequeue().wallpaper.id)
    }

    @Test
    fun continuingFromLockAdvancesSynchronizedRotationWithoutChangingHomeImage() = runBlocking {
        insertOrderedWallpapers(5)
        for (order in listOf(PlaybackOrder.Album, PlaybackOrder.Sorted(SortOption.NAME_ASC))) {
            preparer.completeSpecific("album", StaticScreen.HOME, "1", order, startSequenceHere = true)
            preparer.completeSpecific(
                "album",
                StaticScreen.LOCK,
                "4",
                order,
                startSequenceHere = true,
                advanceHome = true,
            )
            assertEquals("1", wallpapers.displayedWallpaper(StaticScreen.HOME).first()?.id)
            assertEquals("4", wallpapers.displayedWallpaper(StaticScreen.LOCK).first()?.id)
            assertEquals(listOf("5", "1"), List(2) { dequeue(order).wallpaper.id })
        }
    }

    @Test
    fun manualPickPreservesAnUnconsumedSortedStartingPoint() = runBlocking {
        insertOrderedWallpapers(5)
        val order = PlaybackOrder.Sorted(SortOption.NAME_ASC)
        preparer.completeSpecific("album", StaticScreen.HOME, "2", order, startSequenceHere = true)
        preparer.completeSpecific("album", StaticScreen.HOME, "4", order)
        assertEquals("4", preparer.current("album", ScreenType.HOME)?.id)
        val next = List(3) { wallpapers.getAndDequeueWallpaper("album", ScreenType.HOME, order)?.id }
        assertEquals(listOf("3", "5", "1"), next)
    }

    @Test
    fun rejectedWallpaperIsRetriedBeforeTheRemainingQueue() = runBlocking {
        insertOrderedWallpapers(3)
        preparer.restore(dequeue())
        assertEquals(listOf("1", "2", "3"), List(3) { dequeue().wallpaper.id })
    }

    @Test
    fun exhaustedBatchAdvancesToTheReadableTailAndRetriesRepairedFilesOnWrap() = runBlocking {
        insertOrderedWallpapers(11)
        val attempts = mutableListOf<String>()
        val readable = mutableSetOf("11")
        suspend fun next() =
            preparer.dequeueReadable("album", ScreenType.HOME, PlaybackOrder.Album) {
                attempts += it.id
                it.id.takeIf(readable::contains)
            }

        assertNull(next())
        assertEquals((1..10).map { it.toString() }, attempts)
        assertEquals("11", next())
        readable += "1"
        assertEquals("1", next())
    }

    @Test
    fun orderedChangesSyncTheOtherScreenAndRepeatTheEntireAlbum() = runBlocking {
        insertOrderedWallpapers(3)
        suspend fun queue(screen: ScreenType) = db.wallpaperQueueDao().getQueuedWallpaperIds("album", screen)
        suspend fun applyHome(vararg screens: StaticScreen): String {
            val applied = dequeue()
            screens.forEach { preparer.complete(applied, it) }
            return applied.wallpaper.id
        }

        assertEquals("1", applyHome(StaticScreen.HOME, StaticScreen.LOCK))
        assertEquals("1", wallpapers.getCurrentWallpaperFlow("album", ScreenType.LOCK).first()?.id)
        assertEquals(listOf("2", "3"), queue(ScreenType.LOCK))

        applyHome(StaticScreen.HOME)
        assertEquals("3", applyHome(StaticScreen.HOME))
        assertEquals(listOf("1", "2", "3"), List(3) { applyHome(StaticScreen.HOME) })
    }

    @Test
    fun independentRotationContinuesAfterTheLastSynchronizedImageWithoutBuildingTwoSortedQueues() = runBlocking {
        insertOrderedWallpapers(5)
        val order = PlaybackOrder.Sorted(SortOption.NAME_ASC)
        for (screen in StaticScreen.entries) {
            preparer.completeSpecific("album", screen, "2", PlaybackOrder.Album, startSequenceHere = true)
        }
        val next = checkNotNull(wallpapers.getAndDequeueWallpaper("album", ScreenType.HOME, order))
        assertEquals("3", next.id)
        val applied = prepared(next, order)
        StaticScreen.entries.forEach { preparer.complete(applied, it) }
        assertEquals(emptyList<String>(), db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.LOCK))
        for (screen in StaticScreen.entries) {
            assertEquals("4", wallpapers.getAndDequeueWallpaper("album", screen.screenType, order)?.id)
        }
    }

    @Test
    fun soloShuffleRefillsOnlyHomeWithEveryOtherImage() = runBlocking {
        insertOrderedWallpapers(4)
        val order =
            ScheduleSettings(shuffleEnabled = true, homeEnabled = true, homeAlbumId = "album")
                .staticPlaybackOrder("album")
        val all = listOf("1", "2", "3", "4")
        suspend fun change(): String {
            val applied = dequeue(order)
            preparer.complete(applied, StaticScreen.HOME)
            assertEquals(emptyList<String>(), db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.LOCK))
            return applied.wallpaper.id
        }

        val first = List(4) { change() }
        assertEquals(all, first.sorted())
        assertEquals(all - first.last(), List(3) { change() }.sorted())
    }

    @Test
    fun shuffledBothScreenChangesNeverQueueTheJustAppliedWallpaper() = runBlocking {
        insertOrderedWallpapers(8)
        val all = (1..8).map { "$it" }.toSet()
        suspend fun queue(screen: ScreenType) = db.wallpaperQueueDao().getQueuedWallpaperIds("album", screen)

        repeat(12) {
            val applied = dequeue(PlaybackOrder.Shuffle)
            preparer.complete(applied, StaticScreen.HOME)
            preparer.complete(applied, StaticScreen.LOCK)
            val home = queue(ScreenType.HOME)
            assertFalse(applied.wallpaper.id in home)
            assertFalse(applied.wallpaper.id in queue(ScreenType.LOCK))
            if (it == 0 || it == 7) assertEquals(all - applied.wallpaper.id, home.toSet())
        }
    }

    private suspend fun insertOrderedWallpapers(count: Int) {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        db.wallpaperDao()
            .insertWallpapers(
                (1..count).map {
                    testWallpaper("$it", "album", uri = "content://$it", displayOrder = it).toEntity()
                }
            )
    }

    private suspend fun dequeue(order: PlaybackOrder = PlaybackOrder.Album) =
        checkNotNull(preparer.dequeueReadable("album", ScreenType.HOME, order) { prepared(it, order) })

    private fun prepared(wallpaper: Wallpaper, order: PlaybackOrder) =
        PreparedWallpaper(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888), wallpaper, StaticScreen.HOME, order)
}
