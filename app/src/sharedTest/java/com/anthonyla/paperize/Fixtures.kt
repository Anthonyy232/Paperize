package com.anthonyla.paperize

import com.anthonyla.paperize.domain.model.Album
import com.anthonyla.paperize.domain.model.AlbumSummary
import com.anthonyla.paperize.domain.model.Folder
import com.anthonyla.paperize.domain.model.Wallpaper

fun testAlbum(id: String) =
    Album(id = id, name = "", coverUri = null, wallpapers = emptyList(), folders = emptyList())

fun testAlbumSummary(id: String, name: String = "") = AlbumSummary(
    id = id, name = name, coverUri = null, wallpaperCount = 0
)

fun testFolder(id: String = "", albumId: String = "") =
    Folder(id = id, albumId = albumId, name = "", uri = "", coverUri = null)

fun testWallpaper(
    id: String = "",
    albumId: String = "",
    uri: String = "",
    fileName: String = "",
    folderId: String? = null,
    displayOrder: Int = 0
) = Wallpaper(
    id = id, albumId = albumId, folderId = folderId, uri = uri, fileName = fileName, dateModified = 0L, displayOrder = displayOrder
)
