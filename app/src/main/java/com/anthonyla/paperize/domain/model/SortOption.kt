package com.anthonyla.paperize.domain.model

enum class SortOption {
    NAME_ASC,
    NAME_DESC,
    DATE_ADDED_ASC,
    DATE_ADDED_DESC,
    DATE_MODIFIED_ASC,
    DATE_MODIFIED_DESC;

    val wallpaperComparator: Comparator<Wallpaper>
        get() = comparator(Wallpaper::fileName, Wallpaper::addedAt, Wallpaper::dateModified)

    val folderComparator: Comparator<Folder>
        get() = comparator(Folder::name, Folder::addedAt, Folder::addedAt)

    private fun <T> comparator(name: (T) -> String, addedAt: (T) -> Long, dateModified: (T) -> Long): Comparator<T> =
        when (this) {
            NAME_ASC -> compareBy { name(it).lowercase() }
            NAME_DESC -> compareByDescending { name(it).lowercase() }
            DATE_ADDED_ASC -> compareBy(addedAt)
            DATE_ADDED_DESC -> compareByDescending(addedAt)
            DATE_MODIFIED_ASC -> compareBy(dateModified)
            DATE_MODIFIED_DESC -> compareByDescending(dateModified)
        }
}
