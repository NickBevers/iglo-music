package com.nickbevers.iglomusic.offline.sync

import com.nickbevers.iglomusic.library.FakeLibrary
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.offline.SongRemoval
import com.nickbevers.iglomusic.offline.db.DownloadState.DONE
import com.nickbevers.iglomusic.offline.db.DownloadState.FAILED
import com.nickbevers.iglomusic.offline.db.DownloadState.QUEUED
import com.nickbevers.iglomusic.offline.db.DownloadState.RUNNING
import com.nickbevers.iglomusic.offline.db.PinKind.ALBUM
import com.nickbevers.iglomusic.offline.db.PinKind.PLAYLIST
import com.nickbevers.iglomusic.offline.db.PinKind.SONG
import com.nickbevers.iglomusic.offline.download.DownloadEngine
import com.nickbevers.iglomusic.secure.FakeTokenStore
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SharedMovedSongTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun albumBeforePlaylistReusesSharedSong() = sharedPlaylist(albumFirst = true)

    @Test
    fun playlistBeforeAlbumReusesSharedSong() = sharedPlaylist(albumFirst = false)

    @Test
    fun albumBeforeSongPinReusesSharedSong() = sharedSongPin(songFirst = false)

    @Test
    fun songPinBeforeAlbumReusesSharedSong() = sharedSongPin(songFirst = true)

    @Test
    fun workerWaitsForLaterPinToReleaseTheOldSong() = exercise {
        prepareSharedPlaylist(albumFirst = true)
        val playlistRequested = CompletableDeferred<Unit>()
        val playlistReply = CountDownLatch(1)
        beforeReply = { path ->
            if (path == "/api/playlists/mix") {
                playlistRequested.complete(Unit)
                playlistReply.await(5, TimeUnit.SECONDS)
            }
        }
        val downloadStarted = CompletableDeferred<Unit>()
        val engine = downloadEngine { downloadStarted.complete(Unit) }

        coroutineScope {
            val syncing = async { runSync() }
            val downloading = try {
                withTimeout(5_000) { playlistRequested.await() }
                assertEquals(QUEUED, storage.downloadRows.getValue("new").state)
                async { engine.run() }.also {
                    assertNull(withTimeoutOrNull(250) { downloadStarted.await() })
                }
            } finally {
                playlistReply.countDown()
            }
            syncing.await()
            downloading.await()
        }

        assertFalse(downloadStarted.isCompleted)
        assertReused()
    }

    @Test
    fun twoQueuedMatchesAreLeftToDownload() = exercise {
        album("a", "old")
        pin(ALBUM, "a")
        val old = download("old")
        albumTracks("candidates", track("new", title = "old"), track("other", title = "old"))
        pin(ALBUM, "candidates")

        repository.unpin(ALBUM, "a")
        repository.deliverPendingQueueMoves()

        assertFalse(old.exists())
        assertNull(storage.downloadRows["old"])
        assertEquals(QUEUED, storage.downloadRows.getValue("new").state)
        assertEquals(QUEUED, storage.downloadRows.getValue("other").state)
        assertTrue(moved.isEmpty())
    }

    @Test
    fun movedFileWinsAgainstAnOpenDownload() = replaceRunningDownload(ByteArray(512 * 1024) { 2 })

    @Test
    fun aReplacedDownloadEndsCleanlyIfItsResponseBreaks() = replaceRunningDownload(ByteArray(0))

    @Test
    fun unpinDoesNotReuseAFileForDifferentTags() = exercise {
        album("a", "old", "unrelated")
        pin(ALBUM, "a")
        val old = download("old")
        playlist("unrelated")
        pin(PLAYLIST, "mix")

        repository.unpin(ALBUM, "a")
        repository.deliverPendingQueueMoves()

        assertFalse(old.exists())
        assertFalse(files.song("unrelated", "flac").exists())
        assertEquals(QUEUED, storage.downloadRows.getValue("unrelated").state)
        assertTrue(moved.isEmpty())
    }

    @Test
    fun removingTheLastSongPinCanReuseItsFileForAFailedDownload() = exercise {
        songs("old")
        pin(SONG, "old")
        download("old")
        albumTracks("a", track("new", title = "old"))
        pin(ALBUM, "a")
        val target = storage.downloadRows.getValue("new")
        storage.downloads().update(target.copy(state = FAILED, bytes = 2, total = 90, validator = "old", error = "Failed"))
        val partial = files.partialSong("new", "flac").apply { writeBytes(byteArrayOf(2, 3)) }

        assertEquals(SongRemoval.Removed, repository.removeSong("old", allowFileRemoval = true))
        repository.deliverPendingQueueMoves()

        assertFalse(partial.exists())
        val done = storage.downloadRows.getValue("new")
        assertNull(done.validator)
        assertNull(done.error)
        assertReused()
    }

    private fun replaceRunningDownload(response: ByteArray) = exercise {
        prepareSharedPlaylist(albumFirst = true)
        repository.resolve(checkNotNull(saved(ALBUM, "a")))
        val releaseBody = CountDownLatch(1)
        val partial = files.partialSong("new", "flac")
        FakeLibrary { request ->
            assertEquals("/api/tracks/new/file", request.requestURI.path)
            try {
                request.reply(200, response, "audio/flac", contentLength = 512 * 1024) {
                    releaseBody.await(5, TimeUnit.SECONDS)
                }
            } catch (_: IOException) {
                // The engine can close the response as soon as it sees the replacement.
            }
        }.use { audio ->
            val engine = downloadEngine(source = LibraryClient(audio.address, FakeTokenStore()))
            coroutineScope {
                val downloading = async { engine.run() }
                try {
                    withTimeout(5_000) { while (!partial.isFile) delay(10) }
                    assertEquals(RUNNING, storage.downloadRows.getValue("new").state)

                    repository.resolve(checkNotNull(saved(PLAYLIST, "mix")))
                    repository.deliverPendingQueueMoves()

                    assertFalse(partial.exists())
                    assertReused()
                } finally {
                    releaseBody.countDown()
                }
                assertEquals(DownloadEngine.Outcome.FINISHED, downloading.await())
                assertFalse(partial.exists())
                assertReused()
            }
        }
    }

    private fun sharedPlaylist(albumFirst: Boolean) = exercise {
        prepareSharedPlaylist(albumFirst)
        requests.clear()

        runSync()

        val album = requests.indexOf("/api/albums/a")
        val playlist = requests.indexOf("/api/playlists/mix")
        assertTrue(album >= 0 && playlist >= 0)
        assertEquals(albumFirst, album < playlist)
        assertEquals(listOf("new"), tracks(ALBUM, "a"))
        assertEquals(listOf("other"), tracks(PLAYLIST, "mix"))
        assertReused()
    }

    private fun sharedSongPin(songFirst: Boolean) = exercise {
        album("a", "old")
        pin(ALBUM, "a")
        songs("old")
        pin(SONG, "old")
        download("old")
        albumTracks("a", track("new", title = "old"))
        respond("/api/tracks?ids=old", "[]")
        search("old Artist", track("new", title = "old"))

        if (songFirst) {
            repository.resolve(checkNotNull(saved(SONG, "old")))
            assertEquals(QUEUED, storage.downloadRows.getValue("new").state)
            assertTrue(files.song("old", "flac").exists())
            repository.resolve(checkNotNull(saved(ALBUM, "a")))
            repository.deliverPendingQueueMoves()
        } else {
            runSync()
        }

        assertEquals(listOf("new"), tracks(ALBUM, "a"))
        assertEquals(listOf("new"), tracks(SONG, "new"))
        assertNull(saved(SONG, "old"))
        assertNull(saved(SONG, "new")?.missingSince)
        assertReused()
    }

    private suspend fun PinSyncFixture.prepareSharedPlaylist(albumFirst: Boolean) {
        album("a", "old")
        playlist("old", "other")
        if (albumFirst) {
            pin(ALBUM, "a")
            pin(PLAYLIST, "mix")
        } else {
            pin(PLAYLIST, "mix")
            pin(ALBUM, "a")
        }
        download("old")
        download("other")
        storage.coverRows.values.toList().forEach { storage.covers().update(it.copy(state = DONE)) }
        albumTracks("a", track("new", title = "old"))
        playlist("other", missing = 1)
    }

    private fun PinSyncFixture.assertReused() {
        assertFalse(files.song("old", "flac").exists())
        assertNull(storage.downloadRows["old"])
        assertArrayEquals(byteArrayOf(1), files.song("new", "flac").readBytes())
        val download = storage.downloadRows.getValue("new")
        assertEquals(DONE, download.state)
        assertEquals(1L, download.bytes)
        assertEquals(1L, download.total)
        assertEquals(mapOf("old" to "new"), moved)
    }

    private fun exercise(block: suspend PinSyncFixture.() -> Unit) {
        PinSyncFixture(folder.root).use { fixture -> runBlocking { fixture.block() } }
    }
}
