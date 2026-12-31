package com.anthonyla.paperize.data.repository

import android.database.CharArrayBuffer
import android.database.Cursor
import android.os.Build
import com.anthonyla.paperize.data.database.dao.WallpaperDao
import com.anthonyla.paperize.domain.model.SortOption
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.source.SourceImage
import java.util.Arrays
import java.util.BitSet
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal inline fun <T> List<T>.hasSortedUniqueUris(uri: (T) -> String) =
    (1 until size).all { uri(this[it - 1]) < uri(this[it]) }

internal class FolderScan(images: List<SourceImage>) {
    private val sorted =
        if (images.hasSortedUniqueUris { it.uri }) images
        else images.associateByTo(sortedMapOf()) { it.uri }.values.toList()
    private val matched = BitSet(sorted.size)
    private var namesChanged = false
    private var datesChanged = false

    fun affects(order: SortOption) =
        when (order) {
            SortOption.NAME_ASC,
            SortOption.NAME_DESC -> namesChanged
            SortOption.DATE_MODIFIED_ASC,
            SortOption.DATE_MODIFIED_DESC -> datesChanged
            SortOption.DATE_ADDED_ASC,
            SortOption.DATE_ADDED_DESC -> false
        }

    private fun indexOf(uri: String) = sorted.binarySearchBy(uri) { it.uri }

    fun matchExcluded(uri: String): Boolean {
        val index = indexOf(uri)
        if (index < 0) return false
        matched.set(index)
        return true
    }

    suspend fun reconcile(dao: WallpaperDao, albumId: String, folderId: String): List<String> {
        val missing = mutableListOf<String>()
        val comparison = CursorTextComparison()
        var next = 0
        var addedAt = Long.MIN_VALUE
        var order = Long.MIN_VALUE
        var rowId = Long.MIN_VALUE
        while (true) {
            currentCoroutineContext().ensureActive()
            dao.readFolderChunk(albumId, folderId, addedAt, order, rowId, CHUNK_SIZE).use { cursor ->
                while (cursor.moveToNext()) {
                    if (next >= sorted.size || !comparison.matches(cursor, 0, sorted[next].uri)) {
                        val uri = cursor.getString(0)
                        val index = indexOf(uri)
                        if (index < 0) {
                            missing.add(uri)
                            continue
                        }
                        next = index
                    }
                    matched.set(next)
                    val image = sorted[next++]
                    val renamed = !comparison.matches(cursor, 4, image.name)
                    val modified = cursor.getLong(5) != image.modifiedAt
                    if (renamed || modified) {
                        dao.updateFolderImageMetadata(cursor.getLong(3), image.name, image.modifiedAt)
                        namesChanged = namesChanged || renamed
                        datesChanged = datesChanged || modified
                    }
                }
                if (cursor.count < CHUNK_SIZE) return missing
                cursor.moveToLast()
                addedAt = cursor.getLong(1)
                order = cursor.getLong(2)
                rowId = cursor.getLong(3)
            }
        }
    }

    fun additions(albumId: String, folderId: String): List<Wallpaper> = buildList {
        var index = matched.nextClearBit(0)
        while (index < sorted.size) {
            add(sorted[index].toWallpaper(albumId, folderId))
            index = matched.nextClearBit(index + 1)
        }
    }

    private companion object {
        const val CHUNK_SIZE = 2048
    }
}

internal class CursorTextComparison {
    private val stored = CharArrayBuffer(256)
    private var expected = CharArray(stored.data.size)

    fun matches(cursor: Cursor, column: Int, value: String): Boolean {
        cursor.copyStringToBuffer(column, stored)
        if (stored.sizeCopied != value.length) return false
        if (expected.size < value.length) expected = CharArray(value.length)
        value.toCharArray(expected)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return Arrays.equals(stored.data, 0, value.length, expected, 0, value.length)
        }
        for (i in value.indices) if (stored.data[i] != expected[i]) return false
        return true
    }
}
