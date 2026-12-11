package com.nickbevers.iglomusic.ui.library.trackdownloadmenu

import com.nickbevers.iglomusic.ui.downloads.TrackDownloads
import org.junit.Assert.assertEquals
import org.junit.Test

class SongDownloadActionTest {
    @Test
    fun offersDownloadWithoutACompletedFileOrSongPin() {
        assertEquals(SongDownloadAction.Download, action())
        assertEquals(SongDownloadAction.Download, action(owner = "Album"))
    }

    @Test
    fun completedFileWithoutSongPinShowsItsOwner() {
        assertEquals(SongDownloadAction.DownloadedWith("Album"), action(done = true, owner = "Album"))
        assertEquals(SongDownloadAction.DownloadedWith("Mix"), action(done = true, owner = "Mix"))
        assertEquals(SongDownloadAction.Downloaded, action(done = true))
    }

    @Test
    fun songPinCanBeRemovedBeforeOrAfterDownloadAndOnlySharedRemovalHasAnOwner() {
        assertEquals(SongDownloadAction.Remove(null), action(pinned = true))
        assertEquals(SongDownloadAction.Remove(null), action(done = true, pinned = true))
        assertEquals(SongDownloadAction.Remove("Album"), action(done = true, pinned = true, owner = "Album"))
    }

    private fun action(done: Boolean = false, pinned: Boolean = false, owner: String? = null) =
        TrackDownloads(
            downloadedIds = if (done) setOf("song") else emptySet(),
            songPinIds = if (pinned) setOf("song") else emptySet(),
            owners = if (owner == null) emptyMap() else mapOf("song" to owner),
            busy = emptySet(),
        ).actionFor("song")
}
