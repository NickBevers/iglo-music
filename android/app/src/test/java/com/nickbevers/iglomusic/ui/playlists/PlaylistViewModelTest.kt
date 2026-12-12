package com.nickbevers.iglomusic.ui.playlists

import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.db.PlaylistConflict.BOTH_CHANGED
import com.nickbevers.iglomusic.offline.db.PlaylistConflict.NAME_TAKEN
import com.nickbevers.iglomusic.offline.playlists.PlaylistFixture
import com.nickbevers.iglomusic.offline.playlists.PlaylistNameError
import com.nickbevers.iglomusic.offline.playlists.playlist
import com.nickbevers.iglomusic.offline.playlists.track
import com.nickbevers.iglomusic.playback.PlaybackTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class PlaylistViewModelTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun newPlaylistValidatesTheSameNamesAsTheShare() = fixture { model, _ ->
        model.newPlaylist()
        val invalid = mapOf(
            "" to PlaylistNameError.LENGTH,
            "😀".repeat(101) to PlaylistNameError.LENGTH,
            " Mix" to PlaylistNameError.OUTER_SPACE,
            "Mix " to PlaylistNameError.OUTER_SPACE,
            ".mix" to PlaylistNameError.LEADING_DOT,
            "a/b" to PlaylistNameError.SLASH,
            "a\\b" to PlaylistNameError.SLASH,
            "a\nb" to PlaylistNameError.CONTROL,
            "a\tb" to PlaylistNameError.CONTROL,
        )
        for ((name, error) in invalid) {
            model.updateName(name)
            model.submitName()
            assertEquals(error, model.dialog.value?.nameError)
        }
        assertTrue(dao.all().isEmpty())
        assertEquals(0, syncRequests)

        online = false
        val valid = "😀".repeat(100)
        model.updateName(valid)
        model.submitName()
        assertNull(model.finishedDialog())
        assertEquals(valid, dao.all().single().name)
        assertEquals(1, syncRequests)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun renameStartsWithTheCurrentNameAndLeavesErrorsUnderTheField() = fixture { model, _ ->
        val id = seeded()
        model.rename(row(id).playlist)
        assertEquals("mix", model.dialog.value?.name)
        model.updateName("/bad")
        model.submitName()
        assertEquals(PlaylistNameError.SLASH, model.dialog.value?.nameError)
        assertEquals("mix", row(id).playlist.name)

        model.updateName("Better mix")
        assertNull(model.dialog.value?.nameError)
        model.submitName()
        assertNull(model.finishedDialog())
        assertEquals("Better mix", row(id).playlist.name)
        assertTrue(row(id).playlist.nameDirty)
    }

    @Test
    fun dismissingCreateAndRenameDiscardsTheDraft() = fixture { model, scheduler ->
        val id = seeded()
        online = false

        model.newPlaylist()
        model.updateName("New mix")
        model.dismiss()
        model.submitName()

        model.rename(row(id).playlist)
        model.updateName("Renamed mix")
        model.dismiss()
        model.submitName()
        scheduler.runCurrent()

        assertNull(model.dialog.value)
        assertEquals(listOf("mix"), dao.all().map { it.name })
        assertEquals(0, syncRequests)
    }

    @Test
    fun dismissingThePickerOrItsNewPlaylistSheetDoesNotAddTheSong() = fixture { model, scheduler ->
        val id = seeded()
        val before = dao.entries(id)
        val track = PlaybackTrack.from(track("picked"))
        online = false

        model.add(track)
        model.dismiss()
        model.choose(row(id).playlist)

        model.add(track)
        model.newPlaylist(track)
        model.updateName("New mix")
        model.dismiss()
        model.submitName()
        scheduler.runCurrent()

        assertNull(model.dialog.value)
        assertEquals(before, dao.entries(id))
        assertEquals(listOf(id), dao.all().map { it.localId })
        assertEquals(0, syncRequests)
    }

    @Test
    fun addPickerExcludesConflictsAndAppendsToExistingPlaylistOffline() = fixture { model, _ ->
        val conflicted = bothChanged()
        val editable = repository.create("Road trip")
        val track = PlaybackTrack.from(track("picked"))
        online = false

        model.add(track)
        assertEquals(PlaylistPrompt.Pick(track), model.dialog.value?.prompt)
        assertEquals(listOf(editable), model.destinations.first().map { it.playlist.localId })
        model.choose(row(editable).playlist)

        assertEquals(PlaylistEvent.Message(R.string.playlist_added, "Road trip"), model.events.first())
        assertNull(model.dialog.value)
        assertEquals(listOf("picked"), dao.entries(editable).map { it.trackId })
        assertEquals(BOTH_CHANGED, row(conflicted).playlist.conflict)
    }

    @Test
    fun pickerCreatesPlaylistWithTheFirstSongInOneOfflineEdit() = fixture { model, _ ->
        online = false
        val track = PlaybackTrack.from(track("picked"))
        model.add(track)
        val picker = model.dialog.value?.prompt as PlaylistPrompt.Pick
        model.newPlaylist(picker.track)
        model.updateName("Favorites")
        model.submitName()

        assertEquals(PlaylistEvent.Message(R.string.playlist_added, "Favorites"), model.events.first())
        assertNull(model.dialog.value)
        val playlist = dao.all().single()
        assertEquals(listOf("picked"), dao.entries(playlist.localId).map { it.trackId })
        assertEquals(1, syncRequests)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun bothConflictTilesUseTheRightCopyAndOfflineFailureKeepsTheSheet() = fixture { model, _ ->
        val id = bothChanged()
        val conflict = row(id)
        online = false
        model.conflict(conflict.playlist)
        assertEquals(PlaylistPrompt.Conflict(id), model.dialog.value?.prompt)
        model.dismiss()
        model.resolve(keepPhone = true)
        assertNull(model.dialog.value)
        assertEquals(conflict, row(id))
        assertTrue(writes.isEmpty())

        model.conflict(conflict.playlist)
        for (keepPhone in listOf(true, false)) {
            model.resolve(keepPhone)
            assertEquals(R.string.library_unreachable, model.finishedDialog()?.error)
            assertEquals(conflict, row(id))
        }

        online = true
        reply("PUT", "playlists/mix", playlist("v3", "first", "phone").toString())
        model.resolve(keepPhone = true)
        assertNull(model.finishedDialog())
        assertEquals("v3", row(id).playlist.baseVersion)
        assertEquals("\"v2\"", writes.single().match)
        assertEquals(listOf("first", "phone"), dao.entries(id).map { it.trackId })

        repository.addTracks(id, listOf(track("extra")))
        val share = playlist("v4", "share")
        inventory(share)
        detail(share)
        sync.run()
        model.conflict(row(id).playlist)
        model.resolve(keepPhone = false)
        assertNull(model.finishedDialog())
        assertEquals(listOf("share"), dao.entries(id).map { it.trackId })
        assertNull(row(id).playlist.conflict)
        assertEquals(1, writes.size)
    }

    @Test
    fun nameTakenOpensANameFieldAndSendsTheReplacementName() = fixture { model, _ ->
        val id = repository.create("taken")
        reply("POST", "playlists", """{"error":"Name taken"}""", 409)
        sync.run()
        assertEquals(NAME_TAKEN, row(id).playlist.conflict)
        model.conflict(row(id).playlist)
        assertEquals(PlaylistPrompt.Name(PlaylistNameAction.Resolve(id)), model.dialog.value?.prompt)
        model.updateName("bad/name")
        model.submitName()
        assertEquals(PlaylistNameError.SLASH, model.dialog.value?.nameError)

        model.updateName("Free")
        reply("POST", "playlists", playlist("empty", name = "Free").toString(), 201)
        reply("PUT", "playlists/Free", playlist("saved", name = "Free").toString())
        model.submitName()
        assertNull(model.finishedDialog())
        assertEquals("Free", row(id).playlist.name)
        assertNull(row(id).playlist.conflict)
    }

    @Test
    fun moveMenuDisablesEndsAndMovesWithinUnavailablePositions() = fixture { model, scheduler ->
        val id = seeded(playlist("v1", "first", "last", unavailableAt = 1))
        val copy = row(id)
        assertEquals(PlaylistMoves(null, 1), PlaylistMoves.at(0, 3))
        assertEquals(PlaylistMoves(1, null), PlaylistMoves.at(2, 3))
        assertEquals(PlaylistMoves(null, null), PlaylistMoves.at(0, 1))

        model.move(copy, 0, down = false)
        model.move(copy, 2, down = true)
        scheduler.runCurrent()
        assertEquals(copy, row(id))
        assertEquals(0, syncRequests)

        model.move(copy, 2, down = false)
        scheduler.runCurrent()
        assertEquals(listOf("first", "last", "missing"), dao.entries(id).map { it.trackId })
        assertTrue(dao.entries(id).last().unavailable)
        assertEquals(1, syncRequests)

        model.move(copy, 1, down = false)
        assertEquals(PlaylistEvent.Message(R.string.playlist_edit_failed), model.events.first())
        assertEquals(listOf("first", "last", "missing"), dao.entries(id).map { it.trackId })
        assertEquals(1, syncRequests)
    }

    @Test
    fun deleteRequiresConfirmationAndCanBeSavedOffline() = fixture { model, _ ->
        val id = seeded()
        online = false
        model.delete(row(id).playlist)
        assertEquals(R.string.playlist_delete_body, model.deleteBody(row(id).playlist).first())
        assertFalse(row(id).playlist.deleted)
        model.dismiss()
        model.confirmDelete()
        assertNull(model.dialog.value)
        assertFalse(row(id).playlist.deleted)

        model.delete(row(id).playlist)
        model.confirmDelete()
        assertEquals(PlaylistEvent.Deleted(id), model.events.first())
        assertTrue(row(id).playlist.deleted)
        assertEquals(1, syncRequests)
    }

    @Test
    fun deleteConfirmationWarnsWhenThePlaylistHasADownload() = fixture { model, _ ->
        val id = seeded()
        repository.pin(id)
        online = false

        val playlist = row(id).playlist
        model.delete(playlist)
        assertEquals(R.string.playlist_delete_download_body, model.deleteBody(playlist).first())
        model.confirmDelete()
        assertEquals(PlaylistEvent.Deleted(id), model.events.first())
        assertEquals(R.string.playlist_delete_body, model.deleteBody(playlist).first())
    }

    @Test
    fun rejectsDuplicateNamesIgnoringCaseButAllowsRenamingTheSamePlaylist() = fixture { model, _ ->
        val first = repository.create("Favorites")
        val second = repository.create("Other")
        online = false
        model.newPlaylist()
        model.updateName("favorites")
        model.submitName()
        assertEquals(R.string.playlist_name_exists, model.finishedDialog()?.error)
        assertEquals(2, dao.all().size)

        model.rename(row(second).playlist)
        model.updateName("FAVORITES")
        model.submitName()
        assertEquals(R.string.playlist_name_exists, model.finishedDialog()?.error)
        assertEquals("Other", row(second).playlist.name)

        model.rename(row(first).playlist)
        model.updateName("favorites")
        model.submitName()
        assertNull(model.finishedDialog())
        assertEquals("favorites", row(first).playlist.name)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun addingPastTheTrackLimitShowsTheErrorInThePicker() = fixture { model, _ ->
        val id = repository.create("Full")
        val song = track("song")
        repository.addTracks(id, List(10_000) { song })
        online = false

        model.add(PlaybackTrack.from(song))
        model.choose(row(id).playlist)
        assertEquals(R.string.playlist_track_limit, model.finishedDialog()?.error)
        assertEquals(10_000, dao.entries(id).size)
        assertEquals(2, syncRequests)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun resolutionChecksFreshStatusBeforeWriting() = fixture { model, _ ->
        val id = bothChanged()
        val conflict = row(id)
        val count = java.util.concurrent.atomic.AtomicInteger()
        beforeReply = { request ->
            if (request.path == "status" && count.incrementAndGet() == 2) {
                reply("GET", "status", """{"tracks":1,"albums":1,"artists":1,"genres":0,"scanning":true}""")
            }
        }
        model.conflict(conflict.playlist)
        model.resolve(keepPhone = true)
        assertEquals(R.string.download_sync_scanning, model.finishedDialog()?.error)
        assertEquals(conflict, row(id))
        assertTrue(writes.isEmpty())
    }

    private suspend fun PlaylistFixture.bothChanged(): String {
        val id = seeded()
        repository.addTracks(id, listOf(track("phone")))
        val share = playlist("v2", "share")
        inventory(share)
        detail(share)
        sync.run()
        return id
    }

    private suspend fun PlaylistViewModel.finishedDialog() = dialog.first { it?.busy != true }

    private fun fixture(block: suspend PlaylistFixture.(PlaylistViewModel, TestScope) -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            PlaylistFixture(folder.newFolder()).use { fixture ->
                fixture.block(PlaylistViewModel(fixture.repository, requestSync = {}), this)
            }
        } finally {
            Dispatchers.resetMain()
        }
    }
}
