package com.anthonyla.paperize.data.database

import android.database.CharArrayBuffer
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.DeleteColumn
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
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
    autoMigrations = [AutoMigration(from = 4, to = 9, spec = MigrateV4Library::class)]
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
internal class MigrateV4Library : AutoMigrationSpec {
    override fun onPostMigrate(db: SupportSQLiteDatabase) {
        val batchSize = 240
        val cases = "WHEN ? THEN ? ".repeat(batchSize)
        val lastRowIdParameter = 2 * batchSize + 1
        val sql = "UPDATE wallpapers SET uriHash = CASE rowid $cases END WHERE rowid BETWEEN ?1 AND ?$lastRowIdParameter"
        db.compileStatement(sql).use { update ->
            db.query("SELECT rowid, uri FROM wallpapers ORDER BY rowid").use { images ->
                val uri = CharArrayBuffer(256)
                var parameter = 1
                while (images.moveToNext()) {
                    val rowId = images.getLong(0)
                    images.copyStringToBuffer(1, uri)
                    update.bindLong(parameter++, rowId)
                    update.bindLong(parameter++, uri.stringHashCode().toLong())
                    if (parameter == lastRowIdParameter || images.isLast) {
                        update.bindLong(lastRowIdParameter, rowId)
                        update.execute()
                        update.clearBindings()
                        parameter = 1
                    }
                }
            }
        }
    }

    private fun CharArrayBuffer.stringHashCode(): Int {
        var hash = 0
        for (i in 0 until sizeCopied) hash = 31 * hash + data[i].code
        return hash
    }
}
