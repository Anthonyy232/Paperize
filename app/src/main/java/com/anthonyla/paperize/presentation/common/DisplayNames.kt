package com.anthonyla.paperize.presentation.common

import android.net.Uri
import com.anthonyla.paperize.domain.model.Folder
import com.anthonyla.paperize.domain.model.Wallpaper

val Folder.displayName: String
    get() = decodedLastSegment(name)

val Wallpaper.displayFileName: String
    get() = decodedLastSegment(fileName)

private fun decodedLastSegment(encoded: String): String = Uri.decode(encoded).let { decoded ->
    decoded.substringAfterLast('/', decoded.substringAfterLast(':', decoded))
}
