package com.anthonyla.paperize.presentation

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShareIntentInstrumentedTest {
    private val first = Uri.parse("content://gallery/1")
    private val second = Uri.parse("content://gallery/2")

    @Test
    fun acceptsSingleAndMultipleStreamsInGalleryOrder() {
        val single = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, first)
        assertEquals(listOf(first), single.sharedImageUris("private"))
        val multiple =
            Intent(Intent.ACTION_SEND_MULTIPLE)
                .setType("image/*")
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(second, first, second))
        assertEquals(listOf(second, first), multiple.sharedImageUris("private"))
    }

    @Test
    fun acceptsClipOnlySharesWithoutFollowingNestedIntents() {
        val share = Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/png")
        share.clipData = ClipData.newRawUri(null, first).apply { addItem(ClipData.Item(second)) }
        assertEquals(listOf(first, second), share.sharedImageUris("private"))
        share.clipData = ClipData.newIntent(null, Intent(Intent.ACTION_VIEW, first))
        assertTrue(share.sharedImageUris("private").isEmpty())
    }

    @Test
    fun rejectsExplicitLaunchesOutsideTheImageShareContract() {
        val share = Intent(Intent.ACTION_VIEW).setType("image/png").putExtra(Intent.EXTRA_STREAM, first)
        assertTrue(share.sharedImageUris("private").isEmpty())
        share.action = Intent.ACTION_SEND
        share.type = "text/plain"
        assertTrue(share.sharedImageUris("private").isEmpty())
        share.type = "image/*"
        share.putExtra(Intent.EXTRA_STREAM, "not a URI")
        assertTrue(share.sharedImageUris("private").isEmpty())
    }

    @Test
    fun rejectsPrivateOrNonContentUrisEvenInMixedBatches() {
        for (unsafe in
            listOf("file:///data/private", "https://example.org", "content://private/a", "content://0@private/a")) {
            val share =
                Intent(Intent.ACTION_SEND_MULTIPLE)
                    .setType("image/*")
                    .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(first, Uri.parse(unsafe)))
            assertTrue(unsafe, share.sharedImageUris("private").isEmpty())
        }
    }
}
