package com.anthonyla.paperize.domain.model

/** A folder without its images, for work that only needs to find it. */
data class FolderSummary(
    val id: String,
    val albumId: String,
    val name: String,
    val uri: String
)
