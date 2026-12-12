package com.nickbevers.iglomusic.offline.playlists

import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.offline.db.PinKind.PLAYLIST
import com.nickbevers.iglomusic.offline.db.PlaylistConflict.BOTH_CHANGED
import com.nickbevers.iglomusic.offline.db.PlaylistConflict.DELETED_ON_PHONE
import com.nickbevers.iglomusic.offline.db.PlaylistConflict.DELETED_ON_SHARE
import com.nickbevers.iglomusic.offline.db.PlaylistConflict.NAME_TAKEN
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlaylistResolutionTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun keepPhoneWritesAgainstReviewedVersionAndRenewsConflictWhenShareChangesAgain() = fixture {
        val id = bothChanged()
        reply("PUT", "playlists/mix", playlist("v3", "newer").toString(), 412)
        repository.keepPhone(id)
        assertEquals("\"v2\"", writes.single().match)
        assertEquals(BOTH_CHANGED, row(id).playlist.conflict)
        assertEquals("v3", row(id).remote!!.version)
        assertEquals(listOf("newer"), row(id).remoteEntries.map { it.trackId })

        requests.clear()
        reply("PUT", "playlists/mix", playlist("v4", "first", "phone").toString())
        repository.keepPhone(id)
        assertEquals("\"v3\"", writes.single().match)
        assertEquals("""["first","phone"]""", JSONObject(writes.single().body).getJSONArray("tracks").toString())
        assertNull(row(id).playlist.conflict)
        assertNull(row(id).remote)
        assertTrue(row(id).remoteEntries.isEmpty())
        assertEquals("v4", row(id).playlist.baseVersion)
    }

    @Test
    fun keepPhoneRecreatesMissingShareCopyAndKeepsPin() = fixture {
        val id = deletedOnShare()
        repository.pin(id)
        reply("POST", "playlists", playlist("created", id = "new-id").toString(), 201)
        reply("PUT", "playlists/mix", playlist("saved", "first", "phone", id = "new-id").toString())
        repository.keepPhone(id)
        assertEquals(listOf("POST", "PUT"), writes.map { it.method })
        assertEquals("\"created\"", writes.last().match)
        assertEquals("new-id", row(id).playlist.serverId)
        assertNull(row(id).playlist.conflict)
        assertNull(storage.pins().find(PLAYLIST, "server-id"))
        assertEquals(id, storage.pins().find(PLAYLIST, "new-id")!!.localPlaylistId)
    }

    @Test
    fun keepPhoneDeletesAgainstReviewedVersion() = fixture {
        val id = deletedOnPhone()
        reply("DELETE", "playlists/mix", code = 204)
        repository.keepPhone(id)
        assertEquals("DELETE", writes.single().method)
        assertEquals("\"v2\"", writes.single().match)
        assertNull(dao.find(id))
    }

    @Test
    fun keepShareAdoptsConflictSnapshotAndRefreshesPin() = fixture {
        val id = bothChanged()
        repository.pin(id)
        repository.keepShare(id)
        assertTrue(writes.isEmpty())
        assertEquals("v2", row(id).playlist.baseVersion)
        assertEquals(listOf("share"), dao.entries(id).map { it.trackId })
        assertNull(row(id).playlist.conflict)
        assertFalse(row(id).playlist.dirty)
        assertEquals(listOf("share"), storage.pins().tracks(PLAYLIST, "server-id").map { it.id })
    }

    @Test
    fun keepShareRemovesMissingCopyOrRestoresDeletedCopy() = fixture {
        val missing = deletedOnShare()
        repository.keepShare(missing)
        assertNull(dao.find(missing))
        dao.all().forEach { dao.delete(it.localId) }

        val deleted = deletedOnPhone()
        repository.keepShare(deleted)
        assertFalse(row(deleted).playlist.deleted)
        assertEquals(listOf("share"), dao.entries(deleted).map { it.trackId })
        assertNull(row(deleted).playlist.conflict)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun newNameResolvesBothCreateAndRenameConflicts() = fixture {
        val local = repository.create("taken")
        reply("POST", "playlists", """{"error":"Name taken"}""", 409)
        sync.run()
        assertEquals(NAME_TAKEN, row(local).playlist.conflict)
        requests.clear()
        reply("POST", "playlists", playlist("empty", name = "free").toString(), 201)
        reply("PUT", "playlists/free", playlist("saved", name = "free").toString())
        repository.resolveNameTaken(local, "free")
        assertEquals("free", JSONObject(writes.first().body).getString("name"))
        assertEquals("free", row(local).playlist.name)
        assertNull(row(local).playlist.conflict)
        dao.delete(local)

        val id = seeded()
        repository.rename(id, "taken")
        reply("POST", "playlists/mix/rename", """{"error":"Name taken"}""", 409)
        sync.run()
        assertEquals(NAME_TAKEN, row(id).playlist.conflict)
        requests.clear()
        reply("POST", "playlists/mix/rename", playlist("v1", name = "free").toString())
        reply("PUT", "playlists/free", playlist("saved", "first", name = "free").toString())
        repository.resolveNameTaken(id, "free")
        assertEquals(listOf("POST", "PUT"), writes.map { it.method })
        assertEquals("free", row(id).playlist.name)
        assertNull(row(id).playlist.conflict)
    }

    @Test
    fun recreatingUnderTakenNameCanBeRetriedUnderAnotherName() = fixture {
        val id = deletedOnShare()
        reply("POST", "playlists", """{"error":"Name taken"}""", 409)
        repository.keepPhone(id)
        assertEquals(NAME_TAKEN, row(id).playlist.conflict)
        assertNull(row(id).playlist.serverId)

        reply("POST", "playlists", playlist("empty", name = "free", id = "new-id").toString(), 201)
        reply("PUT", "playlists/free", playlist("saved", "first", "phone", name = "free", id = "new-id").toString())
        repository.resolveNameTaken(id, "free")
        assertEquals("free", row(id).playlist.name)
        assertEquals("new-id", row(id).playlist.serverId)
        assertNull(row(id).playlist.conflict)
    }

    @Test
    fun offlineConflictActionsLeaveStateUnchanged() = fixture {
        val id = bothChanged()
        val taken = repository.create("taken")
        reply("POST", "playlists", """{"error":"Name taken"}""", 409)
        sync.run()
        val conflict = row(id)
        val nameConflict = row(taken)
        online = false
        requests.clear()

        val actions: List<suspend () -> Unit> = listOf(
            { repository.keepPhone(id) },
            { repository.keepShare(id) },
            { repository.resolveNameTaken(taken, "free") },
        )
        for (action in actions) {
            assertTrue(runCatching { action() }.exceptionOrNull() is LibraryError.Unreachable)
        }
        assertEquals(conflict, row(id))
        assertEquals(nameConflict, row(taken))
        assertTrue(requests.isEmpty())
    }

    private suspend fun PlaylistFixture.bothChanged(): String {
        val id = seeded()
        repository.addTracks(id, listOf(track("phone")))
        changedShare()
        assertEquals(BOTH_CHANGED, row(id).playlist.conflict)
        return id
    }

    private suspend fun PlaylistFixture.deletedOnPhone(): String {
        val id = seeded()
        repository.delete(id)
        changedShare()
        assertEquals(DELETED_ON_PHONE, row(id).playlist.conflict)
        return id
    }

    private suspend fun PlaylistFixture.deletedOnShare(): String {
        val id = seeded()
        repository.addTracks(id, listOf(track("phone")))
        val other = playlist("v1", name = "other", id = "other-id")
        inventory(other)
        detail(other)
        sync.run()
        assertEquals(DELETED_ON_SHARE, row(id).playlist.conflict)
        return id
    }

    private suspend fun PlaylistFixture.changedShare() {
        val remote = playlist("v2", "share")
        inventory(remote)
        detail(remote)
        sync.run()
    }

    private fun fixture(block: suspend PlaylistFixture.() -> Unit) {
        PlaylistFixture(folder.newFolder()).use { runBlocking { it.block() } }
    }
}
