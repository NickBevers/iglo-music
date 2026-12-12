package com.nickbevers.iglomusic.offline.playlists

import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind.PLAYLIST
import com.nickbevers.iglomusic.offline.db.PlaylistConflict.BOTH_CHANGED
import com.nickbevers.iglomusic.offline.db.PlaylistConflict.DELETED_ON_PHONE
import com.nickbevers.iglomusic.offline.db.PlaylistConflict.DELETED_ON_SHARE
import com.nickbevers.iglomusic.offline.db.PlaylistConflict.NAME_TAKEN
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlaylistSyncTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun importsServerOnlyPlaylistWithUnavailableLinesAndDoesNotRefetchSameVersion() = fixture {
        val detail = playlist("v1", "first", "last", unavailableAt = 1)
        val id = seeded(detail)
        val saved = repository.observe(id).first()!!
        assertEquals(listOf("first", "missing", "last"), saved.entries.map { it.trackId })
        assertEquals("Missing song", saved.entries[1].title)
        assertTrue(saved.entries[1].unavailable)
        assertEquals("v1", saved.playlist.baseVersion)
        assertFalse(saved.playlist.dirty)
        sync.run()
        assertEquals(listOf("status", "playlists"), requests.map { it.path })
        assertEquals(saved, row(id))
    }

    @Test
    fun updatesCleanCopyAndTracksShareRenameByIdEvenAtSameVersion() = fixture {
        val id = seeded()
        val updated = playlist("v2", "latest", name = "new")
        inventory(updated)
        detail(updated)
        sync.run()
        assertEquals("new", row(id).playlist.name)
        assertEquals("v2", row(id).playlist.baseVersion)
        assertEquals(listOf("latest"), dao.entries(id).map { it.trackId })
        inventory(playlist("v2", name = "newer"))
        sync.run()
        assertEquals("newer", row(id).playlist.name)
        assertEquals(listOf("latest"), dao.entries(id).map { it.trackId })
    }

    @Test
    fun pinnedPlaylistSyncStoresSizesAndReusesBothMovedFiles() = fixture {
        fun sized(version: String, first: String, second: String) = playlist(version, first, second).apply {
            getJSONArray("tracks").getJSONObject(0).put("title", "Song").put("size", 1)
            getJSONArray("tracks").getJSONObject(1).put("title", "Song").put("size", 2)
        }

        val id = seeded(sized("v1", "oldA", "oldB"))
        repository.pin(id)
        val sameTracks = sized("v2", "oldA", "oldB")
        inventory(sameTracks)
        detail(sameTracks)
        sync.run()
        assertEquals(1L, storage.trackRows.getValue("oldA").size)
        assertEquals(2L, storage.trackRows.getValue("oldB").size)
        for ((trackId, bytes) in listOf("oldA" to byteArrayOf(1), "oldB" to byteArrayOf(2, 2))) {
            files.song(trackId, "flac").apply {
                parentFile?.mkdirs()
                writeBytes(bytes)
            }
            storage.downloadRows[trackId] = storage.downloadRows.getValue(trackId).copy(state = DownloadState.DONE)
        }

        val moved = sized("v3", "newB", "newA")
        inventory(moved)
        detail(moved)
        sync.run()

        assertEquals(DownloadState.DONE, storage.downloadRows.getValue("newA").state)
        assertEquals(DownloadState.DONE, storage.downloadRows.getValue("newB").state)
        assertArrayEquals(byteArrayOf(1), files.song("newB", "flac").readBytes())
        assertArrayEquals(byteArrayOf(2, 2), files.song("newA", "flac").readBytes())
    }

    @Test
    fun offlineEditQueuesPinnedSongAndSyncRenamesThenPutsExactPositions() = fixture {
        val start = playlist("v1", "first", "last", unavailableAt = 1)
        val id = seeded(start)
        repository.pin(id)
        online = false
        repository.rename(id, "new")
        repository.addTracks(id, listOf(track("extra")))
        repository.move(id, 3, 0)
        repository.removeAt(id, 1)
        assertEquals(4, syncRequests)
        assertTrue(requests.isEmpty())
        assertEquals(listOf("extra", "missing", "last"), dao.entries(id).map { it.trackId })
        assertEquals(listOf(0, 1, 2), dao.entries(id).map { it.position })
        assertEquals(DownloadState.QUEUED, storage.downloadRows.getValue("extra").state)
        assertTrue(scheduledDownloads > 0)
        assertEquals(listOf("extra", "last"), storage.pins().tracks(PLAYLIST, "server-id").map { it.id })

        online = true
        reply("POST", "playlists/mix/rename", playlist("renamed", name = "new").toString())
        reply("PUT", "playlists/new", playlist("v2", "extra", "last", name = "new", unavailableAt = 1).toString())
        sync.run()
        assertEquals(listOf("POST", "PUT"), writes.map { it.method })
        assertEquals(listOf("\"v1\"", "\"renamed\""), writes.map { it.match })
        assertEquals("new", JSONObject(writes.first().body).getString("name"))
        val body = JSONObject(writes.last().body)
        assertTrue(body.getBoolean("exact"))
        assertEquals("""["extra","missing","last"]""", body.getJSONArray("tracks").toString())
        assertTrue(writes.all { it.requestFlag == "1" })
        assertEquals("v2", row(id).playlist.baseVersion)
        assertFalse(row(id).playlist.dirty)
        assertFalse(row(id).playlist.nameDirty)
    }

    @Test
    fun dirtyAndChangedStoresShareSnapshotAndSkipsLaterPassesUntilUserChooses() = fixture {
        val id = seeded()
        repository.addTracks(id, listOf(track("phone")))
        val changed = playlist("v2", "share", unavailableAt = 0)
        inventory(changed)
        detail(changed)
        sync.run()
        assertTrue(writes.isEmpty())
        val conflicted = row(id)
        assertEquals(BOTH_CHANGED, conflicted.playlist.conflict)
        assertEquals("v1", conflicted.playlist.baseVersion)
        assertEquals("v2", conflicted.remote!!.version)
        assertEquals(listOf("missing", "share"), conflicted.remoteEntries.map { it.trackId })
        assertEquals(listOf("first", "phone"), conflicted.entries.map { it.trackId })
        inventory(playlist("v3"))
        requests.clear()
        sync.run()
        assertEquals(listOf("status", "playlists"), requests.map { it.path })
        assertEquals(conflicted, row(id))
    }

    @Test
    fun completesPutOnRetryWithoutRepeatingPostAndRekeysLocalPin() = fixture {
        val id = repository.create("mix")
        repository.addTracks(id, listOf(track("new")))
        repository.pin(id)
        reply("POST", "playlists", playlist("empty").toString(), 201)
        reply("PUT", "playlists/mix", code = 503)
        sync.run()
        assertEquals("server-id", row(id).playlist.serverId)
        assertTrue(row(id).playlist.dirty)
        assertNull(storage.pins().find(PLAYLIST, id))
        assertEquals(id, storage.pins().find(PLAYLIST, "server-id")!!.localPlaylistId)
        requests.clear()
        inventory(playlist("empty"))
        reply("PUT", "playlists/mix", playlist("saved", "new").toString())
        sync.run()
        assertEquals(listOf("PUT"), writes.map { it.method })
        assertEquals("\"empty\"", writes.single().match)
        assertEquals("saved", row(id).playlist.baseVersion)
        assertFalse(row(id).playlist.dirty)
    }

    @Test
    fun successfulDeleteAndDelete404BothRemoveLocalTombstones() = fixture {
        val first = playlist("v1")
        val second = playlist("v2", name = "other", id = "other-id")
        inventory(first, second)
        detail(first)
        detail(second)
        sync.run()
        for (row in dao.all()) repository.delete(row.localId)
        assertTrue(repository.playlists.first().isEmpty())
        reply("DELETE", "playlists/mix", code = 204)
        reply("DELETE", "playlists/other", """{"error":"Missing"}""", 404)
        sync.run()
        assertEquals(mapOf("playlists/mix" to "\"v1\"", "playlists/other" to "\"v2\""), writes.associate { it.path to it.match })
        assertTrue(writes.all { it.requestFlag == "1" })
        assertTrue(dao.all().isEmpty())
    }

    @Test
    fun alreadyChangedOnShareConflictsWithPendingDeleteWithoutSending() = fixture {
        val id = seeded()
        repository.delete(id)
        val changed = playlist("v2", "share")
        inventory(changed)
        detail(changed)
        sync.run()
        assertTrue(writes.isEmpty())
        assertEquals(DELETED_ON_PHONE, row(id).playlist.conflict)
        assertEquals(id, repository.playlists.first().single().localId)
    }

    @Test
    fun emptyInventoryPreservesSyncedCopiesThenRealAbsenceRemovesCleanAndConflictsDirty() = fixture {
        val first = playlist("v1")
        val second = playlist("v2", name = "other", id = "other-id")
        inventory(first, second)
        detail(first)
        detail(second)
        sync.run()
        val rows = dao.all().associateBy { it.name }
        val clean = rows.getValue("mix").localId
        val dirty = rows.getValue("other").localId
        repository.addTracks(dirty, listOf(track("new")))

        inventory()
        sync.run()
        assertEquals(rows.getValue("mix"), row(clean).playlist)
        assertTrue(row(dirty).playlist.dirty)
        assertNull(row(dirty).playlist.conflict)
        assertTrue(writes.isEmpty())

        val remaining = playlist("v3", name = "remaining", id = "remaining-id")
        inventory(remaining)
        detail(remaining)
        sync.run()
        assertNull(dao.find(clean))
        assertEquals(DELETED_ON_SHARE, row(dirty).playlist.conflict)
        assertEquals(listOf("new"), dao.entries(dirty).map { it.trackId })
    }

    @Test
    fun usesLibraryGuardAndContinuesAfterAnIndividualPlaylistFails() = fixture {
        val broken = playlist("v1", name = "broken", id = "broken-id")
        val healthy = playlist("v1")
        inventory(broken, healthy)
        detail(healthy)
        reply("GET", "playlists/broken", code = 503)
        for (status in listOf(
            """{"tracks":0,"albums":0,"artists":0,"genres":0,"scanning":false}""",
            """{"tracks":1,"albums":1,"artists":1,"genres":0,"scanning":true}""",
            """{"tracks":1,"albums":1,"artists":1,"genres":0,"scanning":false,"error":"share"}""",
        )) {
            requests.clear()
            reply("GET", "status", status)
            sync.run()
            assertEquals(listOf("status"), requests.map { it.path })
            assertTrue(dao.all().isEmpty())
        }
        reply("GET", "status", com.nickbevers.iglomusic.library.STATUS_JSON)
        sync.run()
        assertEquals("mix", dao.all().single().name)
    }

    @Test
    fun existingBrowseCanPinByNameBeforeSyncThenResolveOffline() = fixture {
        detail(playlist("v1", "first", unavailableAt = 1))
        val pin = downloads.pin(PLAYLIST, "mix", "Mix")
        assertEquals("server-id", pin.key)
        assertEquals(dao.all().single().localId, pin.localPlaylistId)
        assertEquals(listOf("first", "missing"), dao.entries(pin.localPlaylistId!!).map { it.trackId })

        online = false
        requests.clear()
        downloads.resolve(pin)
        assertEquals(listOf("first"), storage.pins().tracks(PLAYLIST, pin.key).map { it.id })
        assertTrue(requests.isEmpty())
        downloads.unpin(PLAYLIST, "mix")
        assertNull(storage.pins().find(PLAYLIST, pin.key))
    }

    @Test
    fun upgradesLegacyPinOnceAndRefreshesFromLocalCopyAfterSync() = fixture {
        storage.pins().upsert(PinEntity(PLAYLIST, "mix", "Pinned title", null, 47, null))
        val id = seeded()
        assertNull(storage.pins().find(PLAYLIST, "mix"))
        val pin = storage.pins().find(PLAYLIST, "server-id")!!
        assertEquals("mix", pin.title)
        assertEquals(47L, pin.createdAt)
        assertEquals(id, pin.localPlaylistId)
        val changed = playlist("v2", "fresh", unavailableAt = 1)
        inventory(changed)
        detail(changed)
        sync.run()
        assertEquals(listOf("fresh"), storage.pins().tracks(PLAYLIST, "server-id").map { it.id })
        assertEquals(DownloadState.QUEUED, storage.downloadRows.getValue("fresh").state)
        assertEquals(47L, storage.pins().find(PLAYLIST, "server-id")!!.createdAt)
        assertNull(storage.pins().find(PLAYLIST, "mix"))
    }

    @Test
    fun pinFollowsTheServerIdWhenItsSharePlaylistReappears() = fixture {
        val originalId = seeded()
        repository.pin(originalId)
        val remaining = playlist("v1", name = "other", id = "other-id")
        inventory(remaining)
        detail(remaining)
        sync.run()
        assertNull(dao.find(originalId))
        assertNotNull(storage.pins().find(PLAYLIST, "server-id")!!.missingSince)

        val returning = playlist("v2", "returning")
        inventory(remaining, returning)
        detail(returning)
        sync.run()
        val pin = storage.pins().find(PLAYLIST, "server-id")!!
        assertEquals(dao.localIdForServer("server-id"), pin.localPlaylistId)
        assertNotEquals(originalId, pin.localPlaylistId)
        assertNull(pin.missingSince)
        assertEquals(listOf("returning"), storage.pins().tracks(PLAYLIST, pin.key).map { it.id })
    }

    @Test
    fun classifiesConflictsFromPutRenameAndDelete412() = fixture {
        for (method in listOf("PUT", "POST", "DELETE")) {
            val id = seeded()
            when (method) {
                "PUT" -> repository.addTracks(id, listOf(track("phone")))
                "POST" -> repository.rename(id, "new")
                "DELETE" -> repository.delete(id)
            }
            val path = if (method == "POST") "playlists/mix/rename" else "playlists/mix"
            reply(method, path, playlist("remote", "share", unavailableAt = 0).toString(), 412)
            sync.run()
            assertEquals(method, writes.single().method)
            assertEquals("\"v1\"", writes.single().match)
            val row = row(id)
            assertEquals(if (method == "DELETE") DELETED_ON_PHONE else BOTH_CHANGED, row.playlist.conflict)
            assertEquals("remote", row.remote!!.version)
            assertEquals(listOf("missing", "share"), row.remoteEntries.map { it.trackId })
            dao.delete(id)
        }
    }

    @Test
    fun createAndRename409BecomeNameTakenConflicts() = fixture {
        val local = repository.create("taken")
        reply("POST", "playlists", """{"error":"Name taken"}""", 409)
        sync.run()
        assertEquals(NAME_TAKEN, row(local).playlist.conflict)
        assertNull(row(local).playlist.serverId)
        dao.delete(local)

        val id = seeded()
        repository.rename(id, "taken")
        reply("POST", "playlists/mix/rename", """{"error":"Name taken"}""", 409)
        sync.run()
        assertEquals(NAME_TAKEN, row(id).playlist.conflict)
        assertEquals("server-id", row(id).playlist.serverId)
        assertEquals(1, writes.size)
    }

    private fun fixture(block: suspend PlaylistFixture.() -> Unit) {
        PlaylistFixture(folder.newFolder()).use { runBlocking { it.block() } }
    }
}
