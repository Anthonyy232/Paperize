package com.anthonyla.paperize.domain.model

data class Wallpaper(
    val id: String,
    val albumId: String,
    val folderId: String? = null,
    val uri: String,
    val fileName: String,
    val dateModified: Long,
    val displayOrder: Int = 0,
    val addedAt: Long = System.currentTimeMillis(),
    /** Part of a wide image that Fill keeps: 0 is its left edge, 1 its right. */
    val horizontalBias: Float = 0.5f
)
