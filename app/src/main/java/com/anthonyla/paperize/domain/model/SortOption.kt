package com.anthonyla.paperize.domain.model

enum class SortOption {
    NAME_ASC,
    NAME_DESC,
    DATE_ADDED_ASC,
    DATE_ADDED_DESC,
    DATE_MODIFIED_ASC,
    DATE_MODIFIED_DESC;

    val folderComparator: Comparator<FolderSummary>
        get() =
            when (this) {
                NAME_ASC -> compareBy(String.CASE_INSENSITIVE_ORDER, FolderSummary::name)
                NAME_DESC -> compareByDescending(String.CASE_INSENSITIVE_ORDER, FolderSummary::name)
                DATE_ADDED_ASC,
                DATE_MODIFIED_ASC -> compareBy(FolderSummary::addedAt)
                DATE_ADDED_DESC,
                DATE_MODIFIED_DESC -> compareByDescending(FolderSummary::addedAt)
            }
}
