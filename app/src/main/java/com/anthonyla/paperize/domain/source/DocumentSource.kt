package com.anthonyla.paperize.domain.source

import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.model.newLibraryId

data class SourceImage(val uri: String, val name: String, val modifiedAt: Long) {
    fun toWallpaper(albumId: String, folderId: String? = null) =
        Wallpaper(
            id = newLibraryId(),
            albumId = albumId,
            folderId = folderId,
            uri = uri,
            fileName = name,
            dateModified = modifiedAt,
        )
}

data class ChildDirectory(val uri: String, val name: String)

data class SourceFolder(val name: String, val images: List<SourceImage>)

interface DocumentSource {
    fun retainReadPermission(uri: String)

    suspend fun readImage(uri: String): SourceImage

    suspend fun childDirectories(uri: String): List<ChildDirectory>

    fun directoryKey(uri: String): String

    suspend fun readFolder(uri: String, onProgress: (Int) -> Unit = {}): SourceFolder

    suspend fun scanFolder(uri: String, onProgress: (Int) -> Unit = {}): List<SourceImage>

    suspend fun isMissing(uri: String, isTree: Boolean = false): Boolean
}
