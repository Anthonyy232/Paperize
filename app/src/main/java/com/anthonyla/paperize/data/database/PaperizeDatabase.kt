package com.anthonyla.paperize.data.database

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.DeleteColumn
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec
import com.anthonyla.paperize.data.database.dao.AlbumDao
import com.anthonyla.paperize.data.database.dao.ExcludedWallpaperDao
import com.anthonyla.paperize.data.database.dao.FolderDao
import com.anthonyla.paperize.data.database.dao.WallpaperCurrentDao
import com.anthonyla.paperize.data.database.dao.WallpaperDao
import com.anthonyla.paperize.data.database.dao.WallpaperQueueDao
import com.anthonyla.paperize.data.database.entities.AlbumEntity
import com.anthonyla.paperize.data.database.entities.ExcludedWallpaperEntity
import com.anthonyla.paperize.data.database.entities.FolderEntity
import com.anthonyla.paperize.data.database.entities.OrderedQueuePosition
import com.anthonyla.paperize.data.database.entities.OrderedQueueSkip
import com.anthonyla.paperize.data.database.entities.WallpaperCurrentEntity
import com.anthonyla.paperize.data.database.entities.WallpaperEntity
import com.anthonyla.paperize.data.database.entities.WallpaperQueueEntity

@Database(
    entities = [
        AlbumEntity::class,
        WallpaperEntity::class,
        FolderEntity::class,
        WallpaperQueueEntity::class,
        OrderedQueuePosition::class,
        OrderedQueueSkip::class,
        WallpaperCurrentEntity::class,
        ExcludedWallpaperEntity::class
    ],
    version = 9,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6, spec = DropUnreadColumns::class)
    ]
)
abstract class PaperizeDatabase : RoomDatabase() {
    abstract fun albumDao(): AlbumDao
    abstract fun wallpaperDao(): WallpaperDao
    abstract fun folderDao(): FolderDao
    abstract fun wallpaperQueueDao(): WallpaperQueueDao
    abstract fun wallpaperCurrentDao(): WallpaperCurrentDao
    abstract fun excludedWallpaperDao(): ExcludedWallpaperDao
}

@DeleteColumn(tableName = "albums", columnName = "createdAt")
@DeleteColumn(tableName = "folders", columnName = "dateModified")
@DeleteColumn(tableName = "folders", columnName = "displayOrder")
@DeleteColumn(tableName = "wallpapers", columnName = "sourceType")
@DeleteColumn(tableName = "wallpapers", columnName = "mediaType")
@DeleteColumn(tableName = "wallpaper_queue", columnName = "addedAt")
@DeleteColumn(tableName = "wallpaper_current", columnName = "appliedAt")
internal class DropUnreadColumns : AutoMigrationSpec
