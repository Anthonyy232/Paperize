package com.anthonyla.paperize.presentation

import android.net.Uri
import com.anthonyla.paperize.data.source.SharedImages
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ShareViewModelTest {
    @get:Rule val rule = ViewModelTestRule()
    private val images = mockk<SharedImages>()
    private val sources = listOf(mockk<Uri>())

    @Test
    fun `only the first album tap imports and completion waits for the write`() = runTest {
        val saved = CompletableDeferred<Unit>()
        coEvery { images.importInto(any(), any(), any()) } coAnswers { saved.await() }
        val model = ShareViewModel(mockk(relaxed = true), mockk(relaxed = true), images)
        model.importInto("selected", sources)
        model.importInto("other", sources)
        runCurrent()
        assertNull(model.result)
        saved.complete(Unit)
        advanceUntilIdle()
        assertTrue(model.result?.isSuccess == true)
        coVerify(exactly = 1) { images.importInto("selected", sources, any()) }
        coVerify(exactly = 0) { images.importInto("other", any(), any()) }
    }

    @Test
    fun `cancel stops the active copy without reporting failure`() = runTest {
        var stopped = false
        coEvery { images.importInto(any(), any(), any()) } coAnswers
            {
                try {
                    awaitCancellation()
                } finally {
                    stopped = true
                }
            }
        val model = ShareViewModel(mockk(relaxed = true), mockk(relaxed = true), images)
        model.importInto("selected", sources)
        runCurrent()
        model.cancelImport()
        advanceUntilIdle()
        assertTrue(stopped)
        assertNull(model.result)
    }
}
