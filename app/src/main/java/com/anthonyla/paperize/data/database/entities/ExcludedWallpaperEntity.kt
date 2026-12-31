package com.anthonyla.paperize.data.database.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey

@Entity(
    tableName = "excluded_wallpapers",
    primaryKeys = ["folderId", "uri"],
    foreignKeys =
        [
            ForeignKey(
                entity = FolderEntity::class,
                parentColumns = ["id"],
                childColumns = ["folderId"],
                onDelete = ForeignKey.CASCADE,
            )
        ],
)
data class ExcludedWallpaperEntity(
    val folderId: String,
    val uri: String,
    val id: String,
    val fileName: String,
    val dateModified: Long,
    val displayOrder: Int,
    val addedAt: Long,
    @ColumnInfo(defaultValue = "0.5") val horizontalBias: Float = 0.5f,
    @ColumnInfo(defaultValue = "0.5") val verticalBias: Float = 0.5f,
    @ColumnInfo(defaultValue = "1.0") val zoom: Float = 1f,
)
