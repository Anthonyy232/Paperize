package com.anthonyla.paperize.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.data.database.entities.DisplayedWallpaper
import com.anthonyla.paperize.data.database.entities.WallpaperCurrentEntity
import com.anthonyla.paperize.data.database.entities.WallpaperEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface WallpaperCurrentDao {

    @Query(
        """
        SELECT w.* FROM wallpapers w
        INNER JOIN wallpaper_current wc ON w.id = wc.wallpaperId
        WHERE wc.albumId = :albumId AND wc.screenType = :screenType
        LIMIT 1
    """
    )
    fun getCurrentWallpaperFlow(albumId: String, screenType: ScreenType): Flow<WallpaperEntity?>

    @Query(
        """
        SELECT w.* FROM wallpapers w
        INNER JOIN displayed_wallpapers d ON w.id = d.wallpaperId
        WHERE d.screenType = :screenType
    """
    )
    fun displayedWallpaper(screenType: ScreenType): Flow<WallpaperEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun setDisplayedWallpaper(wallpaper: DisplayedWallpaper)

    @Query("SELECT wallpaperId FROM wallpaper_current WHERE albumId = :albumId AND screenType = :screenType")
    suspend fun currentId(albumId: String, screenType: ScreenType): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertCurrentWallpaper(entity: WallpaperCurrentEntity)
}
