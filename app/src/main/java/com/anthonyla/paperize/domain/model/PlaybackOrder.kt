package com.anthonyla.paperize.domain.model

sealed interface PlaybackOrder {
    data object Album : PlaybackOrder
    data object Shuffle : PlaybackOrder
    data class Sorted(val option: SortOption) : PlaybackOrder
}
