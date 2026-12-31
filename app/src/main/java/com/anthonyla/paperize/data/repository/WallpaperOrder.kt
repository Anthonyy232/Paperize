package com.anthonyla.paperize.data.repository

import com.anthonyla.paperize.domain.model.SortOption

internal fun SortOption.wallpaperOrder(): String {
    val column =
        when (this) {
            SortOption.NAME_ASC -> "w.fileName COLLATE LOCALIZED"
            SortOption.NAME_DESC -> "w.fileName COLLATE LOCALIZED DESC"
            SortOption.DATE_ADDED_ASC -> "w.addedAt"
            SortOption.DATE_ADDED_DESC -> "w.addedAt DESC"
            SortOption.DATE_MODIFIED_ASC -> "w.dateModified"
            SortOption.DATE_MODIFIED_DESC -> "w.dateModified DESC"
        }
    return "$column, w.displayOrder, w.id"
}
