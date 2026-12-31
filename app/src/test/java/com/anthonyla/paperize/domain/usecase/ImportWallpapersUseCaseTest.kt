package com.anthonyla.paperize.domain.usecase

import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.source.DocumentSource
import com.anthonyla.paperize.domain.source.SourceFolder
import com.anthonyla.paperize.domain.source.SourceImage
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportWallpapersUseCaseTest {
    private val documents = mockk<DocumentSource>()
    private val repository = mockk<AlbumRepository>()
    private val useCase = ImportWallpapersUseCase(documents, repository)

    @Test
    fun `permission failure on one image saves nothing from the selection`() = runTest {
        coEvery { documents.retainReadPermission("ok") } just Runs
        coEvery { documents.readImage("ok") } returns SourceImage("ok", "photo.jpg", 42L)
        coEvery { documents.retainReadPermission("blocked") } throws SecurityException("No grant")
        assertTrue(
            runCatching { useCase.addImages("album", listOf("ok", "blocked")) { _, _ -> } }.exceptionOrNull()
                is SecurityException
        )
        coVerify(exactly = 0) { repository.addWallpapersToAlbum(any(), any(), any()) }
    }

    @Test
    fun `folder import keeps metadata and assigns membership`() = runTest {
        coEvery { documents.retainReadPermission("tree") } just Runs
        coEvery { repository.matchingFolderUri("album", "tree") } returns null
        coEvery { documents.readFolder("tree", any()) } returns
            SourceFolder("Photos", listOf(SourceImage("image", "photo.png", 42L)))
        coEvery { repository.addFolderToAlbum(any(), any()) } returns true
        assertTrue(useCase.addFolder("album", "tree", {}, { _, _ -> }))
        coVerify {
            repository.addFolderToAlbum(
                match { folder ->
                    folder.albumId == "album" &&
                        folder.name == "Photos" &&
                        folder.wallpapers.single().let {
                            it.folderId == folder.id &&
                                it.albumId == "album" &&
                                it.dateModified == 42L &&
                                it.fileName == "photo.png"
                        }
                },
                any(),
            )
        }
    }

    @Test
    fun `existing folder restores access without rescanning`() = runTest {
        coEvery { documents.retainReadPermission("tree") } just Runs
        coEvery { repository.matchingFolderUri("album", "tree") } returns "tree"
        assertFalse(useCase.addFolder("album", "tree", {}, { _, _ -> }))
        coVerify { documents.retainReadPermission("tree") }
        coVerify(exactly = 0) { documents.readFolder(any(), any()) }
    }

    @Test
    fun `reselecting only known photos renews grants without reading metadata or starting a write`() = runTest {
        coEvery { documents.retainReadPermission("old") } just Runs
        coEvery { repository.newDirectUris("album", listOf("old")) } returns emptySet()
        assertFalse(useCase.addImages("album", listOf("old", "old")) { _, _ -> })
        coVerify(exactly = 1) { documents.retainReadPermission("old") }
        coVerify(exactly = 0) { documents.readImage(any()) }
        coVerify(exactly = 0) { repository.addWallpapersToAlbum(any(), any(), any()) }
    }

    @Test
    fun `repeat selections renew grants but read metadata only for new images`() = runTest {
        coEvery { documents.retainReadPermission(any()) } just Runs
        coEvery { repository.newDirectUris("album", listOf("old", "new")) } returns setOf("new")
        coEvery { documents.readImage("new") } returns SourceImage("new", "photo.png", 42L)
        coEvery { repository.addWallpapersToAlbum("album", any(), any()) } returns 1
        assertTrue(useCase.addImages("album", listOf("old", "new", "old", "new")) { _, _ -> })
        coVerify(exactly = 1) { documents.retainReadPermission("old") }
        coVerify(exactly = 1) { documents.retainReadPermission("new") }
        coVerify(exactly = 1) { documents.readImage("new") }
        coVerify(exactly = 0) { documents.readImage("old") }
        coVerify { repository.addWallpapersToAlbum("album", match { it.single().uri == "new" }, any()) }
    }
}
