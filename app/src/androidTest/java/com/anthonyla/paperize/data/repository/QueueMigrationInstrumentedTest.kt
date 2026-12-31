package com.anthonyla.paperize.data.repository

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.anthonyla.paperize.core.ScreenType.HOME
import com.anthonyla.paperize.core.ScreenType.LOCK
import com.anthonyla.paperize.core.StaticScreen
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.domain.model.PlaybackOrder
import com.anthonyla.paperize.domain.model.SortOption
import com.anthonyla.paperize.domain.model.WallpaperFrame
import com.anthonyla.paperize.domain.model.frame
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class QueueMigrationInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val name = "migration-" + UUID.randomUUID()
    private val db = Room.databaseBuilder(context, PaperizeDatabase::class.java, name).build()

    @After
    fun close() {
        db.close()
        context.deleteDatabase(name)
    }

    @get:Rule
    val migration = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), PaperizeDatabase::class.java)

    @Test
    fun versionOneKeepsAlbumsFramingDefaultsExclusionsAndSharedPlayback() = runBlocking {
        migration.createDatabase(name, 1).use { old ->
            old.execSQL("INSERT INTO albums VALUES ('album', 'Album', NULL, 0)")
            old.execSQL("INSERT INTO folders VALUES ('folder', 'album', 'Photos', 'tree', NULL, 0)")
            old.execSQL("INSERT INTO wallpapers VALUES ('a', 'album', 'folder', 'one', 'a', 0, 0, 0, 0)")
            old.execSQL("INSERT INTO wallpapers VALUES ('b', 'album', 'folder', 'two', 'b', 0, 1, 0, 0)")
            old.execSQL("INSERT INTO excluded_wallpapers VALUES ('folder', 'removed', 'c', 'c', 0, 2, 0)")
            old.execSQL("INSERT INTO wallpaper_current VALUES ('album', 'HOME', 'a')")
            old.execSQL("INSERT INTO wallpaper_queue VALUES (1, 'album', 'b', 'BOTH', 0)")
        }
        val repository = WallpaperRepositoryImpl(db)
        assertEquals("Album", db.albumDao().getAlbumById("album")?.name)
        assertEquals(WallpaperFrame(0.5f), repository.getWallpaperById("a")?.frame)
        assertEquals(listOf("removed"), db.excludedWallpaperDao().getExcludedUris("folder"))
        assertEquals("a", db.wallpaperCurrentDao().currentId("album", HOME))
        assertEquals(listOf("b"), db.wallpaperQueueDao().getQueuedWallpaperIds("album", HOME))
        assertEquals("b", repository.getAndDequeueWallpaper("album", HOME, PlaybackOrder.Shuffle)?.id)
        assertEquals("b", repository.getAndDequeueWallpaper("album", LOCK, PlaybackOrder.Shuffle)?.id)
    }

    @Test
    fun versionTwoPreservesFramingAndReplacesUnmarkedQueueOnFirstUse() = runBlocking {
        migration.createDatabase(name, 2).use { old ->
            old.execSQL("INSERT INTO albums VALUES ('album', 'Album', NULL, 0)")
            for (id in listOf("a", "b", "c")) {
                old.execSQL("INSERT INTO wallpapers VALUES ('$id', 'album', NULL, '$id', '$id', 0, 0, 0, 0.25, 0)")
            }
            old.execSQL("INSERT INTO wallpaper_current VALUES ('album', 'HOME', 'b')")
            old.execSQL("INSERT INTO wallpaper_queue VALUES (1, 'album', 'a', 'HOME', 0)")
        }
        val repository = WallpaperRepositoryImpl(db)
        assertEquals(WallpaperFrame(0.25f), repository.getWallpaperById("b")?.frame)
        val order = PlaybackOrder.Sorted(SortOption.NAME_ASC)
        assertEquals("c", repository.getAndDequeueWallpaper("album", HOME, order)?.id)
    }

    @Test
    fun versionFourKeepsTheLastAppliedImagePerScreenAcrossAlbums() = runBlocking {
        migration.createDatabase(name, 4).use { old ->
            for (id in listOf("a", "b")) {
                old.execSQL("INSERT INTO albums VALUES ('$id', '$id', NULL, 0)")
                old.execSQL("INSERT INTO wallpapers VALUES ('$id', '$id', NULL, '$id', '$id', 0, 0, 0, 0.5, 0.5, 1, 0)")
            }
            old.execSQL(
                "INSERT INTO wallpaper_current VALUES ('a', 'HOME', 'a'), ('b', 'HOME', 'b'), ('b', 'LOCK', 'b')"
            )
            old.execSQL("INSERT OR REPLACE INTO wallpaper_current VALUES ('a', 'HOME', 'a')")
        }
        val repository = WallpaperRepositoryImpl(db)
        assertEquals("a", repository.displayedWallpaper(StaticScreen.HOME).first()?.id)
        assertEquals("b", repository.displayedWallpaper(StaticScreen.LOCK).first()?.id)
        assertEquals("b", db.wallpaperCurrentDao().currentId("b", HOME))
    }
}
