package com.nickbevers.iglomusic.offline

import com.nickbevers.iglomusic.library.LibraryCatalog
import com.nickbevers.iglomusic.offline.db.DownloadEntity
import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.DownloadedTrack
import com.nickbevers.iglomusic.offline.db.TrackEntity
import com.nickbevers.iglomusic.offline.download.NoOpDownloadScheduler
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadedLibraryTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun subscribersShareOneQueryAndReleaseTheUpstreamWhenHidden() = runTest {
        val storage = FakeOfflineStorage()
        val files = OfflineFileStore(folder.root)
        saveTrack(storage, "saved", DownloadState.DONE)
        saveTrack(storage, "pending", DownloadState.RUNNING)
        writeSong(files, "saved")
        val repository = OfflineRepository(
            storage, files, { error("Unused client") }, NoOpDownloadScheduler, browseScope = backgroundScope,
        )
        val firstCatalogs = Channel<LibraryCatalog>(Channel.UNLIMITED)
        val secondCatalogs = Channel<LibraryCatalog>(Channel.UNLIMITED)
        val first = backgroundScope.launch { repository.downloadedLibrary.collect { firstCatalogs.send(it) } }
        val second = backgroundScope.launch { repository.downloadedLibrary.collect { secondCatalogs.send(it) } }

        assertSame(firstCatalogs.receive(), secondCatalogs.receive())
        assertEquals(1, storage.trackObservers)
        assertEquals(1, storage.downloadedQueries)

        storage.transaction {
            storage.downloads().update(DownloadEntity("pending", DownloadState.RUNNING, bytes = 12, updatedAt = 2))
        }
        runCurrent()
        assertTrue(firstCatalogs.tryReceive().isFailure)
        assertEquals(1, storage.downloadedQueries)

        writeSong(files, "pending")
        storage.transaction {
            storage.downloads().update(DownloadEntity("pending", DownloadState.DONE, bytes = 12, updatedAt = 3))
        }
        val updated = firstCatalogs.receive()
        assertSame(updated, secondCatalogs.receive())
        assertEquals(setOf("pending", "saved"), updated.tracks().map { it.id }.toSet())
        assertEquals(Instant.ofEpochMilli(3), updated.tracks().single { it.id == "pending" }.added)
        assertEquals(2, storage.downloadedQueries)

        first.cancelAndJoin()
        runCurrent()
        assertEquals(1, storage.trackObservers)
        second.cancelAndJoin()
        runCurrent()
        assertEquals(0, storage.trackObservers)
    }

    @Test
    fun doneRowsWithoutARegularSongFileAreExcludedWithoutTouchingStorage() = runTest {
        val storage = FakeOfflineStorage()
        val files = OfflineFileStore(folder.root)
        for (id in listOf("saved", "missing", "directory")) saveTrack(storage, id, DownloadState.DONE)
        writeSong(files, "saved")
        val directory = files.song("directory", "flac")
        assertTrue(directory.mkdirs())
        val repository = OfflineRepository(
            storage, files, { error("Unused client") }, NoOpDownloadScheduler, browseScope = backgroundScope,
        )

        val catalog = repository.downloadedLibrary.first()

        assertEquals(listOf("saved"), catalog.tracks().map { it.id })
        assertEquals(1, catalog.albums().single().tracks)
        assertEquals(DownloadState.DONE, storage.downloadRows.getValue("missing").state)
        assertTrue(directory.isDirectory)
    }

    @Test
    fun artistAndGenreIdsFoldTheSameWhitespaceAsGo() = runTest {
        val files = OfflineFileStore(folder.root)
        writeSong(files, "a")
        writeSong(files, "b")
        val first = track("a").copy(artist = "\tThe\u0085Band\r", genre = "Hip\u000B\u2003Hop")
        val second = track("b").copy(artist = "the band", genre = "hip hop")
        val catalog = DownloadedLibrary.load(listOf(DownloadedTrack(first, 1), DownloadedTrack(second, 2)), files)
        assertEquals(2, catalog.artists().single().tracks)
        assertEquals(2, catalog.genres().single().tracks)
    }

    private fun track(id: String) = TrackEntity(id, id, "Artist", "Album", "album", 1, 5.0, "flac", 1)

    private suspend fun saveTrack(storage: FakeOfflineStorage, id: String, state: DownloadState) =
        storage.transaction {
            storage.tracks().upsert(listOf(track(id)))
            storage.downloads().upsert(DownloadEntity(id, state, updatedAt = 1))
        }

    private fun writeSong(files: OfflineFileStore, id: String) {
        files.song(id, "flac").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1))
        }
    }
}
