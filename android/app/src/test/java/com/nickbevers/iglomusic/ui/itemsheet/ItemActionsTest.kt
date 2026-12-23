package com.nickbevers.iglomusic.ui.itemsheet

import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryDeleteResult
import com.nickbevers.iglomusic.ui.librarydelete.failure
import com.nickbevers.iglomusic.ui.librarydelete.libraryDeleteActions
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.downloads.TrackDownloads
import com.nickbevers.iglomusic.ui.library.trackdownloadmenu.actionFor
import com.nickbevers.iglomusic.ui.library.trackdownloadmenu.songDownloadItems
import com.nickbevers.iglomusic.ui.nowplaying.queuedrawer.QueueRowState
import com.nickbevers.iglomusic.ui.nowplaying.queuedrawer.queuerow.queueRowActions
import com.nickbevers.iglomusic.ui.nowplaying.queuedrawer.queuerow.queueRowTiles
import com.nickbevers.iglomusic.ui.playlists.PlaylistMoves
import com.nickbevers.iglomusic.ui.playlists.playlisttrackrow.playlistTrackActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ItemActionsTest {
    @Test
    fun libraryDeleteIsDestructiveAndOnlyOfferedWhenAvailable() {
        assertEquals(emptyList<ItemAction>(), libraryDeleteActions(available = false) {})
        val action = libraryDeleteActions(available = true) {}.single()
        assertEquals(R.string.library_delete, action.label)
        assertEquals(R.drawable.ic_sheet_delete, action.icon)
        assertTrue(action.destructive)
        assertNotNull(action.run)
    }

    @Test
    fun onlyAFullDeleteHasNoFailureMessage() {
        assertNull(LibraryDeleteResult.DONE.failure())
        LibraryDeleteResult.entries.filter { it != LibraryDeleteResult.DONE }.forEach {
            assertEquals(it.message, it.failure())
        }
    }

    @Test
    fun downloadedSongOffersRemovalForItsOwnPin() {
        val actions = downloadItems(downloaded = true, pinned = true, online = true)
        assertEquals(listOf(R.string.download_remove), actions.map { it.label })
        assertNotNull(actions.single().run)
    }

    @Test
    fun songDownloadedThroughAGroupShowsItsOwner() {
        val actions = downloadItems(downloaded = true, pinned = false, online = true, owner = "Album")
        assertEquals(listOf(R.string.download_done), actions.map { it.label })
        assertEquals("Album", actions.single().detail)
        assertNull(actions.single().run)
    }

    @Test
    fun remoteSongOfflineKeepsQueueAndPlaylistActionsWithoutDownloadOrUnknownLinks() {
        val actions = queueAddActions {} + saveToPlaylistAction {} +
            downloadItems(downloaded = false, pinned = false, online = false) + songDetailActions(null, null)
        assertEquals(
            listOf(R.string.local_play_next, R.string.local_add_to_queue, R.string.item_save_to_playlist),
            actions.map { it.label },
        )
    }

    @Test
    fun editablePlaylistSongOffersMovesAndRemoval() {
        val actions = playlistTrackActions(true, PlaylistMoves.at(0, 3), {}, {})
        assertEquals(
            listOf(R.string.local_queue_move_up, R.string.local_queue_move_down, R.string.playlist_remove_track),
            actions.map { it.label },
        )
        assertNull(actions[0].run)
        assertNotNull(actions[1].run)
        assertNotNull(actions[2].run)
        assertEquals(emptyList<ItemAction>(), playlistTrackActions(false, PlaylistMoves.at(0, 3), {}, {}))
    }

    @Test
    fun queueSongPlaysNextByMovingItsExistingEntry() {
        val track = PlaybackTrack("song", "Song", "Artist", "Album", "album", 1000, "flac")
        val row = QueueRowState(track, current = false, playable = true, up = 1, down = null, playNext = 1)
        var movedTo: Int? = null
        val tiles = queueRowTiles(row, { movedTo = it }, {})
        val actions = queueRowActions(row, {}, {})

        assertEquals(listOf(R.string.local_play_next, R.string.item_save_to_playlist), tiles.map { it.label })
        tiles.first().run?.invoke()
        assertEquals(1, movedTo)
        assertEquals(
            listOf(R.string.local_queue_move_up, R.string.local_queue_move_down, R.string.local_queue_remove),
            actions.map { it.label },
        )
        assertNull(actions[1].run)
    }

    private fun downloadItems(downloaded: Boolean, pinned: Boolean, online: Boolean, owner: String? = null): List<ItemAction> {
        val action = TrackDownloads(
            downloadedIds = setOf("song").takeIf { downloaded }.orEmpty(),
            songPinIds = setOf("song").takeIf { pinned }.orEmpty(),
            owners = owner?.let { mapOf("song" to it) }.orEmpty(),
            busy = emptySet(),
        ).actionFor("song")
        return songDownloadItems(
            action, allowDownload = online, showRefresh = false, enabled = true, ownerInfo = owner,
            onDownload = {}, onRefresh = {}, onRemove = {},
        )
    }
}
