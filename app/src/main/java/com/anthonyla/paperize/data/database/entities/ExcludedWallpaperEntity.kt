package com.anthonyla.paperize.data.database.entities

import androidx.room.Entity
import androidx.room.ForeignKey

/** Folder image the user removed: skipped by rescans, kept whole for a restore. */
@Entity(
    tableName = "excluded_wallpapers",
    primaryKeys = ["folderId", "uri"],
    foreignKeys = [
        ForeignKey(
            entity = FolderEntity::class,
            parentColumns = ["id"],
            childColumns = ["folderId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class ExcludedWallpaperEntity(
    val folderId: String,
    val uri: String,
    val id: String,
    val fileName: String,
    val dateModified: Long,
    val displayOrder: Int,
    val addedAt: Long
)
