package com.anthonyla.paperize.domain.model

/** A folder without its images. */
data class FolderSummary(
    val id: String,
    val albumId: String,
    val name: String,
    val uri: String
)
