package com.anthonyla.paperize.data.repository

import androidx.room.withTransaction
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.data.database.dao.WallpaperCurrentDao
import com.anthonyla.paperize.data.database.dao.WallpaperDao
import com.anthonyla.paperize.data.database.dao.WallpaperQueueDao
import com.anthonyla.paperize.data.database.entities.WallpaperCurrentEntity
import com.anthonyla.paperize.data.mapper.toEntity
import com.anthonyla.paperize.domain.model.SortOption
import com.anthonyla.paperize.testWallpaper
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
    private val currentDao = mockk<WallpaperCurrentDao>()
    private val database = mockk<PaperizeDatabase> {
        every { wallpaperDao() } returns wallpaperDao
        every { wallpaperQueueDao() } returns queueDao
        every { wallpaperCurrentDao() } returns currentDao
    }

    @Before fun setUp() {
        mockkStatic("androidx.room.RoomDatabaseKt")
        coEvery { database.withTransaction(any<suspend () -> Any?>()) } coAnswers {
            secondArg<suspend () -> Any?>().invoke()
        }
        coEvery { wallpaperDao.getOrderedWallpaperIdsByAlbum("album") } returns listOf("a", "b", "c")
        coEvery { queueDao.getNextWallpaperInQueue("album", ScreenType.HOME) } answers {
            queue.firstOrNull()?.let { mockk() }
        }
        coEvery { queueDao.rebuildQueue("album", ScreenType.HOME, any()) } answers {
            queue.clear()
            queue += thirdArg<List<String>>()
        }
        coEvery { queueDao.deleteQueueItem("album", ScreenType.HOME, any()) } answers { queue.remove(thirdArg<String>()) }
    }

    @After fun tearDown() = unmockkAll()

    @Test fun `a wallpaper removed from an empty queue stays out of the queue it fills`() = runTest {
        WallpaperRepositoryImpl(database).removeWallpaperFromQueue("album", ScreenType.HOME, "b", shuffle = false, order = null)
        assertEquals(listOf("a", "c"), queue)
    }

    @Test fun `a wallpaper removed from a filled queue leaves the rest as it was`() = runTest {
        queue += listOf("c", "b")
        WallpaperRepositoryImpl(database).removeWallpaperFromQueue("album", ScreenType.HOME, "b", shuffle = false, order = null)
        assertEquals(listOf("c"), queue)
    }

    @Test fun `a new order continues after the current wallpaper, sorted as the album shows it`() = runTest {
        val names = listOf("a" to "Été-b.jpg", "b" to "été-a.jpg", "c" to "B.jpg", "d" to "b.jpg")
        coEvery { wallpaperDao.getOrderedWallpapersByAlbum("album") } returns names.mapIndexed { index, (id, name) ->
            testWallpaper(id, "album", displayOrder = index).copy(fileName = name).toEntity()
        }
        coEvery { currentDao.getCurrentWallpapers() } returns listOf(WallpaperCurrentEntity("album", ScreenType.HOME, "c"))
        coEvery { queueDao.clearAllQueues() } answers { queue.clear() }
        queue += listOf("b", "a")

        WallpaperRepositoryImpl(database).reorderQueues(SortOption.NAME_ASC)
        assertEquals(listOf("d", "b", "a"), queue)
    }
}
