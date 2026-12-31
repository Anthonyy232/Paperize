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
import com.anthonyla.paperize.domain.model.PlaybackOrder
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.SortOption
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

    @Before
    fun setUp() = runBlocking {
        db.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
        db.wallpaperDao()
            .insertWallpapers(
                ids.mapIndexed { index, id ->
                        testWallpaper(id, "album", "content://$id", displayOrder = index / 2)
                            .copy(fileName = id)
                            .toEntity()
                    }
                    .reversed()
            )
    }

    @After
    fun close() {
        db.close()
        context.deleteDatabase(name)
    }

    private suspend fun pending(screen: ScreenType) = db.wallpaperQueueDao().getQueuedWallpaperIds("album", screen)

    private suspend fun next(screen: ScreenType, shuffle: Boolean = false) =
        checkNotNull(
                repository.getAndDequeueWallpaper(
                    "album",
                    screen,
                    if (shuffle) PlaybackOrder.Shuffle else PlaybackOrder.Album,
                )
            )
            .id

    private fun itemCount() =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM wallpaper_queue").use {
            it.moveToFirst()
            it.getInt(0)
        }

    @Test
    fun removedAlbumsAreEmptyAndInvalidatedQueuesResumeAfterTheAppliedImage() = runBlocking {
        val order = PlaybackOrder.Sorted(SortOption.NAME_ASC)
        val first = repository.getAndDequeueWallpaper("album", HOME, order)!!
        repository.setCurrentWallpaper("album", HOME, first.id)
        db.wallpaperQueueDao().clearAlbumQueues("album")
        repository.restoreWallpaperToQueueFront("album", HOME, first.id, order)
        assertEquals(ids[1], repository.getAndDequeueWallpaper("album", HOME, order)?.id)
        db.openHelper.writableDatabase.execSQL("DELETE FROM albums WHERE id = 'album'")
        assertEquals(null, repository.getAndDequeueWallpaper("album", HOME, order))
    }

    @Test
    fun readingTheNextSharedItemDoesNotSortTheRemainingQueue() {
        db.openHelper.readableDatabase
            .query(
                "EXPLAIN QUERY PLAN $NEXT_QUEUED_WALLPAPER",
                arrayOf("album", HOME.name),
            )
            .use { plan ->
                val detail = plan.getColumnIndexOrThrow("detail")
                while (plan.moveToNext()) {
                    val step = plan.getString(detail)
                    assertFalse(step, step.contains("TEMP B-TREE FOR ORDER BY"))
                }
            }
    }

    @Test
    fun orderedProgressSurvivesReopenAndDeletionOfTheLastAndNextImages() = runBlocking {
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
        db.wallpaperQueueDao().clearAllQueues()
        assertEquals(ids[0], next(HOME))
        assertEquals(ids[5], db.wallpaperCurrentDao().currentId("album", LOCK))
        assertEquals(ids[6], next(LOCK))
    }

    @Test
    fun removingOutOfOrderAndRestoringAcrossWrapNeverIntroducesDuplicates() = runBlocking {
        repository.recordAppliedAndSkip("album", HOME, ids[1], PlaybackOrder.Album)
        assertEquals(0, itemCount())
        assertEquals(ids - ids[1], pending(HOME))
        assertEquals(ids[0], next(HOME))
        repository.recordAppliedAndSkip("album", HOME, ids[3], PlaybackOrder.Album)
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

    @Test
    fun skippingTheSecondRestoredImagePreservesTheHeadAndWrapsInAlbumOrder() = runBlocking {
        repository.startSequenceAfter("album", HOME, ids[6])
        assertEquals(ids[7], next(HOME))
        assertEquals(ids[8], next(HOME))
        repository.restoreWallpaperToQueueFront("album", HOME, ids[8])
        repository.restoreWallpaperToQueueFront("album", HOME, ids[7])
        assertEquals(listOf(ids[7], ids[8]), pending(HOME))

        repository.recordAppliedAndSkip("album", HOME, ids[8], PlaybackOrder.Album)
        assertEquals(listOf(ids[7], ids[0], ids[1]), List(3) { next(HOME) })
    }

    @Test
    fun orderedEditsMatchAListThroughRandomPicksRestoresAndReopens() = runBlocking {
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
                1,
                2 -> {
                    repository.restoreWallpaperToQueueFront("album", HOME, id)
                    expected.remove(id)
                    expected.add(0, id)
                }
                3,
                4,
                5 -> {
                    repository.recordAppliedAndSkip("album", HOME, id, PlaybackOrder.Album)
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

    @Test
    fun orderChangesResumeEachScreenAfterReopenAndDiscardStaleRestores() = runBlocking {
        next(HOME, shuffle = true)
        repository.setCurrentWallpaper("album", HOME, ids[5])
        repository.setCurrentWallpaper("album", LOCK, ids[3])
        db.close()
        db = openDatabase()
        repository = WallpaperRepositoryImpl(db)
        val descending = PlaybackOrder.Sorted(SortOption.NAME_DESC)
        suspend fun sorted(screen: ScreenType) = repository.getAndDequeueWallpaper("album", screen, descending)?.id
        assertEquals(ids[4], sorted(HOME))
        repository.restoreWallpaperToQueueFront("album", HOME, ids[8], PlaybackOrder.Shuffle)
        assertEquals(ids[3], sorted(HOME))
        assertEquals(ids[2], sorted(LOCK))
        assertEquals(ids[6], next(HOME))
        assertEquals(ids[1], sorted(LOCK))
        val first = next(HOME, shuffle = true)
        assertEquals(ids.sorted(), (listOf(first) + pending(HOME)).sorted())
        assertEquals(first, next(LOCK, shuffle = true))
    }

    @Test
    fun aFasterScreenReusesTheOtherScreensRemainingOrderAcrossCycles() = runBlocking {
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

    @Test
    fun disablingHomeLeavesLockInOrderAndReenablingSharesItsRemainingShuffle() = runBlocking {
        val paired =
            ScheduleSettings(
                shuffleEnabled = true,
                homeEnabled = true,
                homeAlbumId = "album",
                lockEnabled = true,
                lockAlbumId = "album",
                separateSchedules = true,
            )
        val solo = paired.copy(homeEnabled = false)
        suspend fun take(screen: ScreenType, settings: ScheduleSettings) =
            repository.getAndDequeueWallpaper("album", screen, settings.staticPlaybackOrder("album"))!!.id

        val first = take(LOCK, paired)
        val remaining = pending(LOCK)
        assertEquals(listOf(first) + remaining, pending(HOME))
        assertEquals(remaining.first(), take(LOCK, solo))
        assertEquals(emptyList<String>(), pending(HOME))
        assertEquals(remaining.drop(1), pending(LOCK))
        assertEquals(remaining[1], take(HOME, paired))
        assertEquals(remaining[1], take(LOCK, paired))
    }

    @Test
    fun sharedShuffleSplitsOnlyWhenOneScreenMovesAhead() = runBlocking {
        val first = next(HOME, shuffle = true)
        val order = pending(LOCK)
        assertEquals(ids.sorted(), order.sorted())
        assertEquals(first, order.first())
        assertEquals(ids.size, itemCount())
        assertEquals(order[1], next(HOME, shuffle = true))
        repository.recordAppliedAndSkip("album", LOCK, order[3], PlaybackOrder.Shuffle)
        assertEquals(order.drop(2), pending(HOME))
        assertEquals(order - order[3], pending(LOCK))
        repository.restoreWallpaperToQueueFront("album", HOME, order[4], PlaybackOrder.Shuffle)
        assertEquals(listOf(order[4]) + (order.drop(2) - order[4]), pending(HOME))
        assertEquals(order - order[3], pending(LOCK))
        repository.startSequenceAfter("album", HOME, ids[3])
        assertEquals(ids.drop(4), pending(HOME))
        assertEquals(order - order[3], List(ids.size - 1) { next(LOCK, shuffle = true) })
    }
}
