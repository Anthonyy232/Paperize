package com.anthonyla.paperize.presentation.common

import android.net.Uri
import com.anthonyla.paperize.domain.model.FolderSummary
import com.anthonyla.paperize.domain.model.Wallpaper

val FolderSummary.displayName: String
    get() = decodedLastSegment(name)

val Wallpaper.displayFileName: String
    get() =
        if (fileName == uri.substringAfterLast('/')) decodedLastSegment(fileName) else fileName.substringAfterLast('/')

private fun decodedLastSegment(encoded: String): String =
    Uri.decode(encoded).let { decoded ->
        decoded.substringAfterLast('/', decoded.substringAfterLast(':', decoded))
    }
