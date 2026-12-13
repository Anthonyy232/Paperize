package com.anthonyla.paperize.data.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val LIBRARY_MIGRATIONS: Array<Migration> = (1..3).map { version ->
    object : Migration(version, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TEMP TABLE saved_queue AS SELECT * FROM wallpaper_queue")
            db.execSQL("DROP TABLE wallpaper_queue")
            if (version >= 3) {
                db.execSQL("CREATE TEMP TABLE saved_current AS SELECT * FROM wallpaper_current")
                db.execSQL("DROP TABLE wallpaper_current")
            }
            db.execSQL("CREATE TABLE IF NOT EXISTS `wallpapers_new` (`id` TEXT NOT NULL, `albumId` TEXT NOT NULL, `folderId` TEXT, `uri` TEXT NOT NULL, `fileName` TEXT NOT NULL, `dateModified` INTEGER NOT NULL, `displayOrder` INTEGER NOT NULL, `sourceType` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, `mediaType` TEXT NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`albumId`) REFERENCES `albums`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
            val mediaType = if (version == 1) "'IMAGE'" else "mediaType"
            db.execSQL("""
                INSERT INTO wallpapers_new (id, albumId, folderId, uri, fileName, dateModified, displayOrder, sourceType, addedAt, mediaType)
                SELECT id, albumId, folderId, uri, fileName, dateModified, displayOrder, sourceType, addedAt, $mediaType FROM wallpapers
            """)
            db.execSQL("DROP TABLE wallpapers")
            db.execSQL("ALTER TABLE wallpapers_new RENAME TO wallpapers")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_wallpapers_albumId` ON `wallpapers` (`albumId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_wallpapers_folderId` ON `wallpapers` (`folderId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_wallpapers_uri` ON `wallpapers` (`uri`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `wallpaper_queue` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `albumId` TEXT NOT NULL, `wallpaperId` TEXT NOT NULL, `screenType` TEXT NOT NULL, `queuePosition` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL, FOREIGN KEY(`albumId`) REFERENCES `albums`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`wallpaperId`) REFERENCES `wallpapers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_wallpaper_queue_albumId_screenType` ON `wallpaper_queue` (`albumId`, `screenType`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_wallpaper_queue_wallpaperId` ON `wallpaper_queue` (`wallpaperId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_wallpaper_queue_queuePosition` ON `wallpaper_queue` (`queuePosition`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `wallpaper_current` (`albumId` TEXT NOT NULL, `screenType` TEXT NOT NULL, `wallpaperId` TEXT NOT NULL, `appliedAt` INTEGER NOT NULL, PRIMARY KEY(`albumId`, `screenType`), FOREIGN KEY(`albumId`) REFERENCES `albums`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`wallpaperId`) REFERENCES `wallpapers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_wallpaper_current_wallpaperId` ON `wallpaper_current` (`wallpaperId`)")
            db.execSQL("INSERT INTO wallpaper_queue SELECT * FROM saved_queue")
            db.execSQL("DROP TABLE saved_queue")
            if (version >= 3) {
                db.execSQL("INSERT INTO wallpaper_current SELECT * FROM saved_current")
                db.execSQL("DROP TABLE saved_current")
            }
        }
    }
}.toTypedArray<Migration>() + IndexLibrary(6) + IndexLibrary(7) + IndexUriHashes

private class IndexLibrary(version: Int) : Migration(version, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("DROP VIEW IF EXISTS DirectWallpaper")
        db.execSQL("DROP INDEX IF EXISTS index_wallpapers_albumId")
        db.execSQL("DROP INDEX IF EXISTS index_wallpapers_folderId")
        db.execSQL("DROP INDEX IF EXISTS index_wallpapers_folderId_displayOrder")
        db.execSQL("DROP INDEX IF EXISTS index_wallpaper_queue_albumId_screenType")
        db.execSQL("DROP INDEX IF EXISTS index_wallpaper_queue_queuePosition")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_wallpapers_albumId_displayOrder_id ON wallpapers(albumId, displayOrder, id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_wallpapers_folderId_addedAt_displayOrder ON wallpapers(folderId, addedAt, displayOrder)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_wallpaper_queue_albumId_screenType_queuePosition ON wallpaper_queue(albumId, screenType, queuePosition)")
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS ordered_queue (
                albumId TEXT NOT NULL, screenType TEXT NOT NULL, displayOrder INTEGER NOT NULL, wallpaperId TEXT NOT NULL,
                PRIMARY KEY(albumId, screenType),
                FOREIGN KEY(albumId) REFERENCES albums(id) ON DELETE CASCADE
            )
        """)
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS ordered_queue_skip (
                albumId TEXT NOT NULL, screenType TEXT NOT NULL, wallpaperId TEXT NOT NULL,
                PRIMARY KEY(albumId, screenType, wallpaperId),
                FOREIGN KEY(albumId, screenType) REFERENCES ordered_queue(albumId, screenType) ON DELETE CASCADE,
                FOREIGN KEY(wallpaperId) REFERENCES wallpapers(id) ON DELETE CASCADE
            )
        """)
        db.execSQL("CREATE INDEX IF NOT EXISTS index_ordered_queue_skip_wallpaperId ON ordered_queue_skip(wallpaperId)")
    }
}

private object IndexUriHashes : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        val hasHashes = db.query("SELECT 1 FROM pragma_table_info('wallpapers') WHERE name = 'uriHash'")
            .use { it.moveToFirst() }
        if (hasHashes) return
        db.execSQL("DROP INDEX IF EXISTS index_wallpapers_uri")
        db.execSQL("ALTER TABLE wallpapers ADD COLUMN uriHash INTEGER NOT NULL DEFAULT 0")
        db.compileStatement("UPDATE wallpapers SET uriHash = ? WHERE rowid = ?").use { update ->
            db.query("SELECT rowid, uri FROM wallpapers ORDER BY rowid").use { images ->
                while (images.moveToNext()) {
                    update.bindLong(1, images.getString(1).hashCode().toLong())
                    update.bindLong(2, images.getLong(0))
                    update.execute()
                }
            }
        }
        db.execSQL("CREATE INDEX index_wallpapers_uriHash ON wallpapers(uriHash)")
    }
}
