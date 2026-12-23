package com.nickbevers.iglomusic.offline

import com.nickbevers.iglomusic.library.FakeLibrary
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.library.STATUS_JSON
import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.offline.download.DownloadScheduler
import com.nickbevers.iglomusic.secure.FakeTokenStore
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfflineRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    private val storage = FakeOfflineStorage()
    private val responses = ConcurrentHashMap<String, String>()
    private var time = 10L
    private var enqueued = 0
    private var canceled = 0

    @Test
    fun albumResolvesInLibraryOrderAndQueuesSongsAndCovers() = exercise { repo, _ ->
        serveAlbum("album1", track("b", number = 2), track("a", number = 3))
        val pin = repo.pin(PinKind.ALBUM, "album1", "Album", "Artist")

        assertEquals(listOf("b", "a"), trackIds(PinKind.ALBUM, "album1"))
        assertEquals(pin, repo.pins.first().single())
        assertEquals(10L, pin.createdAt)
        assertEquals(10L, pin.lastResolvedAt)
        val song = storage.trackRows.getValue("b")
        assertEquals("b", song.title)
        assertEquals("Artist", song.artist)
        assertEquals("Album", song.album)
        assertEquals("album1", song.albumId)
        assertEquals(2, song.number)
        assertEquals(12.5, song.durationSec, 0.0)
        assertEquals("flac", song.extension)
        assertNull(song.size)
        assertTrue(storage.downloadRows.values.all { it.state == DownloadState.QUEUED })
        assertEquals(setOf("album1" to 320, "album1" to 600), storage.coverRows.keys)
        assertEquals(PinState.Queued(0, 2), repo.state(pin.kind, pin.key).first())
        assertEquals(1, enqueued)
    }

    @Test
    fun artistResolvesTwoAlbumsInOrder() = exercise { repo, _ ->
        serveAlbum("album1", track("a"))
        serveAlbum("album2", track("c", "album2"), track("b", "album2"))
        responses["/api/artists/artist"] = JSONObject()
            .put("id", "artist").put("name", "Artist").put("albums", 2).put("tracks", 3)
            .put("albumList", JSONArray(listOf(album("album2", 2), album("album1", 1))))
            .toString()

        repo.pin(PinKind.ARTIST, "artist", "Artist")

        assertEquals(listOf("c", "b", "a"), trackIds(PinKind.ARTIST, "artist"))
        assertEquals(setOf("album1", "album2"), storage.coverRows.values.map { it.albumId }.toSet())
    }

    @Test
    fun playlistSkipsUnavailableLinesAndKeepsFirstPositionForDuplicateTracks() = exercise { repo, _ ->
        servePlaylist(track("c"), track("a"), track("c"), missing = 1)

        repo.pin(PinKind.PLAYLIST, "Road trip", "Road trip")

        assertEquals(listOf("c", "a"), trackIds(PinKind.PLAYLIST, "Road trip"))
        assertEquals(setOf("c", "a"), storage.downloadRows.keys)
    }

    @Test
    fun removingOnePinKeepsSharedSongsAndCovers() = exercise { repo, files ->
        serveAlbum("album1", track("shared"), track("removed"))
        servePlaylist(track("shared"), track("kept", "album2"))
        repo.pin(PinKind.ALBUM, "album1", "Album")
        repo.pin(PinKind.PLAYLIST, "Road trip", "Road trip")
        val shared = files.song("shared", "flac").writeBytes(4)
        val kept = files.partialSong("kept", "flac").writeBytes(3)
        val removed = files.song("removed", "flac").writeBytes(9)
        val removedPart = files.partialSong("removed", "flac").writeBytes(2)
        val cover = files.cover("album1", 320).writeBytes(5)

        repo.unpin(PinKind.ALBUM, "album1")

        assertTrue(shared.exists())
        assertTrue(kept.exists())
        assertTrue(cover.exists())
        assertFalse(removed.exists())
        assertFalse(removedPart.exists())
        assertEquals(setOf("shared", "kept"), storage.trackRows.keys)
        assertEquals(storage.trackRows.keys, storage.downloadRows.keys)
        assertEquals(PinState.None, repo.state(PinKind.ALBUM, "album1").first())
        assertEquals(12L, repo.spaceUsed.first())
        assertEquals(0, canceled)
    }

    @Test
    fun songAndAlbumShareOneDownloadUntilBothPinsAreRemoved() = exercise { repo, files ->
        responses["/api/tracks?ids=a"] = JSONArray(listOf(track("a"))).toString()
        serveAlbum("album1", track("a"))

        repo.pin(PinKind.SONG, "a", "a", "Artist")
        val song = files.song("a", "flac").writeBytes(4)
        setDownload("a", DownloadState.DONE, 4)
        repo.pin(PinKind.ALBUM, "album1", "Album")

        assertEquals(setOf("a"), repo.songPinIds.first())
        assertEquals(setOf("a"), storage.downloadRows.keys)
        assertEquals(mapOf("a" to "Album"), repo.trackPinOwners.first())
        assertEquals(DownloadState.DONE, storage.downloadRows.getValue("a").state)
        assertEquals("album1", repo.savedSongs.first().single().albumId)
        assertEquals(DownloadState.DONE, repo.savedSongs.first().single().state)

        assertEquals(SongRemoval.Kept("Album"), repo.removeSong("a", allowFileRemoval = true))
        assertTrue(repo.songPinIds.first().isEmpty())
        assertTrue(song.exists())
        assertEquals(setOf("a"), repo.downloadedTrackIds.first())

        repo.unpin(PinKind.ALBUM, "album1")
        assertFalse(song.exists())
        assertTrue(repo.downloadedTrackIds.first().isEmpty())
    }

    @Test
    fun forgettingDeletedSongsRemovesTheirCopiesButKeepsTheRestOfOtherDownloads() = exercise { repo, files ->
        responses["/api/tracks?ids=a"] = JSONArray(listOf(track("a"))).toString()
        serveAlbum("album1", track("a"), track("b"))
        servePlaylist(track("a"), track("kept", "album2"))
        repo.pin(PinKind.SONG, "a", "a")
        repo.pin(PinKind.ALBUM, "album1", "Album")
        repo.pin(PinKind.PLAYLIST, "Road trip", "Road trip")
        val deleted = files.song("a", "flac").writeBytes(4)
        val sibling = files.song("b", "flac").writeBytes(4)
        val kept = files.song("kept", "flac").writeBytes(4)

        repo.forgetDeletedSongs(listOf("a", "b"), albumId = "album1")

        assertFalse(deleted.exists())
        assertFalse(sibling.exists())
        assertTrue(kept.exists())
        assertTrue(repo.songPinIds.first().isEmpty())
        assertEquals(listOf(PinKind.PLAYLIST), repo.pins.first().map { it.kind })
        assertEquals(listOf("kept"), trackIds(PinKind.PLAYLIST, "Road trip"))
        assertEquals(setOf("kept"), storage.trackRows.keys)
        assertEquals(0, canceled)

        repo.forgetDeletedSongs(listOf("kept"))
        assertFalse(kept.exists())
        assertEquals(emptyList<String>(), trackIds(PinKind.PLAYLIST, "Road trip"))

        assertEquals(0, canceled)
    }

    @Test
    fun forgettingTheLastDownloadedSongStopsTheDownloads() = exercise { repo, files ->
        responses["/api/tracks?ids=a"] = JSONArray(listOf(track("a"))).toString()
        repo.pin(PinKind.SONG, "a", "a")
        val song = files.song("a", "flac").writeBytes(4)

        repo.forgetDeletedSongs(listOf("a"))

        assertFalse(song.exists())
        assertTrue(repo.pins.first().isEmpty())
        assertEquals(1, canceled)
    }

    @Test
    fun songMissingFromLibraryKeepsItsFileOnRefresh() = exercise { repo, files ->
        responses["/api/tracks?ids=a"] = JSONArray(listOf(track("a"))).toString()
        val pin = repo.pin(PinKind.SONG, "a", "a", "Artist")
        val song = files.song("a", "flac").writeBytes(4)
        setDownload("a", DownloadState.DONE, 4)

        assertEquals(SongRemoval.NeedsConfirmation, repo.removeSong("a", allowFileRemoval = false))
        assertTrue(song.exists())
        responses["/api/tracks?ids=a"] = "[]"
        responses["/api/search?q=a%20Artist"] = """{"artists":[],"albums":[],"tracks":[]}"""
        repo.resolve(pin)

        assertTrue(song.exists())
        assertEquals(listOf("a"), trackIds(PinKind.SONG, "a"))
        assertEquals(setOf("a"), repo.downloadedTrackIds.first())
        assertEquals(setOf("a"), repo.songPinIds.first())
        assertEquals(PinState.Done, repo.state(PinKind.SONG, "a").first())
        assertEquals(11L, repo.savedSongs.first().single().missingSince)
        assertEquals(DownloadState.DONE, repo.savedSongs.first().single().state)
    }

    @Test
    fun aMissingSongCannotBePinnedButAnExistingMissingPinKeepsItsNewTitle() = exercise { repo, _ ->
        responses["/api/tracks?ids=a"] = "[]"
        val error = runCatching { repo.pin(PinKind.SONG, "a", "Original title") }.exceptionOrNull()
        assertTrue(error is LibraryError.Server)
        assertTrue(repo.pinSnapshot().isEmpty())

        responses["/api/tracks?ids=a"] = JSONArray(listOf(track("a"))).toString()
        repo.pin(PinKind.SONG, "a", "Original title")
        responses["/api/tracks?ids=a"] = "[]"
        responses["/api/search?q=a%20Artist"] = """{"artists":[],"albums":[],"tracks":[]}"""
        repo.resolve(repo.pinSnapshot().single())
        val missing = repo.pinSnapshot().single()

        val updated = repo.pin(PinKind.SONG, "a", "New title")

        assertEquals(missing.copy(title = "New title"), updated)
        assertEquals(updated, repo.pinSnapshot().single())
    }

    @Test
    fun downloadedIdsEmitOnlyForFinishedTracksRegardlessOfPinKind() = exercise { repo, _ ->
        serveAlbum("album1", track("a"), track("b"), track("c"))
        repo.pin(PinKind.ALBUM, "album1", "Album")

        coroutineScope {
            val updates = Channel<Set<String>>(Channel.UNLIMITED)
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                repo.downloadedTrackIds.collect { updates.send(it) }
            }
            try {
                withTimeout(5_000) {
                    assertEquals(emptySet<String>(), updates.receive())
                    setDownload("a", DownloadState.RUNNING, 2)
                    setDownload("b", DownloadState.FAILED, 0)
                    setDownload("c", DownloadState.DONE, 4)
                    assertEquals(setOf("c"), updates.receive())
                    setDownload("a", DownloadState.DONE, 4)
                    assertEquals(setOf("a", "c"), updates.receive())
                    repo.unpin(PinKind.ALBUM, "album1")
                    assertEquals(emptySet<String>(), updates.receive())
                }
            } finally {
                collector.cancel()
            }
        }
    }

    @Test
    fun removingLastPinDeletesSongsPartialFilesAndBothCoverSizes() = exercise { repo, files ->
        serveAlbum("album1", track("a"))
        repo.pin(PinKind.ALBUM, "album1", "Album")
        val saved = listOf(
            files.song("a", "flac").writeBytes(4),
            files.partialSong("a", "flac").writeBytes(2),
            files.cover("album1", 320).writeBytes(5),
            files.cover("album1", 600).writeBytes(7),
        )
        assertEquals(18L, repo.spaceUsed.first())

        repo.unpin(PinKind.ALBUM, "album1")

        assertTrue(saved.none(File::exists))
        assertTrue(storage.trackRows.isEmpty())
        assertTrue(storage.downloadRows.isEmpty())
        assertTrue(storage.coverRows.isEmpty())
        assertTrue(repo.pins.first().isEmpty())
        assertEquals(0L, repo.spaceUsed.first())
        assertEquals(1, canceled)
    }

    @Test
    fun refreshDropsOnlyUnreferencedTracksAndCovers() = exercise { repo, files ->
        serveAlbum("album1", track("a"), track("shared"))
        servePlaylist(track("a"), track("b", "album2"), track("shared"))
        repo.pin(PinKind.ALBUM, "album1", "Album")
        val playlist = repo.pin(PinKind.PLAYLIST, "Road trip", "Road trip")
        val shared = files.song("shared", "flac").writeBytes(4)
        val removed = files.song("b", "flac").writeBytes(5)
        val cover = files.cover("album2", 600).writeBytes(8)
        servePlaylist(track("a"))
        time = 20

        repo.resolve(playlist)

        assertEquals(listOf("a"), trackIds(playlist.kind, playlist.key))
        assertTrue(shared.exists())
        assertFalse(removed.exists())
        assertFalse(cover.exists())
        assertNull(storage.downloadRows["b"])
        assertEquals(setOf("album1"), storage.coverRows.values.map { it.albumId }.toSet())
        assertEquals(playlist.copy(lastResolvedAt = 20L), storage.pins().find(playlist.kind, playlist.key))
        assertEquals(3, enqueued)
    }

    @Test
    fun progressAndRefreshUseDownloadRowsAndFinishedFiles() = exercise { repo, files ->
        serveAlbum("album1", track("a"), track("b"))
        val pin = repo.pin(PinKind.ALBUM, "album1", "Album")
        val state = repo.state(pin.kind, pin.key)
        val saved = files.song("a", "flac").writeBytes(4)
        setDownload("a", DownloadState.DONE, 4)
        setDownload("b", DownloadState.RUNNING, 2)
        assertEquals(PinState.Downloading(1, 2, 6), state.first())
        setDownload("b", DownloadState.FAILED, 2, "Token rejected.")
        assertEquals(PinState.Failed("Token rejected."), state.first())

        repo.resolve(pin)

        assertEquals(PinState.Queued(1, 2), state.first())
        assertEquals(2L, storage.downloadRows.getValue("b").bytes)
        assertEquals(DownloadState.DONE, storage.downloadRows.getValue("a").state)

        assertTrue(saved.delete())
        repo.resolve(pin)

        assertEquals(PinState.Queued(0, 2), state.first())
        assertEquals(0L, storage.downloadRows.getValue("a").bytes)
    }

    @Test
    fun emptyPlaylistIsDoneAndCannotBeResurrectedByRefresh() = exercise { repo, _ ->
        servePlaylist()
        val pin = repo.pin(PinKind.PLAYLIST, "Road trip", "Road trip")
        assertEquals(PinState.Done, repo.state(pin.kind, pin.key).first())

        repo.unpin(pin.kind, pin.key)
        repo.resolve(pin)

        assertEquals(PinState.None, repo.state(pin.kind, pin.key).first())
        assertEquals(1, enqueued)
    }

    @Test
    fun unsafeLibraryIdLeavesExistingResolutionIntact() {
        exercise { repo, _ ->
            serveAlbum("album1", track("valid"))
            val pin = repo.pin(PinKind.ALBUM, "album1", "Album")
            serveAlbum("album1", track("../escape"))
            val result = runCatching { repo.resolve(pin) }

            assertTrue(result.exceptionOrNull() is IllegalArgumentException)
            assertEquals(listOf("valid"), trackIds(pin.kind, pin.key))
            assertEquals(setOf("valid"), storage.downloadRows.keys)
            assertEquals(1, enqueued)
        }
    }

    @Test
    fun filePathsRejectUnsafeIdsAndExtensions() {
        val root = folder.root
        val files = OfflineFileStore(root)
        val unsafeIds = listOf(
            "", ".", "..", ".hidden", "../escape", "a..b", "a.flac", "/a", "a/b", "a\\b",
            "a\u0000b", "a%2fb", "a".repeat(201),
        )
        for (id in unsafeIds) {
            assertThrows(IllegalArgumentException::class.java) { files.song(id, "flac") }
            assertThrows(IllegalArgumentException::class.java) { files.partialSong(id, "flac") }
            assertThrows(IllegalArgumentException::class.java) { files.cover(id, 320) }
        }
        assertThrows(IllegalArgumentException::class.java) { files.song("ok", "../flac") }
        assertThrows(IllegalArgumentException::class.java) { files.cover("ok", 160) }
        assertEquals(root.resolve("songs/a-1_2.flac"), files.song("a-1_2", "flac"))
        assertEquals(root.resolve("songs/a-1_2.flac.part"), files.partialSong("a-1_2", "flac"))
        assertEquals(root.resolve("covers/a-1_2-600.jpg"), files.cover("a-1_2", 600))
    }

    private fun exercise(block: suspend (OfflineRepository, FileStore) -> Unit) {
        FakeLibrary { request ->
            val uri = request.requestURI
            val json = when {
                uri.path == "/api/status" -> STATUS_JSON
                uri.rawQuery == null -> responses[uri.path]
                else -> responses["${uri.path}?${uri.rawQuery}"]
            }
            if (json == null) request.reply(404, """{"error":"Missing fixture"}""") else request.reply(200, json)
        }.use { library ->
            val files = OfflineFileStore(folder.root)
            val client = LibraryClient(library.address, FakeTokenStore())
            val scheduler = object : DownloadScheduler {
                override suspend fun enqueue() { enqueued++ }
                override suspend fun cancelAll() { canceled++ }
            }
            val repo = OfflineRepository(storage, files, { client }, scheduler) { time }
            runBlocking { block(repo, files) }
        }
    }

    private suspend fun setDownload(id: String, state: DownloadState, bytes: Long, error: String? = null) {
        storage.transaction {
            val row = storage.downloadRows.getValue(id)
            storage.downloads().update(row.copy(state = state, bytes = bytes, error = error))
        }
    }

    private suspend fun trackIds(kind: PinKind, key: String) = storage.pins().tracks(kind, key).map { it.id }

    private fun serveAlbum(id: String, vararg tracks: JSONObject) {
        responses["/api/albums/$id"] = album(id, tracks.size)
            .put("trackList", JSONArray(tracks.toList())).toString()
    }

    private fun servePlaylist(vararg tracks: JSONObject, missing: Int = 0) {
        responses["/api/playlists/Road trip"] = JSONObject()
            .put("name", "Road trip").put("count", tracks.size).put("missing", missing)
            .put("tracks", JSONArray(tracks.toList())).toString()
    }

    private fun album(id: String, tracks: Int) = JSONObject()
        .put("id", id).put("name", "Album").put("artist", "Artist").put("artistId", "artist")
        .put("tracks", tracks).put("duration", 12.5 * tracks)

    private fun track(id: String, album: String = "album1", number: Int = 1) = JSONObject()
        .put("id", id).put("path", "Artist/Album/$id.FLAC").put("title", id).put("artist", "Artist")
        .put("albumArtist", "Artist").put("album", "Album").put("albumId", album)
        .put("artistId", "artist").put("duration", 12.5).put("number", number)

    private fun File.writeBytes(size: Int): File = apply {
        parentFile?.mkdirs()
        writeBytes(ByteArray(size))
    }
}
