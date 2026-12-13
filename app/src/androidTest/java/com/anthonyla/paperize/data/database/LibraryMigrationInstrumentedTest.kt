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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryMigrationInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun everyLegacyVersionPreservesLibraryAndQueue() = runBlocking {
        for (version in 1..8) {
            val name = "migration-test-$version"
            context.deleteDatabase(name)
            try {
                createLegacyDatabase(name, version)
                val db = Room.databaseBuilder(context, PaperizeDatabase::class.java, name)
                    .addMigrations(*LIBRARY_MIGRATIONS).build()
                try {
                    assertEquals("My album", db.albumDao().getAlbumById("album")?.name)
                    assertEquals("content://image", db.albumDao().getAlbumById("album")?.coverUri)
                    val image = db.wallpaperDao().getWallpaperById("image")!!
                    assertEquals("folder", image.folderId)
                    assertEquals("photo.jpg", image.fileName)
                    assertEquals(7, image.displayOrder)
                    assertEquals(42L, image.addedAt)
                    assertTrue(db.wallpaperDao().containsUri("album", "folder", "content://image"))
                    assertEquals("content://image", db.folderDao().getFolderById("folder")?.coverUri)
                    assertEquals(listOf("image"), db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.HOME))
                    if (version == 8) {
                        assertEquals(listOf("image"), db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.LOCK))
                    }
                    assertEquals(if (version >= 3) "image" else null, db.wallpaperCurrentDao().getCurrentWallpaperFlow("album", ScreenType.HOME).first()?.id)
                    assertEquals(if (version >= 5) listOf("content://removed") else emptyList(), db.excludedWallpaperDao().getExcludedUris("folder"))
                    db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
                    if (version >= 6) {
                        db.openHelper.readableDatabase.query("SELECT rowid FROM wallpapers WHERE id = 'image'").use {
                            assertTrue(it.moveToFirst())
                            assertEquals(77L, it.getLong(0))
                        }
                    }
                    db.albumDao().deleteAlbum("album")
                    assertNull(db.wallpaperDao().getWallpaperById("image"))
                    assertTrue(db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.HOME).isEmpty())
                } finally { db.close() }
            } finally { context.deleteDatabase(name) }
        }
    }

    @Test fun versionEightWithTheUriHashIndexAlreadyPresentCanReopen() = runBlocking {
        val name = "migration-already-indexed"
        context.deleteDatabase(name)
        try {
            createLegacyDatabase(name, 8)
            fun open() = Room.databaseBuilder(context, PaperizeDatabase::class.java, name)
                .addMigrations(*LIBRARY_MIGRATIONS).build()
            val indexed = open()
            try {
                indexed.openHelper.writableDatabase.version = 8
            } finally { indexed.close() }
            val reopened = open()
            try {
                assertTrue(reopened.wallpaperDao().containsUri("album", "folder", "content://image"))
                assertEquals(listOf("image"), reopened.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.LOCK))
            } finally { reopened.close() }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun migrationIndexesEveryUriAcrossCursorWindows() {
        val name = "migration-large"
        context.deleteDatabase(name)
        try {
            createLegacyDatabase(name, 6)
            SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name), null).use { db ->
                db.execSQL("""
                    WITH RECURSIVE photos(n) AS (
                        SELECT 1 UNION ALL SELECT n + 1 FROM photos WHERE n < 16384
                    )
                    INSERT INTO wallpapers(id, albumId, folderId, uri, fileName, dateModified, displayOrder, addedAt)
                    SELECT 'id-' || n, 'album', 'folder', printf('content://images/%0140d/IMG_%06d.jpg', n, n),
                        'IMG_' || n || '.jpg', 0, n, n FROM photos
                """)
            }
            val db = Room.databaseBuilder(context, PaperizeDatabase::class.java, name)
                .addMigrations(*LIBRARY_MIGRATIONS).build()
            try {
                db.openHelper.readableDatabase.query("SELECT uri, uriHash FROM wallpapers").use { photos ->
                    assertEquals(16385, photos.count)
                    while (photos.moveToNext()) assertEquals(photos.getString(0).hashCode(), photos.getInt(1))
                }
            } finally { db.close() }
        } finally { context.deleteDatabase(name) }
    }

    private fun createLegacyDatabase(name: String, version: Int) {
        val schema = InstrumentationRegistry.getInstrumentation().context.assets
            .open("com.anthonyla.paperize.data.database.PaperizeDatabase/${maxOf(version, 4)}.json")
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database").getJSONArray("entities") }
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            db.setForeignKeyConstraintsEnabled(true)
            for (index in 0 until schema.length()) {
                val entity = schema.getJSONObject(index)
                val table = entity.getString("tableName")
                if (table == "wallpaper_current" && version < 3) continue
                var create = entity.getString("createSql").replace("\${TABLE_NAME}", table)
                if (table == "wallpapers") create = when (version) {
                    1 -> create.replace("`mediaType` TEXT NOT NULL, ", "")
                    2, 3 -> create.replace("PRIMARY KEY(`id`)", "`cropOffsetX` REAL, `cropOffsetY` REAL, `cropScale` REAL, PRIMARY KEY(`id`)")
                    else -> create
                }
                db.execSQL(create)
                val indices = entity.optJSONArray("indices")
                if (indices != null) for (i in 0 until indices.length()) {
                    db.execSQL(indices.getJSONObject(i).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            if (version >= 6) {
                db.execSQL("INSERT INTO albums VALUES ('album', 'My album', 'content://image', 2)")
                db.execSQL("INSERT INTO folders VALUES ('folder', 'album', 'Photos', 'content://tree', 'content://image', 4)")
                db.execSQL("INSERT INTO wallpapers VALUES ('image', 'album', 'folder', 'content://image', 'photo.jpg', 5, 7, 42)")
                db.execSQL("UPDATE wallpapers SET rowid = 77")
                db.execSQL("INSERT INTO wallpaper_queue VALUES (1, 'album', 'image', 'HOME', 2)")
                if (version == 8) db.execSQL("INSERT INTO ordered_queue VALUES ('album', 'LOCK', 6, 'previous')")
                db.execSQL("INSERT INTO wallpaper_current VALUES ('album', 'HOME', 'image')")
            } else {
                db.execSQL("INSERT INTO albums VALUES ('album', 'My album', 'content://image', 1, 2)")
                db.execSQL("INSERT INTO folders (id, albumId, name, uri, coverUri, dateModified, displayOrder, addedAt) VALUES ('folder', 'album', 'Photos', 'content://tree', 'content://image', 3, 0, 4)")
                val mediaColumn = if (version > 1) ", mediaType" else ""
                val mediaValue = if (version > 1) ", 'IMAGE'" else ""
                db.execSQL("INSERT INTO wallpapers (id, albumId, folderId, uri, fileName, dateModified, displayOrder, sourceType, addedAt$mediaColumn) VALUES ('image', 'album', 'folder', 'content://image', 'photo.jpg', 5, 7, 'FOLDER', 42$mediaValue)")
                db.execSQL("INSERT INTO wallpaper_queue VALUES (1, 'album', 'image', 'HOME', 2, 6)")
                if (version >= 3) db.execSQL("INSERT INTO wallpaper_current VALUES ('album', 'HOME', 'image', 9)")
            }
            if (version >= 5) db.execSQL("INSERT INTO excluded_wallpapers (folderId, uri, id, fileName, dateModified, displayOrder, addedAt) VALUES ('folder', 'content://removed', 'removed', 'removed.jpg', 5, 8, 43)")
            db.version = version
        }
    }
}
