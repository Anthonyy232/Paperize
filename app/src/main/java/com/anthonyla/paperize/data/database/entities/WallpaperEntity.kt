package com.anthonyla.paperize.data.database.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "wallpapers",
    foreignKeys =
        [
            ForeignKey(
                entity = AlbumEntity::class,
                parentColumns = ["id"],
                childColumns = ["albumId"],
                onDelete = ForeignKey.CASCADE,
            ),
            ForeignKey(
                entity = FolderEntity::class,
                parentColumns = ["id"],
                childColumns = ["folderId"],
                onDelete = ForeignKey.CASCADE,
            ),
        ],
    indices =
        [
            Index(value = ["albumId", "displayOrder", "id"]),
            Index(value = ["folderId", "albumId", "addedAt", "displayOrder"]),
            Index(value = ["uriHash"]),
        ],
)
data class WallpaperEntity(
    @PrimaryKey val id: String,
    val albumId: String,
    val folderId: String?,
    val uri: String,
    val fileName: String,
    val dateModified: Long,
    val displayOrder: Int,
    val addedAt: Long,
    @ColumnInfo(defaultValue = "0.5") val horizontalBias: Float = 0.5f,
    @ColumnInfo(defaultValue = "0.5") val verticalBias: Float = 0.5f,
    @ColumnInfo(defaultValue = "1.0") val zoom: Float = 1f,
) {
    var uriHash: Int = uri.hashCode()
}
