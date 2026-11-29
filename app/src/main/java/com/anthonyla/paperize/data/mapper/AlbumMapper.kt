package com.anthonyla.paperize.data.mapper

import com.anthonyla.paperize.data.database.relations.AlbumWithDetails
import com.anthonyla.paperize.domain.model.Album

fun AlbumWithDetails.toDomainModel(): Album {
    val wallpapersByFolder = wallpapers.groupBy { it.folderId }
    return Album(
        id = album.id,
        name = album.name,
        coverUri = album.coverUri,
        wallpapers = wallpapersByFolder[null]?.map { it.toDomainModel() } ?: emptyList(),
        folders = folders.map { folder ->
            folder.toDomainModel(wallpapersByFolder[folder.id]?.map { it.toDomainModel() } ?: emptyList())
        }
    )
}
