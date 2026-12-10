package com.anthonyla.paperize.service.worker

import com.anthonyla.paperize.domain.model.AlbumSummary
import com.anthonyla.paperize.domain.model.FolderSummary
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.usecase.RefreshFolderUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test

class AlbumRefreshWorkerTest {
    @Test fun `only folders that survive pruning are rescanned`() = runTest {
        val kept = FolderSummary("kept", "album", "Kept", "content://kept")
        var folders = listOf(FolderSummary("gone", "album", "Gone", "content://gone"), kept)
        val albums = mockk<AlbumRepository> {
            every { getAlbumSummariesFlow() } returns flowOf(listOf(AlbumSummary("album", "Album", null, 1)))
            coEvery { pruneMissingEntries("album") } answers { folders = listOf(kept) }
            coEvery { getFolderSummaries("album") } answers { folders }
        }
        val refreshFolder = mockk<RefreshFolderUseCase>(relaxed = true)

        AlbumRefreshWorker(mockk(), mockk(relaxed = true), albums, refreshFolder).doWork()
        coVerify(exactly = 1) { refreshFolder(any()) }
        coVerify { refreshFolder("kept") }
    }
}
