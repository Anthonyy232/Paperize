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
        for (version in 1..6) {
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
                    assertEquals(0.5f, image.horizontalBias)
                    assertEquals("content://image", db.folderDao().getFolderById("folder")?.coverUri)
                    assertEquals(listOf("image"), db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.HOME))
                    assertEquals(if (version >= 3) "image" else null, db.wallpaperCurrentDao().getCurrentWallpaperFlow("album", ScreenType.HOME).first()?.id)
                    assertEquals(if (version >= 5) listOf("content://removed") else emptyList(), db.excludedWallpaperDao().getExcludedUris("folder"))
                    db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
                    db.albumDao().deleteAlbum("album")
                    assertNull(db.wallpaperDao().getWallpaperById("image"))
                    assertTrue(db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.HOME).isEmpty())
                } finally { db.close() }
            } finally { context.deleteDatabase(name) }
        }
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
            // Dropped in version 6
            fun dropped(sql: String) = if (version < 6) sql else ""
            db.execSQL("INSERT INTO albums VALUES ('album', 'My album', 'content://image', ${dropped("1, ")}2)")
            db.execSQL("INSERT INTO folders (id, albumId, name, uri, coverUri, ${dropped("dateModified, displayOrder, ")}addedAt) VALUES ('folder', 'album', 'Photos', 'content://tree', 'content://image', ${dropped("3, 0, ")}4)")
            val mediaColumn = if (version > 1) dropped(", mediaType") else ""
            val mediaValue = if (version > 1) dropped(", 'IMAGE'") else ""
            db.execSQL("INSERT INTO wallpapers (id, albumId, folderId, uri, fileName, dateModified, displayOrder, ${dropped("sourceType, ")}addedAt$mediaColumn) VALUES ('image', 'album', 'folder', 'content://image', 'photo.jpg', 5, 7, ${dropped("'FOLDER', ")}42$mediaValue)")
            db.execSQL("INSERT INTO wallpaper_queue VALUES (1, 'album', 'image', 'HOME', 2${dropped(", 6")})")
            if (version >= 3) db.execSQL("INSERT INTO wallpaper_current VALUES ('album', 'HOME', 'image'${dropped(", 9")})")
            if (version >= 5) db.execSQL("INSERT INTO excluded_wallpapers (folderId, uri, id, fileName, dateModified, displayOrder, addedAt) VALUES ('folder', 'content://removed', 'removed', 'removed.jpg', 5, 8, 43)")
            db.version = version
        }
    }
}
