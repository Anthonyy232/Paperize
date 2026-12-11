package com.anthonyla.paperize.domain.source

data class SourceImage(val uri: String, val name: String, val modifiedAt: Long)
data class SourceFolder(val name: String, val images: List<SourceImage>)
data class SourceSubfolder(val uri: String, val name: String)

interface DocumentSource {
    suspend fun retainReadPermission(uri: String)
    suspend fun readImage(uri: String): SourceImage
    suspend fun readFolder(uri: String, onProgress: (Int) -> Unit = {}): SourceFolder
    /** Direct children only; each uri reads through the access kept for [uri]. */
    suspend fun readSubfolders(uri: String): List<SourceSubfolder>
    suspend fun isMissing(uri: String, isTree: Boolean = false): Boolean
}
