package com.nickbevers.iglomusic.offline.playlists

import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind.PLAYLIST
import com.nickbevers.iglomusic.offline.db.PlaylistConflict.DELETED_ON_PHONE
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlaylistDeleteDownloadTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun deletingOfflineUnpinsPlaylistAndRemovesOnlyUnsharedFiles() = fixture {
        val id = seeded(playlist("v1", "solo", "shared"))
        val pin = repository.pin(id)
        val other = repository.create("Other")
        repository.addTracks(other, listOf(track("shared")))
        val otherPin = repository.pin(other)
        val solo = finishDownload("solo")
        val shared = finishDownload("shared")

        online = false
        assertTrue(repository.hasDownload(row(id).playlist).first())
        repository.delete(id)

        val deleted = row(id).playlist
        assertTrue(deleted.deleted)
        assertTrue(deleted.dirty)
        assertFalse(repository.hasDownload(deleted).first())
        assertNull(storage.pins().find(PLAYLIST, pin.key))
        assertEquals(otherPin, storage.pins().find(PLAYLIST, otherPin.key))
        assertFalse(solo.exists())
        assertNull(storage.downloads().find("solo"))
        assertTrue(shared.isFile)
        assertEquals(DownloadState.DONE, storage.downloads().find("shared")?.state)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun deletingOfflineAlsoRemovesALegacyNamePin() = fixture {
        val id = seeded()
        val playlist = row(id).playlist
        storage.pins().upsert(PinEntity(PLAYLIST, playlist.name, playlist.name, null, clock, null))
        assertTrue(repository.hasDownload(playlist).first())

        online = false
        repository.delete(id)

        assertNull(storage.pins().find(PLAYLIST, playlist.name))
        assertTrue(row(id).playlist.deleted)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun deletingOnTheShareMarksThePinMissingAndKeepsItsFiles() = fixture {
        val id = seeded()
        val pin = repository.pin(id)
        val file = finishDownload("first")
        val remaining = playlist("v1", name = "other", id = "other-id")
        inventory(remaining)
        detail(remaining)

        sync.run()

        assertNull(dao.find(id))
        val missing = storage.pins().find(PLAYLIST, pin.key)
        assertNotNull(missing?.missingSince)
        assertEquals(id, missing?.localPlaylistId)
        assertEquals(listOf("first"), storage.pins().tracks(PLAYLIST, pin.key).map { it.id })
        assertTrue(file.isFile)
        assertEquals(DownloadState.DONE, storage.downloads().find("first")?.state)
    }

    @Test
    fun keepingShareCopyAfterPhoneDeletionRestoresWithoutAPin() = fixture {
        val id = seeded()
        val pin = repository.pin(id)
        val file = finishDownload("first")
        repository.delete(id)
        val updated = playlist("v2", "latest")
        inventory(updated)
        detail(updated)
        sync.run()
        assertEquals(DELETED_ON_PHONE, row(id).playlist.conflict)

        repository.keepShare(id)

        assertFalse(row(id).playlist.deleted)
        assertNull(row(id).playlist.conflict)
        assertEquals(listOf("latest"), dao.entries(id).map { it.trackId })
        assertNull(storage.pins().find(PLAYLIST, pin.key))
        assertFalse(file.exists())
    }

    private suspend fun PlaylistFixture.finishDownload(id: String): File {
        val download = requireNotNull(storage.downloads().find(id))
        storage.downloads().update(download.copy(state = DownloadState.DONE, bytes = 1))
        return files.song(id, "flac").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1))
        }
    }

    private fun fixture(block: suspend PlaylistFixture.() -> Unit) {
        PlaylistFixture(folder.newFolder()).use { runBlocking { it.block() } }
    }
}
