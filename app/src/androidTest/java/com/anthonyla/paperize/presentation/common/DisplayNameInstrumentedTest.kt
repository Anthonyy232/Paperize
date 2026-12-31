package com.anthonyla.paperize.presentation.common

import com.anthonyla.paperize.domain.model.FolderSummary
import com.anthonyla.paperize.testWallpaper
import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayNameInstrumentedTest {
    @Test
    fun displayNamesFromProvidersKeepLiteralPercentEscapes() {
        val name = "summer%20trip.jpg"
        val photo = testWallpaper(uri = "content://gallery/image/123").copy(fileName = name)
        assertEquals(name, photo.displayFileName)
    }

    @Test
    fun documentNamesDecodeEscapesAndPreserveLiteralPlusSigns() {
        mapOf(
                "primary%3APictures%2FSummer%20%2B%20Sun.jpg" to "Summer + Sun.jpg",
                "primary%3APictures" to "Pictures",
                "Pictures/Summer+Sun.jpg" to "Summer+Sun.jpg",
                "" to "",
            )
            .forEach { (stored, displayed) ->
                assertEquals(displayed, FolderSummary("folder", "album", stored, "uri").displayName)
                assertEquals(
                    displayed,
                    testWallpaper(uri = "content://test/document/$stored").copy(fileName = stored).displayFileName,
                )
            }
    }
}
