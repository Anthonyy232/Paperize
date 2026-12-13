package com.anthonyla.paperize.data.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.anthonyla.paperize.core.ScreenType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LibraryMigrationInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val name = "migration-test"
    private val database = Room.databaseBuilder(context, PaperizeDatabase::class.java, name).build()

    @Before fun createV4Library() {
        context.deleteDatabase(name)
        val schema = InstrumentationRegistry.getInstrumentation().context.assets
            .open("com.anthonyla.paperize.data.database.PaperizeDatabase/4.json")
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
            db.setForeignKeyConstraintsEnabled(true)
            val entities = schema.getJSONArray("entities")
            for (index in 0 until entities.length()) {
                val entity = entities.getJSONObject(index)
                val table = entity.getString("tableName")
                db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices") ?: continue
                for (i in 0 until indices.length()) {
                    db.execSQL(indices.getJSONObject(i).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.version = schema.getInt("version")
            db.execSQL("INSERT INTO albums VALUES ('album', 'My album', 'content://image', 1, 2)")
            db.execSQL("INSERT INTO folders VALUES ('folder', 'album', 'Photos', 'content://tree', 'content://image', 3, 0, 4)")
        }
    }

    @After fun cleanUp() {
        database.close()
        context.deleteDatabase(name)
    }

    @Test fun stableReleasePreservesLibraryQueueOrderAndCurrentWallpapers() = runBlocking {
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("""
                INSERT INTO wallpapers VALUES
                ('image', 'album', 'folder', 'content://image', 'photo.jpg', 5, 7, 'FOLDER', 42, 'IMAGE'),
                ('direct', 'album', NULL, 'content://direct', 'sky.jpg', 8, 1, 'DIRECT', 35, 'IMAGE')
            """)
            db.execSQL("""
                INSERT INTO wallpaper_queue VALUES
                (1, 'album', 'image', 'HOME', 8, 6), (2, 'album', 'direct', 'HOME', 2, 6), (3, 'album', 'image', 'LOCK', 3, 7)
            """)
            db.execSQL("INSERT INTO wallpaper_current VALUES ('album', 'HOME', 'image', 9), ('album', 'LOCK', 'direct', 10)")
        }
        val album = database.albumDao().getAlbumById("album")!!
        assertEquals("My album", album.name)
        assertEquals("content://image", album.coverUri)
        assertEquals(2L, album.modifiedAt)
        assertEquals("content://image", database.folderDao().getFolderById("folder")?.coverUri)
        val image = database.wallpaperDao().getWallpaperById("image")!!
        assertEquals("folder", image.folderId)
        assertEquals("photo.jpg", image.fileName)
        assertEquals(7, image.displayOrder)
        assertEquals(42L, image.addedAt)
        assertTrue(database.wallpaperDao().containsUri("album", "folder", "content://image"))
        assertTrue(database.wallpaperDao().containsUri("album", null, "content://direct"))
        val queue = database.wallpaperQueueDao()
        assertEquals(listOf("direct", "image"), queue.getQueuedWallpaperIds("album", ScreenType.HOME))
        assertEquals(listOf("image"), queue.getQueuedWallpaperIds("album", ScreenType.LOCK))
        val current = database.wallpaperCurrentDao()
        assertEquals("image", current.getCurrentWallpaperFlow("album", ScreenType.HOME).first()?.id)
        assertEquals("direct", current.getCurrentWallpaperFlow("album", ScreenType.LOCK).first()?.id)
        assertTrue(database.excludedWallpaperDao().getExcludedUris("folder").isEmpty())
        database.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        database.albumDao().deleteAlbum("album")
        assertNull(database.wallpaperDao().getWallpaperById("image"))
        assertTrue(queue.getQueuedWallpaperIds("album", ScreenType.HOME).isEmpty())
    }

    @Test fun anAlbumWithoutWallpapersSurvivesTheUpgrade() = runBlocking {
        assertEquals("My album", database.albumDao().getAlbumById("album")?.name)
        assertTrue(database.wallpaperDao().getOrderedWallpaperIdsByAlbum("album").isEmpty())
    }

    @Test fun migrationIndexesEveryUriAcrossCursorWindows() {
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL(
                "INSERT INTO wallpapers VALUES ('long', 'album', NULL, ?, '雪.jpg', 0, 0, 'DIRECT', 1, 'IMAGE')",
                arrayOf("content://images/" + "📷/café/雪/".repeat(64) + "雪.jpg")
            )
            db.execSQL("""
                WITH RECURSIVE photos(n) AS (
                    SELECT 1 UNION ALL SELECT n + 1 FROM photos WHERE n < 16384
                )
                INSERT INTO wallpapers
                SELECT 'id-' || n, 'album', 'folder', printf('content://images/%0140d/IMG_%06d.jpg', n, n),
                    'IMG_' || n || '.jpg', 0, n, 'FOLDER', n, 'IMAGE' FROM photos
            """)
        }
        database.openHelper.readableDatabase.query("SELECT uri, uriHash FROM wallpapers").use { photos ->
            assertEquals(16385, photos.count)
            while (photos.moveToNext()) assertEquals(photos.getString(0).hashCode(), photos.getInt(1))
        }
    }

    @Test fun unsupportedVersionLeavesDataUntouched() {
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { it.version = 2 }
        assertThrows(IllegalStateException::class.java) { database.openHelper.writableDatabase }
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            assertEquals(2, db.version)
            db.rawQuery("SELECT name FROM albums", null).use { albums ->
                assertTrue(albums.moveToFirst())
                assertEquals("My album", albums.getString(0))
            }
        }
    }
}
