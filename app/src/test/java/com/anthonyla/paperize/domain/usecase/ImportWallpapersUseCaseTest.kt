package com.anthonyla.paperize.domain.usecase

import com.anthonyla.paperize.domain.model.FolderSummary
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.source.DocumentSource
import com.anthonyla.paperize.domain.source.SourceFolder
import com.anthonyla.paperize.domain.source.SourceImage
import com.anthonyla.paperize.domain.source.SourceSubfolder
import com.anthonyla.paperize.testAlbumSummary
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportWallpapersUseCaseTest {
    private val documents = mockk<DocumentSource>()
    private val repository = mockk<AlbumRepository>()
    private val useCase = ImportWallpapersUseCase(documents, repository)

    @Test fun `permission failure on one image saves nothing from the selection`() = runTest {
        coEvery { documents.retainReadPermission("ok") } just Runs
        coEvery { documents.readImage("ok") } returns SourceImage("ok", "photo.jpg", 42L)
        coEvery { documents.retainReadPermission("blocked") } throws SecurityException("No grant")
        assertTrue(runCatching { useCase.addImages("album", listOf("ok", "blocked")) { _, _ -> } }.exceptionOrNull() is SecurityException)
        coVerify(exactly = 0) { repository.addWallpapersToAlbum(any(), any(), any()) }
    }

    @Test fun `folder import keeps metadata and assigns membership`() = runTest {
        coEvery { documents.retainReadPermission("tree") } just Runs
        coEvery { repository.getFolderSummaries("album") } returns emptyList()
        coEvery { documents.readFolder("tree", any()) } returns SourceFolder("Photos", listOf(SourceImage("image", "photo.png", 42L)))
        coEvery { repository.addFolderToAlbum(any(), any(), any()) } returns true
        assertTrue(useCase.addFolder("album", "tree", {}, { _, _ -> }))
        coVerify { repository.addFolderToAlbum("album", match { folder ->
            folder.name == "Photos" && folder.wallpapers.single().let {
                it.folderId == folder.id && it.albumId == "album" &&
                    it.dateModified == 42L && it.fileName == "photo.png"
            }
        }, any()) }
    }

    @Test fun `existing folder restores access without rescanning`() = runTest {
        coEvery { documents.retainReadPermission("tree") } just Runs
        coEvery { repository.getFolderSummaries("album") } returns listOf(FolderSummary("folder", "album", "Photos", "tree"))
        assertFalse(useCase.addFolder("album", "tree", {}, { _, _ -> }))
        coVerify { documents.retainReadPermission("tree") }
        coVerify(exactly = 0) { documents.readFolder(any(), any()) }
    }

    @Test fun `subfolders become albums unless empty, already added or named like an album`() = runTest {
        coEvery { documents.retainReadPermission("tree") } just Runs
        coEvery { repository.getAlbumSummariesFlow() } returns flowOf(listOf(testAlbumSummary("album", "Nature")))
        coEvery { repository.getFolderSummaries("album") } returns listOf(FolderSummary("folder", "album", "Old", "tree/old"))
        coEvery { documents.readSubfolders("tree") } returns listOf(
            SourceSubfolder("tree/old", "Renamed"), SourceSubfolder("tree/nature", "nature"),
            SourceSubfolder("tree/empty", "Empty"), SourceSubfolder("tree/city", "City"),
            SourceSubfolder("tree/city-copy", "CITY"), SourceSubfolder("tree/space", "Space")
        )
        coEvery { documents.readFolder("tree/empty", any()) } returns SourceFolder("Empty", emptyList())
        coEvery { documents.readFolder("tree/city", any()) } coAnswers {
            secondArg<(Int) -> Unit>()(2)
            SourceFolder("City", listOf(SourceImage("city-1", "1.png", 1L), SourceImage("city-2", "2.png", 2L)))
        }
        coEvery { documents.readFolder("tree/space", any()) } coAnswers {
            secondArg<(Int) -> Unit>()(1)
            SourceFolder("Space", listOf(SourceImage("space-1", "1.png", 3L)))
        }
        coEvery { repository.addFolderAlbums(any(), any()) } just Runs
        val scanned = mutableListOf<Int>()

        assertTrue(useCase.addSubfolderAlbums("tree", scanned::add) { _, _ -> })

        assertEquals(listOf(2, 3), scanned)
        coVerify { repository.addFolderAlbums(match { folders ->
            folders.map { it.name to it.uri } == listOf("City" to "tree/city", "Space" to "tree/space") &&
                folders.map { it.albumId }.distinct().size == 2 &&
                folders.all { folder -> folder.wallpapers.all { it.albumId == folder.albumId && it.folderId == folder.id } } &&
                folders.map { folder -> folder.wallpapers.map { it.uri } } == listOf(listOf("city-1", "city-2"), listOf("space-1"))
        }, any()) }
        coVerify(exactly = 3) { documents.readFolder(any(), any()) }
        coVerify(exactly = 1) { documents.retainReadPermission(any()) }
    }

    @Test fun `a folder with no new subfolders restores access and adds nothing`() = runTest {
        coEvery { documents.retainReadPermission("tree") } just Runs
        coEvery { repository.getAlbumSummariesFlow() } returns flowOf(emptyList())
        coEvery { documents.readSubfolders("tree") } returns emptyList()
        assertFalse(useCase.addSubfolderAlbums("tree", {}, { _, _ -> }))
        coVerify { documents.retainReadPermission("tree") }
        coVerify(exactly = 0) { repository.addFolderAlbums(any(), any()) }
    }
}
