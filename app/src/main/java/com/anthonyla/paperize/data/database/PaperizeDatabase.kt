package com.anthonyla.paperize.data.database

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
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
    version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2)]
)
abstract class PaperizeDatabase : RoomDatabase() {
    abstract fun albumDao(): AlbumDao
    abstract fun wallpaperDao(): WallpaperDao
    abstract fun folderDao(): FolderDao
    abstract fun wallpaperQueueDao(): WallpaperQueueDao
    abstract fun wallpaperCurrentDao(): WallpaperCurrentDao
    abstract fun excludedWallpaperDao(): ExcludedWallpaperDao
}
