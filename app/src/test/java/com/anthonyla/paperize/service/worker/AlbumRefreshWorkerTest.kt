package com.anthonyla.paperize.service.worker

import com.anthonyla.paperize.domain.model.FolderSummary
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.source.DocumentSource
import com.anthonyla.paperize.domain.source.SourceImage
import com.anthonyla.paperize.domain.usecase.RefreshFolderUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumRefreshWorkerTest {
    private val albums = mockk<AlbumRepository>(relaxed = true)
    private val documents = mockk<DocumentSource>()
    private val worker = AlbumRefreshWorker(mockk(), mockk(relaxed = true), albums, RefreshFolderUseCase(albums, documents))
    private val kept = FolderSummary("kept", "album", "Kept", "content://kept")

    @Test fun `only folders that survive pruning are rescanned`() = runTest {
        var folders = listOf(FolderSummary("gone", "album", "Gone", "content://gone"), kept)
        coEvery { albums.getAlbumIds() } returns listOf("album")
        coEvery { albums.pruneMissingEntries("album") } answers { folders = listOf(kept) }
        coEvery { albums.getAllFolders() } answers { folders }
        coEvery { documents.scanFolder(kept.uri) } returns emptyList()

        worker.doWork()
        coVerify(exactly = 1) { documents.scanFolder(any()) }
        coVerify { albums.syncFolderToCompleteScan("kept", emptyList()) }
    }

    @Test fun `a tree shared by two albums is read once and failures stay local`() = runTest {
        val other = kept.copy(id = "other", albumId = "second")
        val failed = kept.copy(id = "failed", uri = "content://failed")
        val scan = listOf(SourceImage("content://photo", "photo", 42))
        coEvery { albums.getAllFolders() } returns listOf(failed, kept, other)
        coEvery { documents.scanFolder(failed.uri) } throws SecurityException()
        coEvery { documents.scanFolder(kept.uri) } returns scan
        coEvery { albums.syncFolderToCompleteScan(kept.id, scan) } throws IllegalStateException()

        worker.doWork()
        coVerify(exactly = 1) { documents.scanFolder(kept.uri) }
        coVerify(exactly = 0) { albums.syncFolderToCompleteScan(failed.id, any()) }
        coVerify { albums.syncFolderToCompleteScan(other.id, scan) }
    }

    @Test fun `cancellation stops a shared scan before the next folder`() = runTest {
        coEvery { albums.getAllFolders() } returns listOf(kept, kept.copy(id = "other"))
        coEvery { documents.scanFolder(kept.uri) } returns emptyList()
        coEvery { albums.syncFolderToCompleteScan(kept.id, any()) } throws CancellationException()

        assertTrue(runCatching { worker.doWork() }.exceptionOrNull() is CancellationException)
        coVerify(exactly = 0) { albums.syncFolderToCompleteScan("other", any()) }
    }
}
