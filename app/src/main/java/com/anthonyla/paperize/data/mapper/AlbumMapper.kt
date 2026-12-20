package com.anthonyla.paperize.data.mapper

import com.anthonyla.paperize.data.database.relations.AlbumWithDetails
import com.anthonyla.paperize.domain.model.Album
import com.anthonyla.paperize.domain.model.SortOption

fun AlbumWithDetails.toDomainModel(sort: SortOption) =
    Album(album.id, album.name, album.coverUri, folders.sortedWith(sort.folderComparator))
