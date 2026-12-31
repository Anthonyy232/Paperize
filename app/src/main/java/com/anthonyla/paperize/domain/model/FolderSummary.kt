package com.anthonyla.paperize.domain.model

data class FolderSummary(
    val id: String,
    val albumId: String,
    val name: String,
    val uri: String,
    val coverUri: String? = null,
    val addedAt: Long = 0,
)
