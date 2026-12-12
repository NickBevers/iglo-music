package com.nickbevers.iglomusic.offline.sync

import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind.ALBUM
import com.nickbevers.iglomusic.offline.db.PinKind.ARTIST
import com.nickbevers.iglomusic.offline.db.PinKind.PLAYLIST
import com.nickbevers.iglomusic.offline.db.PinKind.SONG
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SyncReviewTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun failedQueueRemapLeavesStorageOpenAndIsRetriedAfterRestart() = exercise {
        album("a", "old")
        pin(ALBUM, "a")
        val old = download("old")
        albumTracks("a", track("new", title = "old"))
        onTracksMoved = {
            assertFalse(old.resolveSibling(".song-moves").exists())
            assertEquals("new.flac", withTimeout(5_000) { repository.downloadedFile("new")?.name })
            throw IOException("Queue disk write failed.")
        }

        runSync()

        assertEquals(1, moveWarnings)
        assertFalse(old.resolveSibling(".song-moves").exists())
        assertEquals("new.flac", repository.downloadedFile("new")?.name)
        val pending = folder.root.resolve("queue-track-moves.txt")
        assertTrue(pending.exists())

        onTracksMoved = { moved.putAll(it) }
        newRepository().deliverPendingQueueMoves()

        assertEquals(mapOf("old" to "new"), moved)
        assertFalse(pending.exists())
    }

    @Test
    fun guardedRefreshLeavesPlaylistFileAndPinUntouched() = exercise {
        playlist("old")
        pin(PLAYLIST, "mix")
        val pin = checkNotNull(saved(PLAYLIST, "mix"))
        val file = download("old")
        playlist(missing = 1)
        for ((status, result) in listOf(
            status("new", tracks = 0) to SyncResult.LIBRARY_EMPTY,
            status("new", scanning = true) to SyncResult.LIBRARY_SCANNING,
        )) {
            respond("/api/status", status)
            requests.clear()

            val paused = runCatching { repository.resolve(pin) }.exceptionOrNull() as SyncPaused

            assertEquals(result, paused.result)
            assertEquals(listOf("/api/status"), requests)
            assertEquals(pin, saved(PLAYLIST, "mix"))
            assertTrue(file.exists())
        }
    }

    @Test
    fun pinningAgainChecksStatusBeforeSavingFetchedTracks() = exercise {
        playlist("old")
        pin(PLAYLIST, "mix")
        val pin = saved(PLAYLIST, "mix")
        val file = download("old")
        playlist(missing = 1)
        beforeReply = { path ->
            if (path == "/api/playlists/mix") respond("/api/status", status("new", tracks = 0))
        }

        val paused = runCatching { repository.pin(PLAYLIST, "mix", "Updated title") }.exceptionOrNull() as SyncPaused

        assertEquals(SyncResult.LIBRARY_EMPTY, paused.result)
        assertEquals(pin, saved(PLAYLIST, "mix"))
        assertTrue(file.exists())
        assertEquals(listOf("old"), tracks(PLAYLIST, "mix"))
    }

    @Test
    fun newPinOnAnEmptyLibraryFailsWithoutFetchingThePin() = exercise {
        playlist()
        respond("/api/status", status("new", tracks = 0))

        val error = runCatching { pin(PLAYLIST, "mix") }.exceptionOrNull() as LibraryError.Server

        assertEquals(404, error.code)
        assertEquals(listOf("/api/status"), requests)
        assertTrue(repository.pinSnapshot().isEmpty())
    }

    @Test
    fun allMissingPlaylistTracksKeepFilesInRefreshAndSync() = exercise {
        playlist("old")
        pin(PLAYLIST, "mix")
        val pin = checkNotNull(saved(PLAYLIST, "mix"))
        val file = download("old")
        playlist(missing = 2)

        repository.resolve(pin)
        val marked = checkNotNull(saved(PLAYLIST, "mix"))
        assertTrue(marked.missingSince != null)

        sync.run()

        assertEquals(marked, saved(PLAYLIST, "mix"))
        assertEquals(listOf("old"), tracks(PLAYLIST, "mix"))
        assertTrue(file.exists())
    }

    @Test
    fun libraryBecomingEmptyBetweenPinsStopsBeforeSavingTheSecond() = exercise {
        for (id in listOf("a", "b", "c")) {
            album(id, "${id}Old")
            pin(ALBUM, id)
        }
        for (id in listOf("a", "b", "c")) album(id, "${id}New")
        requests.clear()
        beforeReply = { path ->
            if (path == "/api/albums/b") respond("/api/status", status("new", tracks = 0))
        }

        sync.run()

        assertEquals(listOf("aNew"), tracks(ALBUM, "a"))
        assertEquals(listOf("bOld"), tracks(ALBUM, "b"))
        assertEquals(listOf("cOld"), tracks(ALBUM, "c"))
        assertFalse("/api/albums/c" in requests)
        assertEquals(SyncResult.LIBRARY_EMPTY, store.record.result)
        assertTrue(store.record.pausedAfterProgress)
    }

    @Test
    fun badPinDoesNotBlockLaterPinsAndThePartialScanCanRetry() = exercise {
        album("a", "old")
        pin(ALBUM, "a")
        album("b", "other")
        pin(ALBUM, "b")
        val file = download("old")
        albumTracks("a", track("../unsafe"))
        album("b", "new")

        sync.run()

        assertEquals(SyncResult.OK, store.record.result)
        assertTrue(store.record.scanIncomplete)
        assertEquals(listOf("old"), tracks(ALBUM, "a"))
        assertTrue(file.exists())
        assertEquals(listOf("new"), tracks(ALBUM, "b"))

        album("a", "found")
        sync.run()

        assertEquals(listOf("found"), tracks(ALBUM, "a"))
        assertFalse(store.record.scanIncomplete)
    }

    @Test
    fun passReportsAnErrorWhenEveryAttemptedPinFails() = exercise {
        album("a", "old")
        pin(ALBUM, "a")
        albumTracks("a", track("../unsafe"))

        sync.run()

        assertEquals(SyncResult.ERROR, store.record.result)
        assertEquals(listOf("old"), tracks(ALBUM, "a"))
    }

    @Test
    fun missingAlbumInsideArtistDoesNotBlockItsOtherAlbums() = exercise {
        artist("a", "b")
        album("a", "old")
        album("b", "other")
        pin(ARTIST, "artist")
        responses.remove("/api/albums/a")
        album("b", "new")

        sync.run()

        assertEquals(listOf("new"), tracks(ARTIST, "artist"))
        assertEquals(SyncResult.OK, store.record.result)
    }

    @Test
    fun backfillOnAnUnchangedScanOnlyUpdatesTagsAndEnablesFutureMoves() = exercise {
        album("a", "old")
        pin(ALBUM, "a")
        val file = download("old")
        sync.run()
        val old = storage.trackRows.getValue("old").copy(albumArtist = null, disc = null)
        storage.trackRows["old"] = old
        val download = storage.downloadRows.getValue("old")
        val pin = saved(ALBUM, "a")
        val beforeWork = enqueued
        respond("/api/tracks?ids=old", "[${track("old", title = "Different title")}]")
        requests.clear()

        sync.run()

        assertEquals(listOf("/api/status", "/api/tracks?ids=old"), requests)
        assertEquals(old.copy(albumArtist = "Artist", disc = 2), storage.trackRows.getValue("old"))
        assertEquals(download, storage.downloadRows.getValue("old"))
        assertEquals(pin, saved(ALBUM, "a"))
        assertTrue(file.exists())
        assertEquals(beforeWork, enqueued)

        scanned("new")
        albumTracks("a", track("new", title = "old"))
        runSync()

        assertEquals(DownloadState.DONE, storage.downloadRows.getValue("new").state)
        assertEquals(mapOf("old" to "new"), moved)
    }

    @Test
    fun backfillStopsRequestingAnIdOmittedFromASuccessfulResponse() = exercise {
        album("a", "old")
        pin(ALBUM, "a")
        sync.run()
        val old = storage.trackRows.getValue("old")
        storage.trackRows["old"] = old.copy(albumArtist = null, disc = null)
        respond("/api/tracks?ids=old", "[]")

        requests.clear()
        sync.run()
        assertTrue("/api/tracks?ids=old" in requests)

        requests.clear()
        sync.run()
        assertEquals(listOf("/api/status"), requests)
        assertEquals(old.copy(albumArtist = null, disc = null), storage.trackRows["old"])
    }

    @Test
    fun syncOnlyAnnouncesChangedResults() = exercise {
        playlist()
        pin(PLAYLIST, "mix")
        sync.run()
        assertTrue(sync.status.value.announceResult)

        sync.run()
        assertFalse(sync.status.value.announceResult)

        respond("/api/status", status("new", tracks = 0))
        sync.run()
        assertTrue(sync.status.value.announceResult)

        sync.run()
        assertFalse(sync.status.value.announceResult)
    }

    @Test
    fun songPinsAreResolvedInBatches() = exercise {
        val ids = (1..101).map { "song$it" }
        storage.transaction {
            ids.forEach { id -> storage.pins().upsert(PinEntity(SONG, id, id, null, 0, null)) }
        }
        songs(*ids.take(100).toTypedArray())
        respond("/api/tracks?ids=${ids.last()}", "[]")

        sync.run()

        assertEquals(2, requests.count { it.startsWith("/api/tracks?ids=") })
        assertEquals(ids.take(100).toSet(), storage.downloadRows.keys)
        assertTrue(saved(SONG, ids.last())?.missingSince != null)
    }

    private fun exercise(block: suspend PinSyncFixture.() -> Unit) {
        PinSyncFixture(folder.root).use { fixture -> runBlocking { fixture.block() } }
    }
}
