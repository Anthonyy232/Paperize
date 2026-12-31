package com.anthonyla.paperize.data.database

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.anthonyla.paperize.data.database.dao.AlbumDao
import com.anthonyla.paperize.data.database.dao.ExcludedWallpaperDao
import com.anthonyla.paperize.data.database.dao.FolderDao
import com.anthonyla.paperize.data.database.dao.WallpaperCurrentDao
import com.anthonyla.paperize.data.database.dao.WallpaperDao
import com.anthonyla.paperize.data.database.dao.WallpaperQueueDao
import com.anthonyla.paperize.data.database.entities.AlbumEntity
import com.anthonyla.paperize.data.database.entities.DisplayedWallpaper
import com.anthonyla.paperize.data.database.entities.ExcludedWallpaperEntity
import com.anthonyla.paperize.data.database.entities.FolderEntity
import com.anthonyla.paperize.data.database.entities.OrderedQueuePosition
import com.anthonyla.paperize.data.database.entities.OrderedQueueSkip
import com.anthonyla.paperize.data.database.entities.QueuePolicy
import com.anthonyla.paperize.data.database.entities.WallpaperCurrentEntity
import com.anthonyla.paperize.data.database.entities.WallpaperEntity
import com.anthonyla.paperize.data.database.entities.WallpaperQueueEntity

@Database(
    entities =
        [
            AlbumEntity::class,
            WallpaperEntity::class,
            FolderEntity::class,
            WallpaperQueueEntity::class,
            OrderedQueuePosition::class,
            OrderedQueueSkip::class,
            QueuePolicy::class,
            WallpaperCurrentEntity::class,
            DisplayedWallpaper::class,
            ExcludedWallpaperEntity::class,
        ],
    version = 5,
    autoMigrations =
        [
            AutoMigration(from = 1, to = 3, spec = LegacyQueueMigration::class),
            AutoMigration(from = 2, to = 3),
            AutoMigration(from = 3, to = 4),
            AutoMigration(from = 4, to = 5, spec = DisplayedWallpaperMigration::class),
        ],
)
abstract class PaperizeDatabase : RoomDatabase() {
    abstract fun albumDao(): AlbumDao

    abstract fun wallpaperDao(): WallpaperDao

    abstract fun folderDao(): FolderDao

    abstract fun wallpaperQueueDao(): WallpaperQueueDao

    abstract fun wallpaperCurrentDao(): WallpaperCurrentDao

    abstract fun excludedWallpaperDao(): ExcludedWallpaperDao
}

class LegacyQueueMigration : AutoMigrationSpec {
    override fun onPostMigrate(connection: SQLiteConnection) {
        connection.execSQL("INSERT INTO queue_policy SELECT albumId, screenType, 'ALBUM' FROM ordered_queue")
        connection.execSQL(
            """
            INSERT OR IGNORE INTO queue_policy
            SELECT DISTINCT q.albumId, s.screen, 'SHUFFLE' FROM wallpaper_queue q
            JOIN (SELECT 'HOME' AS screen UNION ALL SELECT 'LOCK' UNION ALL SELECT 'LIVE') s
            ON q.screenType = s.screen OR (q.screenType = 'BOTH' AND s.screen != 'LIVE')
        """
        )
    }
}

class DisplayedWallpaperMigration : AutoMigrationSpec {
    override fun onPostMigrate(connection: SQLiteConnection) {
        connection.execSQL(
            """
            INSERT INTO displayed_wallpapers (screenType, wallpaperId)
            SELECT screenType, wallpaperId FROM wallpaper_current
            WHERE rowid IN (
                SELECT MAX(rowid) FROM wallpaper_current
                WHERE screenType IN ('HOME', 'LOCK') GROUP BY screenType
            )
        """
        )
    }
}
