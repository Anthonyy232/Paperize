package com.anthonyla.paperize.presentation.screens.album_view

import androidx.lifecycle.SavedStateHandle
import androidx.navigation.toRoute
import com.anthonyla.paperize.R
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.usecase.ImportWallpapersUseCase
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.presentation.ViewModelTestRule
import com.anthonyla.paperize.presentation.common.ImportProgress
import com.anthonyla.paperize.presentation.common.navigation.AlbumRoute
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AlbumViewViewModelTest {
    private val albums = mockk<AlbumRepository>()
    private val imports = mockk<ImportWallpapersUseCase>()
    private val coordinator = mockk<SettingsCoordinator>()
    private lateinit var viewModel: AlbumViewViewModel

    @get:Rule val viewModelRule = ViewModelTestRule()

    @Before
    fun setUp() {
        val savedState = SavedStateHandle()
        mockkStatic("androidx.navigation.SavedStateHandleKt")
        every { savedState.toRoute<AlbumRoute>() } returns AlbumRoute("album")
        viewModel = AlbumViewViewModel(savedState, albums, imports, coordinator)
        viewModelRule.store.put("album", viewModel)
    }

    @Test
    fun `failed import restores idle and shows a retry message`() = runTest {
        coEvery { imports.addImages(any(), any(), any()) } throws IllegalStateException("Disk full")
        viewModel.addWallpapers(listOf("image"))
        advanceUntilIdle()
        assertEquals(ImportProgress.Idle, viewModel.importProgress.value)
        assertEquals(R.string.import_failed, viewModel.message.value)
    }

    @Test
    fun `a second import is ignored while one runs and cancellation restores idle silently`() = runTest {
        coEvery { imports.addImages(any(), any(), any()) } coAnswers { awaitCancellation() }
        viewModel.addWallpapers(listOf("image"))
        viewModel.addFolder("folder")
        runCurrent()
        viewModel.cancelImport()
        advanceUntilIdle()
        assertEquals(ImportProgress.Idle, viewModel.importProgress.value)
        assertNull(viewModel.message.value)
        coVerify(exactly = 1) { imports.addImages(any(), any(), any()) }
        coVerify(exactly = 0) { imports.addFolder(any(), any(), any(), any()) }
    }

    @Test
    fun `cancelling before import starts also restores idle`() = runTest {
        viewModel.addWallpapers(listOf("image"))
        viewModel.cancelImport()
        advanceUntilIdle()
        assertEquals(ImportProgress.Idle, viewModel.importProgress.value)
        assertNull(viewModel.message.value)
    }

    @Test
    fun `navigation waits for deletion and ignores duplicate requests`() = runTest {
        val completion = CompletableDeferred<Unit>()
        coEvery { coordinator.deleteAlbum("album") } coAnswers { completion.await() }
        viewModel.deleteAlbum()
        runCurrent()
        assertTrue(viewModel.isDeleting.value)
        assertFalse(viewModel.albumDeleted.value)
        viewModel.deleteAlbum()
        completion.complete(Unit)
        advanceUntilIdle()
        assertTrue(viewModel.albumDeleted.value)
        assertFalse(viewModel.isDeleting.value)
        coVerify(exactly = 1) { coordinator.deleteAlbum("album") }
    }

    @Test
    fun `a pending select all cannot replace a later user selection`() = runTest {
        val ids = CompletableDeferred<Set<String>>()
        coEvery { albums.getDirectWallpaperIds("album") } coAnswers { ids.await() }
        viewModel.toggleWallpaperSelection("first")
        viewModel.selectAll()
        runCurrent()
        viewModel.clearSelection()
        viewModel.toggleWallpaperSelection("second")
        ids.complete(setOf("first", "second"))
        advanceUntilIdle()
        assertEquals(setOf("second"), viewModel.selectedWallpapers.value)
        assertNull(viewModel.message.value)
    }

    @Test
    fun `changing a bulk selection deletes only the final snapshot`() = runTest {
        val originals = (0..600).mapTo(mutableSetOf()) { "image-$it" }
        coEvery { albums.getDirectWallpaperIds("album") } returns originals
        viewModel.selectAll()
        advanceUntilIdle()
        val all = viewModel.selectedWallpapers.value
        for (id in listOf("image-1", "image-2", "image-1", "later", "extra", "extra")) {
            viewModel.toggleWallpaperSelection(id)
        }
        val expected = originals - "image-2" + "later"
        val selected = viewModel.selectedWallpapers.value
        assertEquals(originals, all)
        assertEquals(expected, selected)
        assertEquals(expected, selected.toList().toSet())
        coEvery { albums.removeWallpapersFromAlbum("album", expected) } just Runs
        viewModel.deleteSelected()
        advanceUntilIdle()
        coVerify(exactly = 1) { albums.removeWallpapersFromAlbum("album", expected) }
        assertTrue(viewModel.selectedWallpapers.value.isEmpty())
        assertEquals(expected, selected)
    }

    @Test
    fun `partial removal keeps failed items selected`() = runTest {
        viewModel.toggleWallpaperSelection("wallpaper")
        viewModel.toggleFolderSelection("folder")
        coEvery { albums.removeWallpapersFromAlbum("album", setOf("wallpaper")) } just Runs
        coEvery { albums.removeFoldersFromAlbum("album", setOf("folder")) } throws IllegalStateException()
        viewModel.deleteSelected()
        advanceUntilIdle()
        assertTrue(viewModel.selectedWallpapers.value.isEmpty())
        assertEquals(setOf("folder"), viewModel.selectedFolders.value)
        assertEquals(R.string.delete_items_failed, viewModel.message.value)
    }
}
