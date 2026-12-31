package com.anthonyla.paperize.data.mapper

import com.anthonyla.paperize.data.database.entities.FolderEntity
import com.anthonyla.paperize.domain.model.Folder

fun Folder.toEntity(): FolderEntity =
    FolderEntity(
        id = id,
        albumId = albumId,
        name = name,
        uri = uri,
        coverUri = coverUri,
        addedAt = addedAt,
    )
