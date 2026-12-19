package com.anthonyla.paperize.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.ScreenType.HOME
import com.anthonyla.paperize.core.ScreenType.LIVE
import com.anthonyla.paperize.core.ScreenType.LOCK
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.data.database.dao.NEXT_QUEUED_WALLPAPER
import com.anthonyla.paperize.data.database.entities.AlbumEntity
import com.anthonyla.paperize.data.mapper.toEntity
import com.anthonyla.paperize.testWallpaper
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

class WallpaperQueueInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val name = "queue-${UUID.randomUUID()}"
    private var db = openDatabase()
    private var repository = WallpaperRepositoryImpl(db)
    private val ids = (0..8).map { "image-$it" }

    private fun openDatabase() = Room.databaseBuilder(context, PaperizeDatabase::class.java, name).build()

    @Before fun setUp() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        db.wallpaperDao().insertWallpapers(ids.mapIndexed { index, id ->
            testWallpaper(id, "album", "content://$id", displayOrder = index / 2).toEntity()
        }.reversed())
    }

    @After fun close() {
        db.close()
        context.deleteDatabase(name)
    }

    private suspend fun pending(screen: ScreenType) = db.wallpaperQueueDao().getQueuedWallpaperIds("album", screen)
    private suspend fun next(screen: ScreenType, shuffle: Boolean = false) =
        checkNotNull(repository.getAndDequeueWallpaper("album", screen, shuffle)).id

    private fun itemCount() = db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM wallpaper_queue").use {
        it.moveToFirst()
        it.getInt(0)
    }

    @Test fun readingTheNextSharedItemDoesNotSortTheRemainingQueue() {
        db.openHelper.readableDatabase.query(
            "EXPLAIN QUERY PLAN $NEXT_QUEUED_WALLPAPER", arrayOf("album", HOME.name)
        ).use { plan ->
            val detail = plan.getColumnIndexOrThrow("detail")
            while (plan.moveToNext()) {
                val step = plan.getString(detail)
                assertFalse(step, step.contains("TEMP B-TREE FOR ORDER BY"))
            }
        }
    }

    @Test fun orderedProgressSurvivesReopenAndDeletionOfTheLastAndNextImages() = runBlocking {
        assertEquals(ids.take(3), List(3) { next(HOME) })
        repository.startSequenceAfter("album", LOCK, ids[5])
        assertEquals(0, itemCount())
        db.close()
        db = openDatabase()
        repository = WallpaperRepositoryImpl(db)
        db.wallpaperDao().deleteAlbumWallpapers("album", listOf(ids[2], ids[3]))
        assertEquals(ids[4], next(HOME))
        assertEquals(ids[6], next(LOCK))
        assertEquals(ids[0], next(LIVE))
        assertEquals(0, itemCount())
        repository.clearAllQueues()
        assertEquals(ids[0], next(LOCK))
    }

    @Test fun removingOutOfOrderAndRestoringAcrossWrapNeverIntroducesDuplicates() = runBlocking {
        repository.removeWallpaperFromQueue("album", HOME, ids[1], false)
        assertEquals(0, itemCount())
        assertEquals(ids - ids[1], pending(HOME))
        assertEquals(ids[0], next(HOME))
        repository.removeWallpaperFromQueue("album", HOME, ids[3], false)
        assertEquals(ids.drop(2) - ids[3], pending(HOME))
        repository.startSequenceAfter("album", HOME, ids[7])
        assertEquals(ids[8], next(HOME))
        assertEquals(ids[0], next(HOME))
        repository.restoreWallpaperToQueueFront("album", HOME, ids[0])
        repository.restoreWallpaperToQueueFront("album", HOME, ids[8])
        assertEquals(2, itemCount())
        assertEquals(listOf(ids[8]) + ids.take(8), pending(HOME))
        assertEquals(ids[8], next(HOME))
        assertEquals(ids.take(8), List(8) { next(HOME) })
        assertEquals(ids.first(), next(HOME))
    }

    @Test fun orderedEditsMatchAListThroughRandomPicksRestoresAndReopens() = runBlocking {
        val random = Random(42)
        val expected = mutableListOf<String>()
        repeat(240) { step ->
            val id = ids.random(random)
            when (random.nextInt(10)) {
                0 -> {
                    repository.startSequenceAfter("album", HOME, id)
                    expected.clear()
                    expected.addAll(ids.drop(ids.indexOf(id) + 1))
                }
                1, 2 -> {
                    repository.restoreWallpaperToQueueFront("album", HOME, id)
                    expected.remove(id)
                    expected.add(0, id)
                }
                3, 4, 5 -> {
                    repository.removeWallpaperFromQueue("album", HOME, id, false)
                    if (expected.isEmpty()) expected.addAll(ids)
                    expected.remove(id)
                }
                else -> {
                    if (expected.isEmpty()) expected.addAll(ids)
                    assertEquals("step $step", expected.removeAt(0), next(HOME))
                }
            }
            if (step % 60 == 59) {
                db.close()
                db = openDatabase()
                repository = WallpaperRepositoryImpl(db)
            }
            assertEquals("step $step", expected, pending(HOME))
        }
    }

    @Test fun shufflingAfterAnOrderedPickPreservesRestoresAndSkipsOnTheOtherScreen() = runBlocking {
        repository.startSequenceAfter("album", LOCK, ids[1])
        repository.removeWallpaperFromQueue("album", LOCK, ids[4], false)
        repository.restoreWallpaperToQueueFront("album", LOCK, ids[8])
        val prefix = listOf(ids[8]) + (ids.subList(2, 8) - ids[4])
        val first = next(HOME, shuffle = true)
        val order = listOf(first) + pending(HOME)
        assertEquals(prefix, pending(LOCK))
        assertEquals(prefix, order.take(prefix.size))
        assertEquals(ids.sorted(), order.sorted())
        assertEquals(prefix, List(prefix.size) { next(LOCK) })
    }

    @Test fun aFasterScreenReusesTheOtherScreensRemainingOrderAcrossCycles() = runBlocking {
        val firstCycle = List(ids.size) { next(HOME, shuffle = true) }
        assertEquals(ids.sorted(), firstCycle.sorted())
        assertEquals(firstCycle.take(3), List(3) { next(LOCK, shuffle = true) })
        val remaining = firstCycle.drop(3)
        repeat(3) {
            val first = next(HOME, shuffle = true)
            assertEquals(remaining, pending(LOCK))
            assertEquals(ids.size, itemCount())
            db.close()
            db = openDatabase()
            repository = WallpaperRepositoryImpl(db)
            val cycle = listOf(first) + List(ids.size - 1) { next(HOME, shuffle = true) }
            assertEquals(remaining, cycle.take(remaining.size))
            assertEquals(ids.sorted(), cycle.sorted())
            assertEquals(remaining.size, itemCount())
        }
        assertEquals(remaining, List(remaining.size) { next(LOCK, shuffle = true) })
        assertEquals(0, itemCount())
    }

    @Test fun sharedShuffleSplitsOnlyWhenOneScreenMovesAhead() = runBlocking {
        val first = next(HOME, shuffle = true)
        val order = pending(LOCK)
        assertEquals(ids.sorted(), order.sorted())
        assertEquals(first, order.first())
        assertEquals(ids.size, itemCount())
        assertEquals(order[1], next(HOME, shuffle = true))
        repository.removeWallpaperFromQueue("album", LOCK, order[3], true)
        assertEquals(order.drop(2), pending(HOME))
        assertEquals(order - order[3], pending(LOCK))
        repository.restoreWallpaperToQueueFront("album", HOME, order[4])
        assertEquals(listOf(order[4]) + (order.drop(2) - order[4]), pending(HOME))
        assertEquals(order - order[3], pending(LOCK))
        repository.startSequenceAfter("album", HOME, ids[3])
        assertEquals(ids.drop(4), pending(HOME))
        assertEquals(order - order[3], List(ids.size - 1) { next(LOCK, shuffle = true) })
    }
}
