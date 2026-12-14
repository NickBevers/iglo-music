package com.nickbevers.iglomusic.offline

import com.nickbevers.iglomusic.offline.db.DownloadEntity
import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.offline.db.PinTrackEntity
import com.nickbevers.iglomusic.offline.db.PlaylistEntity
import com.nickbevers.iglomusic.offline.download.NoOpDownloadScheduler
import com.nickbevers.iglomusic.offline.playlists.FakePlaylistDao
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class CompletePinsTest {
    @get:Rule val folder = TemporaryFolder()

    private val storage = FakeOfflineStorage()
    private val playlists = FakePlaylistDao()

    @Test
    fun onlyCompleteGroupPinsAppearAndUpdatesFollowDownloadState() = runTest {
        val repository = repository()
        val updates = Channel<Set<Pair<PinKind, String>>>(Channel.UNLIMITED)
        backgroundScope.launch { repository.completePins.collect { updates.send(it) } }
        assertEquals(emptySet<Pair<PinKind, String>>(), updates.receive())

        savePin(PinKind.ALBUM, "album", listOf("done", "other"))
        savePin(PinKind.ARTIST, "artist", listOf("done"))
        savePin(PinKind.PLAYLIST, "empty", emptyList())
        savePin(PinKind.SONG, "done", listOf("done"))
        saveDownload("done", DownloadState.DONE)
        val complete = setOf(PinKind.ARTIST to "artist", PinKind.PLAYLIST to "empty")
        assertEquals(complete, updates.receive())
        assertEquals(PinState.Queued(1, 2), repository.state(PinKind.ALBUM, "album").first())
        assertEquals(PinState.Done, repository.state(PinKind.PLAYLIST, "empty").first())
        assertEquals(PinState.None, repository.state(PinKind.ALBUM, "unpinned").first())

        saveDownload("other", DownloadState.QUEUED)
        runCurrent()
        assertTrue(updates.tryReceive().isFailure)
        saveDownload("other", DownloadState.RUNNING)
        runCurrent()
        assertTrue(updates.tryReceive().isFailure)
        saveDownload("other", DownloadState.FAILED)
        runCurrent()
        assertTrue(updates.tryReceive().isFailure)
        assertEquals(PinState.Failed("Download failed."), repository.state(PinKind.ALBUM, "album").first())

        saveDownload("other", DownloadState.DONE)
        assertEquals(complete + (PinKind.ALBUM to "album"), updates.receive())
        assertEquals(PinState.Done, repository.state(PinKind.ALBUM, "album").first())

        storage.transaction { storage.pins().delete(PinKind.ALBUM, "album") }
        assertEquals(complete, updates.receive())
    }

    @Test
    fun playlistLocalIdUsesThePinLinkedByServerId() = runTest {
        val repository = repository()
        playlists.upsert(PlaylistEntity("local", "share", "Mix", null, false, false, false, null, 0))
        savePin(PinKind.PLAYLIST, "share", listOf("song"), localPlaylistId = "oldLocal")
        saveDownload("song", DownloadState.DONE)

        assertEquals(
            setOf(PinKind.PLAYLIST to "local", PinKind.PLAYLIST to "share"),
            repository.completePins.first(),
        )
        assertEquals(PinState.Done, repository.state(PinKind.PLAYLIST, "local").first())
        assertEquals(PinState.Done, repository.state(PinKind.PLAYLIST, "share").first())
    }

    private fun TestScope.repository() = OfflineRepository(
        storage, OfflineFileStore(folder.root), { error("Unused client") }, NoOpDownloadScheduler,
        playlistDao = playlists, browseScope = backgroundScope,
    )

    private suspend fun savePin(kind: PinKind, key: String, tracks: List<String>, localPlaylistId: String? = null) {
        storage.transaction {
            storage.pins().upsert(PinEntity(kind, key, key, null, 0, null, localPlaylistId = localPlaylistId))
            storage.pins().insertTracks(tracks.mapIndexed { position, id -> PinTrackEntity(kind, key, id, position) })
        }
    }

    private suspend fun saveDownload(id: String, state: DownloadState) {
        storage.transaction { storage.downloads().upsert(DownloadEntity(id, state, updatedAt = 0)) }
    }
}
