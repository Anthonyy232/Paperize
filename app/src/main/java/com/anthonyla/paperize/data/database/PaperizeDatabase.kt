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
import com.anthonyla.paperize.data.database.dao.WallpaperHistoryDao
import com.anthonyla.paperize.data.database.dao.WallpaperQueueDao
import com.anthonyla.paperize.data.database.entities.AlbumEntity
import com.anthonyla.paperize.data.database.entities.ExcludedWallpaperEntity
import com.anthonyla.paperize.data.database.entities.FolderEntity
import com.anthonyla.paperize.data.database.entities.WallpaperCurrentEntity
import com.anthonyla.paperize.data.database.entities.WallpaperEntity
import com.anthonyla.paperize.data.database.entities.WallpaperHistoryEntity
import com.anthonyla.paperize.data.database.entities.WallpaperQueueEntity

@Database(
    entities = [
        AlbumEntity::class,
        WallpaperEntity::class,
        FolderEntity::class,
        WallpaperQueueEntity::class,
        WallpaperCurrentEntity::class,
        ExcludedWallpaperEntity::class,
        WallpaperHistoryEntity::class
    ],
    version = 7,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6, spec = DropUnreadColumns::class),
        AutoMigration(from = 6, to = 7)
    ]
)
abstract class PaperizeDatabase : RoomDatabase() {
    abstract fun albumDao(): AlbumDao
    abstract fun wallpaperDao(): WallpaperDao
    abstract fun folderDao(): FolderDao
    abstract fun wallpaperQueueDao(): WallpaperQueueDao
    abstract fun wallpaperCurrentDao(): WallpaperCurrentDao
    abstract fun excludedWallpaperDao(): ExcludedWallpaperDao
    abstract fun wallpaperHistoryDao(): WallpaperHistoryDao
}

@DeleteColumn(tableName = "albums", columnName = "createdAt")
@DeleteColumn(tableName = "folders", columnName = "dateModified")
@DeleteColumn(tableName = "folders", columnName = "displayOrder")
@DeleteColumn(tableName = "wallpapers", columnName = "sourceType")
@DeleteColumn(tableName = "wallpapers", columnName = "mediaType")
@DeleteColumn(tableName = "wallpaper_queue", columnName = "addedAt")
@DeleteColumn(tableName = "wallpaper_current", columnName = "appliedAt")
internal class DropUnreadColumns : AutoMigrationSpec
