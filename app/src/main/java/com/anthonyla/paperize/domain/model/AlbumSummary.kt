package com.anthonyla.paperize.domain.model

data class AlbumSummary(
    val id: String,
    val name: String,
    val coverUri: String?,
    val wallpaperCount: Int,
    /** Set when the album is exactly one folder and no loose images. */
    val onlyFolderId: String? = null
)
