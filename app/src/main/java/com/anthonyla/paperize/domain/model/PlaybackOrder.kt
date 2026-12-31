package com.anthonyla.paperize.domain.model

sealed interface PlaybackOrder {
    data object Album : PlaybackOrder

    sealed interface Shuffled : PlaybackOrder

    data object Shuffle : Shuffled

    data object SingleScreenShuffle : Shuffled

    data class Sorted(val option: SortOption) : PlaybackOrder
}
