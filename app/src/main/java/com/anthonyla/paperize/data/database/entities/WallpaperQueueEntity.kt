package com.anthonyla.paperize.data.database.entities

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.anthonyla.paperize.core.ScreenType

@Entity(
    tableName = "wallpaper_queue",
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
    indices =
        [
            Index(value = ["albumId", "screenType", "queuePosition"]),
            Index(value = ["wallpaperId"]),
        ],
)
data class WallpaperQueueEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val albumId: String,
    val wallpaperId: String,
    val screenType: ScreenType,
    val queuePosition: Long,
)

@Entity(
    tableName = "ordered_queue",
    primaryKeys = ["albumId", "screenType"],
    foreignKeys =
        [
            ForeignKey(
                entity = AlbumEntity::class,
                parentColumns = ["id"],
                childColumns = ["albumId"],
                onDelete = ForeignKey.CASCADE,
            )
        ],
)
data class OrderedQueuePosition(
    val albumId: String,
    val screenType: ScreenType,
    val displayOrder: Long = Long.MIN_VALUE,
    val wallpaperId: String = "",
)

@Entity(
    tableName = "ordered_queue_skip",
    primaryKeys = ["albumId", "screenType", "wallpaperId"],
    foreignKeys =
        [
            ForeignKey(
                entity = OrderedQueuePosition::class,
                parentColumns = ["albumId", "screenType"],
                childColumns = ["albumId", "screenType"],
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
data class OrderedQueueSkip(
    val albumId: String,
    val screenType: ScreenType,
    val wallpaperId: String,
)

@Entity(
    tableName = "queue_policy",
    primaryKeys = ["albumId", "screenType"],
    foreignKeys =
        [
            ForeignKey(
                entity = AlbumEntity::class,
                parentColumns = ["id"],
                childColumns = ["albumId"],
                onDelete = ForeignKey.CASCADE,
            )
        ],
)
data class QueuePolicy(
    val albumId: String,
    val screenType: ScreenType,
    val policy: String,
)
