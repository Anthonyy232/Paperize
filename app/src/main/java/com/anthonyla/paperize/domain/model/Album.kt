package com.anthonyla.paperize.domain.model

data class Album(
    val id: String,
    val name: String,
    val coverUri: String?,
    val wallpapers: List<Wallpaper>,
    val folders: List<Folder>
)
