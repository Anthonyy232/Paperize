package com.anthonyla.paperize.domain.usecase

import com.anthonyla.paperize.domain.model.FolderSummary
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
import org.junit.Test

class RefreshFolderUseCaseTest {
    private val albums = mockk<AlbumRepository>()
    private val documents = mockk<DocumentSource>()
    private val refresh = RefreshFolderUseCase(albums, documents)

    @Test fun `refresh assigns membership to every scanned image`() = runTest {
        coEvery { albums.getFolderSummary("folder") } returns FolderSummary("folder", "album", "Photos", "tree")
        coEvery { documents.readFolder("tree", any()) } returns SourceFolder("Photos", listOf(
            SourceImage("existing", "old.png", 1L), SourceImage("new", "new.png", 2L)
        ))
        coEvery { albums.syncFolderWallpapers("folder", any()) } just Runs
        refresh("folder")
        coVerify { albums.syncFolderWallpapers("folder", match {
            it.size == 2 && it.all { image -> image.albumId == "album" && image.folderId == "folder" }
        }) }
    }
}
