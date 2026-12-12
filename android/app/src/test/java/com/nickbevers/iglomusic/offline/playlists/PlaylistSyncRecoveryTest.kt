package com.nickbevers.iglomusic.offline.playlists

import com.nickbevers.iglomusic.library.STATUS_JSON
import com.nickbevers.iglomusic.offline.db.PinKind.PLAYLIST
import com.nickbevers.iglomusic.offline.db.PlaylistConflict.CANNOT_SAVE
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlaylistSyncRecoveryTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun rescanRefreshesCleanEntriesAtSameVersion() = fixture {
        val id = seeded()
        repository.pin(id)
        reply("GET", "status", JSONObject(STATUS_JSON).put("scanned", "later").toString())
        detail(playlist("v1", "moved"))
        sync.run()
        assertEquals(listOf("moved"), dao.entries(id).map { it.trackId })
        assertEquals(listOf("moved"), storage.pins().tracks(PLAYLIST, "server-id").map { it.id })
        assertEquals("v1", row(id).playlist.baseVersion)
        assertFalse(row(id).playlist.dirty)
    }

    @Test
    fun rejectedPutRecordsBothCopiesAndStopsAutomaticWrites() = fixture {
        val id = seeded()
        repository.addTracks(id, listOf(track("extra")))
        detail(playlist("v1", "moved"))
        reply("PUT", "playlists/mix", """{"error":"no track with ID first"}""", 400)
        sync.run()
        val conflict = row(id)
        assertEquals(CANNOT_SAVE, conflict.playlist.conflict)
        assertEquals(listOf("first", "extra"), conflict.entries.map { it.trackId })
        assertEquals(listOf("moved"), conflict.remoteEntries.map { it.trackId })
        sync.run()
        assertEquals(1, writes.size)
        assertEquals(conflict, row(id))
        repository.keepShare(id)
        assertNull(row(id).playlist.conflict)
        assertEquals(listOf("moved"), dao.entries(id).map { it.trackId })
    }

    @Test
    fun rejectedPutStillShowsConflictIfItsFollowUpReadFails() = fixture {
        val id = seeded()
        repository.addTracks(id, listOf(track("extra")))
        reply("PUT", "playlists/mix", """{"error":"rejected"}""", 400)
        reply("GET", "playlists/mix", code = 503)
        sync.run()
        assertEquals(CANNOT_SAVE, row(id).playlist.conflict)
        assertNull(row(id).remote)
        detail(playlist("v1", "moved"))
        repository.keepShare(id)
        assertEquals(listOf("moved"), dao.entries(id).map { it.trackId })
    }

    @Test
    fun recognizesLostPutResponseByTheExactOrderedContents() = fixture {
        val id = seeded(playlist("v1", "first", unavailableAt = 1))
        repository.addTracks(id, listOf(track("extra")))
        reply("PUT", "playlists/mix", code = 503)
        sync.run()
        assertTrue(row(id).playlist.dirty)

        val saved = playlist("v2", "first", "extra", unavailableAt = 1)
        inventory(saved)
        detail(saved)
        sync.run()
        assertEquals(1, writes.size)
        assertEquals("v2", row(id).playlist.baseVersion)
        assertNull(row(id).playlist.conflict)
        assertFalse(row(id).playlist.dirty)
        assertEquals(listOf("first", "missing", "extra"), dao.entries(id).map { it.trackId })
    }

    @Test
    fun adoptsEmptyPlaylistFromLostPostResponseWithoutCreatingDuplicate() = fixture {
        val id = repository.create("Mix")
        repository.addTracks(id, listOf(track("extra")))
        reply("POST", "playlists", code = 503)
        sync.run()
        assertNull(row(id).playlist.serverId)

        val created = playlist("empty", name = "mix")
        inventory(created)
        detail(created)
        reply("PUT", "playlists/mix", playlist("saved", "extra").toString())
        sync.run()
        assertEquals(listOf("POST", "PUT"), writes.map { it.method })
        assertEquals(id, dao.all().single().localId)
        assertEquals("server-id", row(id).playlist.serverId)
        assertEquals("saved", row(id).playlist.baseVersion)
        assertFalse(row(id).playlist.dirty)
    }

    @Test
    fun editCompletesDuringFetchAndStaleFetchCannotReplaceIt() = fixture {
        val id = seeded()
        reply("GET", "status", JSONObject(STATUS_JSON).put("scanned", "later").toString())
        detail(playlist("v1", "moved"))
        whileRequestOpen("GET", "playlists/mix") {
            repository.addTracks(id, listOf(track("phone")))
            assertEquals(listOf("first", "phone"), dao.entries(id).map { it.trackId })
        }
        assertEquals(listOf("first", "phone"), dao.entries(id).map { it.trackId })
        assertTrue(row(id).playlist.dirty)
    }

    @Test
    fun editCompletesDuringPutAndKeepsTheAcceptedVersionForItsNextWrite() = fixture {
        val id = seeded()
        repository.addTracks(id, listOf(track("first-edit")))
        reply("PUT", "playlists/mix", playlist("v2", "first", "first-edit").toString())
        whileRequestOpen("PUT", "playlists/mix") {
            repository.addTracks(id, listOf(track("second-edit")))
        }
        assertEquals("v2", row(id).playlist.baseVersion)
        assertTrue(row(id).playlist.dirty)
        assertEquals(listOf("first", "first-edit", "second-edit"), dao.entries(id).map { it.trackId })

        inventory(playlist("v2"))
        reply("PUT", "playlists/mix", playlist("v3", "first", "first-edit", "second-edit").toString())
        sync.run()
        assertEquals("\"v2\"", writes.last().match)
        assertFalse(row(id).playlist.dirty)
    }

    @Test
    fun moveAndSyncPreserveDistinctEntryIdsForDuplicateTracksAndUpdatePinTitle() = fixture {
        val id = seeded(playlist("v1", "first", "first", "last"))
        val before = dao.entries(id).map { it.entryId }
        assertEquals(3, before.distinct().size)
        repository.pin(id)
        repository.move(id, 1, 2)
        repository.rename(id, "new")
        assertEquals("new", storage.pins().find(PLAYLIST, "server-id")!!.title)
        val moved = listOf(before[0], before[2], before[1])
        assertEquals(moved, dao.entries(id).map { it.entryId })
        reply("POST", "playlists/mix/rename", playlist("v1", name = "new").toString())
        reply("PUT", "playlists/new", playlist("v2", "first", "last", "first", name = "new").toString())
        sync.run()
        assertEquals(moved, dao.entries(id).map { it.entryId })
    }

    private suspend fun PlaylistFixture.whileRequestOpen(
        method: String,
        path: String,
        edit: suspend () -> Unit,
    ) = coroutineScope {
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        beforeReply = { request ->
            if (request.method == method && request.path == path) {
                entered.complete(Unit)
                release.await(4, TimeUnit.SECONDS)
            }
        }
        val pass = async { sync.run() }
        try {
            withTimeout(3_000) {
                entered.await()
                edit()
            }
        } finally {
            release.countDown()
            beforeReply = {}
        }
        pass.await()
    }

    private fun fixture(block: suspend PlaylistFixture.() -> Unit) {
        PlaylistFixture(folder.newFolder()).use { runBlocking { it.block() } }
    }
}
