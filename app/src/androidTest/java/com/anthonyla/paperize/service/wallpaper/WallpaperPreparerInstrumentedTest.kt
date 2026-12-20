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

    @Test fun continuingFromAPickedWallpaperFollowsAlbumOrderAndWraps() = runBlocking {
        insertOrderedWallpapers(5)
        suspend fun next() = dequeue(shuffle = false).id

        preparer.completeSpecific("album", StaticScreen.HOME, "3", PlaybackOrder.Album, startSequenceHere = true)
        assertEquals("3", wallpapers.getCurrentWallpaperFlow("album", ScreenType.HOME).first()?.id)
        assertEquals(listOf("4", "5", "1"), List(3) { next() })

        preparer.completeSpecific("album", StaticScreen.HOME, "5", PlaybackOrder.Album, startSequenceHere = true)
        assertEquals("1", next())
    }

    @Test fun manualPickPreservesAnUnconsumedSortedStartingPoint() = runBlocking {
        insertOrderedWallpapers(5)
        val order = PlaybackOrder.Sorted(SortOption.NAME_ASC)
        preparer.completeSpecific("album", StaticScreen.HOME, "2", order, startSequenceHere = true)
        preparer.completeSpecific("album", StaticScreen.HOME, "4", order)
        assertEquals("4", preparer.current("album", ScreenType.HOME)?.id)
        val next = List(3) { wallpapers.getAndDequeueWallpaper("album", ScreenType.HOME, order)?.id }
        assertEquals(listOf("3", "5", "1"), next)
    }

    @Test fun restoredQueueItemsAreDequeuedNextInTheirOriginalOrder() = runBlocking {
        val count = MAX_WALLPAPER_LOAD_RETRIES + 2
        insertOrderedWallpapers(count)
        suspend fun next() = dequeue(shuffle = false).id

        assertEquals("1", next())
        preparer.restore(prepared(testWallpaper("1", "album"), shuffle = false))
        assertEquals("1", next())

        assertNull(preparer.dequeueReadable("album", ScreenType.HOME, PlaybackOrder.Album) { null })
        assertEquals((2..count).map { "$it" }, db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.HOME))
    }

    @Test fun orderedChangesSyncTheOtherScreenAndRepeatTheEntireAlbum() = runBlocking {
        insertOrderedWallpapers(3)
        suspend fun queue(screen: ScreenType) = db.wallpaperQueueDao().getQueuedWallpaperIds("album", screen)
        suspend fun applyHome(vararg screens: StaticScreen): String {
            val applied = prepared(dequeue(shuffle = false), shuffle = false)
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

    @Test fun independentRotationContinuesAfterTheLastSynchronizedImageWithoutBuildingTwoSortedQueues() = runBlocking {
        insertOrderedWallpapers(5)
        val order = PlaybackOrder.Sorted(SortOption.NAME_ASC)
        for (screen in StaticScreen.entries) {
            preparer.completeSpecific("album", screen, "2", PlaybackOrder.Album, startSequenceHere = true)
        }
        val next = checkNotNull(wallpapers.getAndDequeueWallpaper("album", ScreenType.HOME, order))
        assertEquals("3", next.id)
        val applied = prepared(next, shuffle = false).copy(order = order)
        StaticScreen.entries.forEach { preparer.complete(applied, it) }
        assertEquals(emptyList<String>(), db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.LOCK))
        for (screen in StaticScreen.entries) {
            assertEquals("4", wallpapers.getAndDequeueWallpaper("album", screen.screenType, order)?.id)
        }
    }

    @Test fun shuffledBothScreenChangesNeverQueueTheJustAppliedWallpaper() = runBlocking {
        insertOrderedWallpapers(8)
        val all = (1..8).map { "$it" }.toSet()
        suspend fun queue(screen: ScreenType) = db.wallpaperQueueDao().getQueuedWallpaperIds("album", screen)

        repeat(12) {
            val applied = prepared(dequeue(shuffle = true), shuffle = true)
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
        db.wallpaperDao().insertWallpapers((1..count).map {
            testWallpaper("$it", "album", uri = "content://$it", displayOrder = it).toEntity()
        })
    }

    private suspend fun dequeue(shuffle: Boolean) =
        checkNotNull(preparer.dequeueReadable("album", ScreenType.HOME, if (shuffle) PlaybackOrder.Shuffle else PlaybackOrder.Album) { it })

    private fun prepared(wallpaper: Wallpaper, shuffle: Boolean) =
        PreparedWallpaper(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888), wallpaper, StaticScreen.HOME, if (shuffle) PlaybackOrder.Shuffle else PlaybackOrder.Album)
}
