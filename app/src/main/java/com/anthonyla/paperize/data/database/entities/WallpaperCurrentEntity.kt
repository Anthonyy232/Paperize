package com.anthonyla.paperize.data.database.entities

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import com.anthonyla.paperize.core.ScreenType

@Entity(
    tableName = "wallpaper_current",
    primaryKeys = ["albumId", "screenType"],
    foreignKeys =
        [
            ForeignKey(
                entity = AlbumEntity::class,
                parentColumns = ["id"],
                childColumns = ["albumId"],
                onDelete = ForeignKey.CASCADE,
            ),
            ForeignKey(
                entity = WallpaperEntity::class,
                parentColumns = ["id"],
                childColumns = ["wallpaperId"],
                onDelete = ForeignKey.CASCADE,
            ),
        ],
    indices = [Index(value = ["wallpaperId"])],
)
data class WallpaperCurrentEntity(
    val albumId: String,
    val screenType: ScreenType,
    val wallpaperId: String,
)

@Entity(
    tableName = "displayed_wallpapers",
    primaryKeys = ["screenType"],
    foreignKeys =
        [
            ForeignKey(
                entity = WallpaperEntity::class,
                parentColumns = ["id"],
                childColumns = ["wallpaperId"],
                onDelete = ForeignKey.CASCADE,
            )
        ],
    indices = [Index(value = ["wallpaperId"])],
)
data class DisplayedWallpaper(val screenType: ScreenType, val wallpaperId: String)
