package com.anthonyla.paperize.data.repository

object QueueBuilder {
    fun mergeWithExistingQueue(
        existingQueueIds: List<String>,
        allWallpaperIds: List<String>
    ): List<String> {
        val allSet = allWallpaperIds.toHashSet()
        val existingSet = existingQueueIds.toHashSet()
        val existingValid = existingQueueIds.filter { it in allSet }
        val newWallpaperIds = allWallpaperIds.filter { it !in existingSet }
        return existingValid + newWallpaperIds.shuffled()
    }

    /** Earlier ids come back when the emptied queue rebuilds. */
    fun idsAfter(orderedIds: List<String>, pickedId: String): List<String> {
        val index = orderedIds.indexOf(pickedId)
        return if (index < 0) orderedIds else orderedIds.subList(index + 1, orderedIds.size).toList()
    }
}
