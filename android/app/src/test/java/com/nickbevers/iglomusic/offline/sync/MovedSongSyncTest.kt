package com.nickbevers.iglomusic.offline.sync

import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.PinKind.ALBUM
import com.nickbevers.iglomusic.offline.db.PinKind.SONG
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MovedSongSyncTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun movedAlbumSongKeepsTheDownloadAndCover() = exercise {
        album("a", "old")
        pin(ALBUM, "a")
        val old = download("old")
        val cover = files.cover("a", 320).apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(2))
        }
        for (size in listOf(320, 600)) {
            val row = checkNotNull(storage.covers().find("a", size))
            storage.covers().update(row.copy(state = DownloadState.DONE))
        }
        val enqueuedBefore = enqueued
        albumTracks("a", track("new", title = "old", duration = 12.55))

        runSync()

        assertFalse(old.exists())
        assertArrayEquals(byteArrayOf(1), files.song("new", "flac").readBytes())
        assertArrayEquals(byteArrayOf(2), cover.readBytes())
        assertEquals(DownloadState.DONE, storage.covers().find("a", 320)?.state)
        assertEquals(DownloadState.DONE, storage.downloadRows.getValue("new").state)
        assertNull(storage.downloadRows["old"])
        assertEquals(listOf("new"), tracks(ALBUM, "a"))
        assertEquals(enqueuedBefore, enqueued)
        assertEquals(mapOf("old" to "new"), moved)
    }

    @Test
    fun twoMatchingNewSongsMakeAnAlbumMoveAmbiguous() = exercise {
        album("a", "old")
        pin(ALBUM, "a")
        val old = download("old")
        albumTracks("a", track("first", title = "old"), track("second", title = "old"))

        runSync()

        assertFalse(old.exists())
        assertEquals(
            mapOf("first" to DownloadState.QUEUED, "second" to DownloadState.QUEUED),
            storage.downloadRows.mapValues { it.value.state },
        )
        assertTrue(moved.isEmpty())
    }

    @Test
    fun twoMatchingOldSongsMakeAnAlbumMoveAmbiguous() = exercise {
        albumTracks("a", track("first", title = "same"), track("second", title = "same"))
        pin(ALBUM, "a")
        download("first")
        download("second")
        albumTracks("a", track("new", title = "same"))

        runSync()

        assertEquals(DownloadState.QUEUED, storage.downloadRows.getValue("new").state)
        assertTrue(moved.isEmpty())
    }

    @Test
    fun durationOutsideToleranceDoesNotMatch() = exercise {
        album("a", "old")
        pin(ALBUM, "a")
        val old = download("old")
        albumTracks("a", track("new", title = "old", duration = 12.551))

        runSync()

        assertFalse(old.exists())
        assertEquals(DownloadState.QUEUED, storage.downloadRows.getValue("new").state)
        assertTrue(moved.isEmpty())
    }

    @Test
    fun matchingBlankTitlesNeverReuseAFile() = exercise {
        albumTracks("a", track("old", title = " "))
        pin(ALBUM, "a")
        val old = download("old")
        albumTracks("a", track("new", title = " "))

        runSync()

        assertFalse(old.exists())
        assertEquals(DownloadState.QUEUED, storage.downloadRows.getValue("new").state)
        assertTrue(moved.isEmpty())
    }

    @Test
    fun anOldRowWithoutMoveTagsDoesNotMatch() = exercise {
        album("a", "old")
        pin(ALBUM, "a")
        val old = download("old")
        val row = storage.trackRows.getValue("old")
        storage.trackRows["old"] = row.copy(albumArtist = null, disc = null)
        albumTracks("a", track("new", title = "old"))

        runSync()

        assertFalse(old.exists())
        assertEquals(DownloadState.QUEUED, storage.downloadRows.getValue("new").state)
        assertTrue(moved.isEmpty())
    }

    @Test
    fun anotherPinKeepsItsOldFileAndTheReplacementIsQueued() = exercise {
        album("a", "old")
        album("b", "old")
        pin(ALBUM, "a")
        pin(ALBUM, "b")
        val old = download("old")
        albumTracks("a", track("new", album = "b", title = "old"))

        runSync()

        assertTrue(old.exists())
        assertEquals(DownloadState.DONE, storage.downloadRows.getValue("old").state)
        assertEquals(DownloadState.QUEUED, storage.downloadRows.getValue("new").state)
        assertTrue(moved.isEmpty())
    }

    @Test
    fun movedSongPinIsRekeyedUsingSearch() = exercise {
        songs("old")
        pin(SONG, "old")
        val original = checkNotNull(saved(SONG, "old"))
        val old = download("old")
        respond("/api/tracks?ids=old", "[]")
        search("old Artist", track("new", title = "old"))

        runSync()

        assertTrue("/api/search?q=old%20Artist" in requests)
        assertNull(saved(SONG, "old"))
        val replacement = checkNotNull(saved(SONG, "new"))
        assertEquals(original.title, replacement.title)
        assertEquals(original.createdAt, replacement.createdAt)
        assertNull(replacement.missingSince)
        assertFalse(old.exists())
        assertArrayEquals(byteArrayOf(1), files.song("new", "flac").readBytes())
        assertEquals(DownloadState.DONE, storage.downloadRows.getValue("new").state)
        assertEquals(mapOf("old" to "new"), moved)
    }

    @Test
    fun twoSearchMatchesLeaveTheSongPinAndFileInPlace() = exercise {
        songs("old")
        pin(SONG, "old")
        val old = download("old")
        respond("/api/tracks?ids=old", "[]")
        search("old Artist", track("first", title = "old"), track("second", title = "old"))

        runSync()

        assertEquals(listOf("old"), tracks(SONG, "old"))
        assertTrue(saved(SONG, "old")?.missingSince != null)
        assertTrue(old.exists())
        assertEquals(setOf("old"), storage.downloadRows.keys)
        assertTrue(moved.isEmpty())
    }

    @Test
    fun searchDoesNotRekeyOntoAnExistingSongPin() = exercise {
        songs("old")
        pin(SONG, "old")
        val old = download("old")
        songs("new")
        pin(SONG, "new")
        val existing = checkNotNull(saved(SONG, "new"))
        respond("/api/tracks?ids=old,new", "[${track("new", title = "old")}]")
        search("old Artist", track("new", title = "old"))

        runSync()

        assertTrue(saved(SONG, "old")?.missingSince != null)
        assertEquals(existing.createdAt, saved(SONG, "new")?.createdAt)
        assertTrue(old.exists())
        assertTrue(moved.isEmpty())
    }

    private fun exercise(block: suspend PinSyncFixture.() -> Unit) {
        PinSyncFixture(folder.root).use { fixture -> runBlocking { fixture.block() } }
    }
}
