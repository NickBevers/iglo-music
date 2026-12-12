package com.nickbevers.iglomusic.offline.sync

import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.PinKind.ALBUM
import com.nickbevers.iglomusic.offline.db.PinKind.ARTIST
import com.nickbevers.iglomusic.offline.db.PinKind.PLAYLIST
import com.nickbevers.iglomusic.offline.db.PinKind.SONG
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PinSyncTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun noPinsMakesNoRequests() = exercise {
        sync.run()
        assertTrue(requests.isEmpty())
        assertEquals(SyncRecord(), store.record)
    }

    @Test
    fun scanningErrorAndEmptyLibraryLeavePinsAndFilesAlone() = exercise {
        album("a", "saved")
        pin(ALBUM, "a")
        val file = download("saved")
        sync.run()
        val before = repository.pinSnapshot()
        val lastGood = store.record
        responses.remove("/api/albums/a")
        for ((status, result) in listOf(
            status("new", scanning = true) to SyncResult.LIBRARY_SCANNING,
            status("new", error = "Share offline") to SyncResult.LIBRARY_ERROR,
            status("new", tracks = 0) to SyncResult.LIBRARY_EMPTY,
        )) {
            respond("/api/status", status)
            requests.clear()
            time += 100
            sync.run()

            assertEquals(listOf("/api/status"), requests)
            assertEquals(before, repository.pinSnapshot())
            assertEquals(lastGood.copy(lastFinishedAt = time, result = result), store.record)
            assertEquals(listOf("saved"), tracks(ALBUM, "a"))
            assertTrue(file.exists())
        }
    }

    @Test
    fun sameScanSkipsAlbumsArtistsAndSongsButChecksPlaylistsAfterRestart() = exercise {
        album("a", "first")
        artist("a")
        songs("first")
        playlist("first")
        pin(ALBUM, "a")
        pin(ARTIST, "artist")
        pin(SONG, "first")
        pin(PLAYLIST, "mix")
        sync.run()
        requests.clear()
        playlist("second")
        time += 100

        newSync().run()

        assertEquals(listOf("/api/status", "/api/playlists/mix", "/api/status"), requests)
        assertEquals(listOf("second"), tracks(PLAYLIST, "mix"))
        assertEquals(DownloadState.QUEUED, storage.downloadRows.getValue("second").state)
        assertEquals(time, store.record.lastGoodAt)
    }

    @Test
    fun nextSyncFillsBrowseTagsOnAnAlreadyDownloadedSong() = exercise {
        songs("saved")
        pin(SONG, "saved")
        val song = storage.trackRows.getValue("saved")
        assertEquals("Rock", song.genre)
        assertEquals(2005, song.year)
        val file = download("saved")
        sync.run()
        val download = storage.downloadRows.getValue("saved")
        storage.trackRows["saved"] = song.copy(genre = null, year = null)
        requests.clear()

        newSync().run()

        assertEquals(listOf("/api/status", "/api/tracks?ids=saved"), requests)
        assertEquals(song, storage.trackRows["saved"])
        assertEquals(download, storage.downloadRows["saved"])
        assertTrue(file.exists())
    }

    @Test
    fun missingBrowseTagsAreWrittenOnceAndStayCheckedAfterRestart() = exercise {
        val untagged = track("saved").apply {
            remove("genres")
            remove("year")
        }
        respond("/api/tracks?ids=saved", "[$untagged]")
        pin(SONG, "saved")
        sync.run()
        assertEquals("", storage.trackRows.getValue("saved").genre)
        assertEquals(0, storage.trackRows.getValue("saved").year)
        storage.trackRows["saved"] = storage.trackRows.getValue("saved").copy(genre = null, year = null)
        requests.clear()

        newSync().run()

        assertEquals(listOf("/api/status", "/api/tracks?ids=saved"), requests)
        assertEquals(1, storage.browseTagWrites)
        assertEquals("", storage.trackRows.getValue("saved").genre)
        assertEquals(0, storage.trackRows.getValue("saved").year)
        requests.clear()

        newSync().run()

        assertEquals(listOf("/api/status"), requests)
        assertEquals(1, storage.browseTagWrites)
    }

    @Test
    fun albumChangesQueueNewSongsAndRemoveOnlyUnsharedFiles() = exercise {
        album("a", "removed", "songPin", "albumPin")
        album("b", "albumPin")
        songs("songPin")
        pin(ALBUM, "a")
        pin(ALBUM, "b")
        pin(SONG, "songPin")
        val removed = download("removed")
        val sharedWithSong = download("songPin")
        val sharedWithAlbum = download("albumPin")
        sync.run()

        scanned("new")
        album("a", "added")
        sync.run()

        assertEquals(listOf("added"), tracks(ALBUM, "a"))
        assertEquals(DownloadState.QUEUED, storage.downloadRows.getValue("added").state)
        assertFalse(removed.exists())
        assertNull(storage.downloadRows["removed"])
        assertTrue(sharedWithSong.exists())
        assertTrue(sharedWithAlbum.exists())
    }

    @Test
    fun artistGetsSongsFromItsNewAlbum() = exercise {
        album("a", "first")
        artist("a")
        pin(ARTIST, "artist")
        sync.run()

        album("b", "second")
        artist("a", "b")
        scanned("new")
        sync.run()

        assertEquals(listOf("first", "second"), tracks(ARTIST, "artist"))
        assertEquals(DownloadState.QUEUED, storage.downloadRows.getValue("second").state)
    }

    @Test
    fun missingAlbumKeepsFilesUntilItReturns() = exercise {
        album("a", "saved")
        pin(ALBUM, "a")
        val file = download("saved")
        responses.remove("/api/albums/a")
        time += 100

        sync.run()

        assertEquals(time, saved(ALBUM, "a")?.missingSince)
        assertEquals(listOf("saved"), tracks(ALBUM, "a"))
        assertTrue(file.exists())

        scanned("returned")
        album("a", "saved", "added")
        sync.run()

        assertNull(saved(ALBUM, "a")?.missingSince)
        assertTrue(file.exists())
        assertEquals(listOf("saved", "added"), tracks(ALBUM, "a"))
    }

    @Test
    fun missingSongKeepsItsFileAndClearsTheMarkWhenItReturns() = exercise {
        songs("saved")
        pin(SONG, "saved")
        val file = download("saved")
        respond("/api/tracks?ids=saved", "[]")
        search("saved Artist")

        sync.run()

        assertTrue(file.exists())
        assertEquals(listOf("saved"), tracks(SONG, "saved"))
        assertEquals(DownloadState.DONE, storage.downloadRows.getValue("saved").state)
        assertTrue(saved(SONG, "saved")?.missingSince != null)

        scanned("returned")
        songs("saved")
        sync.run()

        assertNull(saved(SONG, "saved")?.missingSince)
        assertTrue(file.exists())
    }

    @Test
    fun serverErrorHalfwayKeepsCompletedPinsAndRetriesTheUnfinishedScanNextPass() = exercise {
        for (id in listOf("a", "b", "c")) {
            album(id, "${id}Old")
            pin(ALBUM, id)
        }
        sync.run()
        val good = store.record
        scanned("new")
        time += 100
        album("a", "aNew")
        respond("/api/albums/b", "{}", 503)
        album("c", "cNew")
        requests.clear()

        sync.run()

        assertEquals(listOf("/api/status", "/api/albums/a", "/api/status", "/api/albums/b"), requests)
        assertEquals(listOf("aNew"), tracks(ALBUM, "a"))
        assertEquals(listOf("bOld"), tracks(ALBUM, "b"))
        assertEquals(listOf("cOld"), tracks(ALBUM, "c"))
        assertEquals(good.copy(lastFinishedAt = time, result = SyncResult.ERROR), store.record)

        album("b", "bNew")
        sync.run()

        assertEquals(listOf("bNew"), tracks(ALBUM, "b"))
        assertEquals(listOf("cNew"), tracks(ALBUM, "c"))
        assertEquals("new", store.record.scanned)
        assertEquals(SyncResult.OK, store.record.result)
    }

    @Test
    fun unpinWhileFetchingWins() = exercise {
        album("a", "saved")
        pin(ALBUM, "a")
        val file = download("saved")
        album("a", "added")
        val fetching = CompletableDeferred<Unit>()
        val reply = CountDownLatch(1)
        beforeReply = { path ->
            if (path == "/api/albums/a") {
                fetching.complete(Unit)
                reply.await(5, TimeUnit.SECONDS)
            }
        }

        coroutineScope {
            val running = async { sync.run() }
            try {
                withTimeout(5_000) { fetching.await() }
                assertTrue(sync.status.value.running)
                repository.unpin(ALBUM, "a")
            } finally {
                reply.countDown()
            }
            running.await()
        }

        assertTrue(repository.pinSnapshot().isEmpty())
        assertTrue(storage.downloadRows.isEmpty())
        assertFalse(file.exists())
        assertFalse(sync.status.value.running)
    }

    @Test
    fun trustErrorsAreReportedWithoutChangingPins() = exercise {
        album("a", "saved")
        pin(ALBUM, "a")
        val before = repository.pinSnapshot()
        for ((failure, result) in listOf(
            LibraryError.KeyChanged("fingerprint") to SyncResult.KEY_CHANGED,
            LibraryError.TrustRequired() to SyncResult.TRUST_REQUIRED,
        )) {
            newSync { throw failure }.run()

            assertEquals(result, store.record.result)
            assertEquals(before, repository.pinSnapshot())
        }
    }

    private fun exercise(block: suspend PinSyncFixture.() -> Unit) {
        PinSyncFixture(folder.root).use { fixture -> runBlocking { fixture.block() } }
    }
}
