package com.anthonyla.paperize.data.repository

import android.database.CharArrayBuffer
import android.database.Cursor
import android.os.Build
import com.anthonyla.paperize.data.database.dao.WallpaperDao
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.source.SourceImage
import java.util.Arrays
import java.util.BitSet
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal inline fun <T> List<T>.hasSortedUniqueUris(uri: (T) -> String) =
    (1 until size).all { uri(this[it - 1]) < uri(this[it]) }

internal class FolderScan(images: List<SourceImage>) {
    private val sorted = if (images.hasSortedUniqueUris { it.uri }) images
        else images.associateByTo(sortedMapOf()) { it.uri }.values.toList()
    private val matched = BitSet(sorted.size)
    private var next = 0

    fun match(uri: String): Boolean {
        val index = sorted.binarySearchBy(uri) { it.uri }
        if (index < 0) return false
        matched.set(index)
        next = index + 1
        return true
    }

    suspend fun findMissing(dao: WallpaperDao, albumId: String, folderId: String): List<String> {
        val missing = mutableListOf<String>()
        val comparison = UriComparison()
        var addedAt = Long.MIN_VALUE
        var order = Long.MIN_VALUE
        var rowId = Long.MIN_VALUE
        while (true) {
            currentCoroutineContext().ensureActive()
            dao.readFolderChunk(albumId, folderId, addedAt, order, rowId, CHUNK_SIZE).use { cursor ->
                while (cursor.moveToNext()) {
                    if (next < sorted.size && comparison.matches(cursor, sorted[next].uri)) {
                        matched.set(next++)
                    } else {
                        val uri = cursor.getString(0)
                        if (!match(uri)) missing.add(uri)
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

internal class UriComparison {
    private val stored = CharArrayBuffer(256)
    private var expected = CharArray(stored.data.size)

    fun matches(cursor: Cursor, uri: String): Boolean {
        cursor.copyStringToBuffer(0, stored)
        if (stored.sizeCopied != uri.length) return false
        if (expected.size < uri.length) expected = CharArray(uri.length)
        uri.toCharArray(expected)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return Arrays.equals(stored.data, 0, uri.length, expected, 0, uri.length)
        }
        for (i in uri.indices) if (stored.data[i] != expected[i]) return false
        return true
    }
}
