package com.anthonyla.paperize.data.database.entities

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.anthonyla.paperize.core.ScreenType

@Entity(
    tableName = "wallpaper_history",
    foreignKeys = [
        ForeignKey(
            entity = WallpaperEntity::class,
            parentColumns = ["id"],
            childColumns = ["wallpaperId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["albumId", "screenType"]), Index(value = ["wallpaperId"])]
)
data class WallpaperHistoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val albumId: String,

    val screenType: ScreenType,

    val wallpaperId: String
)
