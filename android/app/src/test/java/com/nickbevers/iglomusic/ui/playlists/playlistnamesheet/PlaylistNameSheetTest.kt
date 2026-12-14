package com.nickbevers.iglomusic.ui.playlists.playlistnamesheet

import com.nickbevers.iglomusic.ui.playlists.PlaylistDialog
import com.nickbevers.iglomusic.ui.playlists.PlaylistNameAction
import com.nickbevers.iglomusic.ui.playlists.PlaylistPrompt
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistNameSheetTest {
    private val draft = PlaylistDialog(PlaylistPrompt.Name(PlaylistNameAction.Create(null)))

    @Test
    fun createNeedsANonBlankNameAndNoSaveInProgress() {
        assertFalse(draft.canSaveName(creating = true))
        assertFalse(draft.copy(name = "   ").canSaveName(creating = true))
        assertTrue(draft.copy(name = "Road trip").canSaveName(creating = true))
        assertFalse(draft.copy(name = "Road trip", busy = true).canSaveName(creating = true))
    }

    @Test
    fun renameCanStillSubmitAnEmptyNameForValidation() {
        val rename = PlaylistDialog(PlaylistPrompt.Name(PlaylistNameAction.Rename("playlist")))
        assertTrue(rename.canSaveName(creating = false))
        assertFalse(rename.copy(busy = true).canSaveName(creating = false))
    }
}
