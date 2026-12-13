package com.anthonyla.paperize.data.database.relations

import androidx.room.Embedded
import androidx.room.Relation
import com.anthonyla.paperize.data.database.entities.AlbumEntity
import com.anthonyla.paperize.data.database.entities.FolderEntity
import com.anthonyla.paperize.domain.model.FolderSummary

data class AlbumWithDetails(
    @Embedded
    val album: AlbumEntity,

    val directCount: Int,

    @Relation(
        parentColumn = "id",
        entityColumn = "albumId",
        entity = FolderEntity::class
    )
    val folders: List<FolderSummary>
)
