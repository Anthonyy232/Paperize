package com.anthonyla.paperize.data.repository

import androidx.room.withTransaction
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.StaticScreen
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.data.database.dao.WallpaperDao
import com.anthonyla.paperize.data.database.dao.WallpaperQueueDao
import com.anthonyla.paperize.data.database.entities.WallpaperEntity
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.service.wallpaper.WallpaperPreparer
import com.anthonyla.paperize.service.wallpaper.WallpaperRenderer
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
    private val database =
        mockk<PaperizeDatabase> {
            every { wallpaperDao() } returns wallpaperDao
            every { wallpaperQueueDao() } returns queueDao
            every { wallpaperCurrentDao() } returns mockk(relaxUnitFun = true)
        }

    @Before
    fun setUp() {
        mockkStatic("androidx.room.RoomDatabaseKt")
        coEvery { database.withTransaction(any<suspend () -> Any?>()) } coAnswers
            {
                secondArg<suspend () -> Any?>().invoke()
            }
        coEvery { queueDao.getNextWallpaperInQueue("album", ScreenType.HOME) } answers
            {
                queue.firstOrNull()?.let { WallpaperEntity(it, "album", null, "content://$it", it, 0, 0, 0) }
            }
        coEvery { queueDao.removeQueueItem("album", ScreenType.HOME, any()) } answers
            {
                queue.remove(thirdArg<String>())
            }
    }

    @After fun tearDown() = unmockkAll()

    @Test
    fun singleScreenShuffleUsesAFreshOrderAndSkipsTheLastAppliedImage() = runTest {
        val settings =
            ScheduleSettings(
                shuffleEnabled = true,
                homeEnabled = true,
                homeAlbumId = "album",
                lockEnabled = true,
                lockAlbumId = "other",
            )
        val renderer = mockk<WallpaperRenderer>()
        coEvery { renderer.render(any(), StaticScreen.HOME, settings) } returns mockk()
        val preparer = WallpaperPreparer(WallpaperRepositoryImpl(database), renderer)
        coEvery { queueDao.policy("album", ScreenType.HOME) } returns "SHUFFLE"
        coEvery { queueDao.policy("album", ScreenType.LOCK) } returns null
        queue += listOf("a", "b", "c", "d")
        coEvery { queueDao.fillShuffledQueue("album", ScreenType.HOME) } answers
            {
                queue += listOf("c", "d", "b", "a")
            }

        suspend fun change(): String {
            val prepared = preparer("album", StaticScreen.HOME, settings)
            preparer.complete(prepared, StaticScreen.HOME)
            return prepared.wallpaper.id
        }

        assertEquals(listOf("a", "b", "c", "d"), List(4) { change() })
        assertEquals(listOf("c", "b", "a"), List(3) { change() })
    }
}
