package com.anthonyla.paperize.data.repository

import androidx.room.withTransaction
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.data.database.dao.WallpaperDao
import com.anthonyla.paperize.data.database.dao.WallpaperQueueDao
import com.anthonyla.paperize.data.database.entities.WallpaperEntity
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class WallpaperRepositoryImplTest {
    private val queue = mutableListOf<String>()
    private val wallpaperDao = mockk<WallpaperDao>()
    private val queueDao = mockk<WallpaperQueueDao>()
    private val database = mockk<PaperizeDatabase> {
        every { wallpaperDao() } returns wallpaperDao
        every { wallpaperQueueDao() } returns queueDao
        every { wallpaperCurrentDao() } returns mockk()
    }

    @Before fun setUp() {
        mockkStatic("androidx.room.RoomDatabaseKt")
        coEvery { database.withTransaction(any<suspend () -> Any?>()) } coAnswers {
            secondArg<suspend () -> Any?>().invoke()
        }
        coEvery { wallpaperDao.getOrderedWallpaperIdsByAlbum("album") } returns listOf("a", "b", "c")
        coEvery { queueDao.getNextWallpaperInQueue("album", ScreenType.HOME) } answers {
            queue.firstOrNull()?.let { WallpaperEntity(it, "album", null, "content://$it", it, 0, 0, 0) }
        }
        coEvery { queueDao.rebuildQueue("album", ScreenType.HOME, any()) } answers {
            queue.clear()
            queue += thirdArg<List<String>>()
        }
        coEvery { queueDao.deleteQueueItem("album", ScreenType.HOME, any()) } answers { queue.remove(thirdArg<String>()) }
    }

    @After fun tearDown() = unmockkAll()

    @Test fun dequeueContinuesFromTheHeadAndRefillsOnlyAfterTheLastItem() = runTest {
        queue += listOf("c", "b")
        val repository = WallpaperRepositoryImpl(database)
        val ids = List(3) { repository.getAndDequeueWallpaper("album", ScreenType.HOME, false)?.id }
        assertEquals(listOf("c", "b", "a"), ids)
        assertEquals(listOf("b", "c"), queue)
    }

    @Test fun `a wallpaper removed from an empty queue stays out of the queue it fills`() = runTest {
        WallpaperRepositoryImpl(database).removeWallpaperFromQueue("album", ScreenType.HOME, "b", shuffle = false)
        assertEquals(listOf("a", "c"), queue)
    }

    @Test fun `a wallpaper removed from a filled queue leaves the rest as it was`() = runTest {
        queue += listOf("c", "b")
        WallpaperRepositoryImpl(database).removeWallpaperFromQueue("album", ScreenType.HOME, "b", shuffle = false)
        assertEquals(listOf("c"), queue)
    }
}
