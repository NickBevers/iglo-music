package com.nickbevers.iglomusic.ui.playlists.playlistdialoghost

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.ui.confirmationsheet.ConfirmationSheet
import com.nickbevers.iglomusic.ui.playlists.PlaylistPrompt
import com.nickbevers.iglomusic.ui.playlists.PlaylistDialog
import com.nickbevers.iglomusic.ui.playlists.PlaylistNameAction
import com.nickbevers.iglomusic.ui.playlists.PlaylistViewModel
import com.nickbevers.iglomusic.ui.playlists.playlistconflictsheet.PlaylistConflictSheet
import com.nickbevers.iglomusic.ui.playlists.playlistdialogerror.PlaylistDialogError
import com.nickbevers.iglomusic.ui.playlists.playlistnamesheet.PlaylistNameSheet
import com.nickbevers.iglomusic.ui.playlists.playlistpickersheet.PlaylistPickerSheet

@Composable
internal fun PlaylistDialogHost(model: PlaylistViewModel, offline: OfflineRepository) {
    val dialog by model.dialog.collectAsStateWithLifecycle()
    val state = dialog ?: return
    when (val prompt = state.prompt) {
        is PlaylistPrompt.Name -> {
            val action = prompt.action
            if (action is PlaylistNameAction.Resolve) ConflictSheetFor(action.id, model, state)
            else PlaylistNameSheet(action is PlaylistNameAction.Create, state, model::updateName, model::dismiss, model::submitName)
        }
        is PlaylistPrompt.Pick -> {
            val playlists by model.destinations.collectAsStateWithLifecycle(emptyList())
            val completePins by offline.completePins.collectAsStateWithLifecycle(emptySet())
            PlaylistPickerSheet(playlists, state, completePins, model::choose, { model.newPlaylist(prompt.track) }, model::dismiss)
        }
        is PlaylistPrompt.Delete -> {
            val message = remember(model, prompt.playlist) { model.deleteBody(prompt.playlist) }
            val body by message.collectAsStateWithLifecycle(null)
            body?.let {
                ConfirmationSheet(
                    title = R.string.playlist_delete_title,
                    message = stringResource(it),
                    label = R.string.playlist_delete,
                    description = stringResource(R.string.sheet_playlist_delete_description),
                    onDismiss = model::dismiss,
                    onConfirm = model::confirmDelete,
                    busy = state.busy,
                    error = state.error?.let { error -> { PlaylistDialogError(error) } },
                )
            }
        }
        is PlaylistPrompt.Conflict -> ConflictSheetFor(prompt.id, model, state)
    }
}

@Composable
private fun ConflictSheetFor(id: String, model: PlaylistViewModel, state: PlaylistDialog) {
    val stored = remember(model, id) { model.observe(id) }
    val copy by stored.collectAsStateWithLifecycle(null)
    copy?.let {
        PlaylistConflictSheet(it, state, model::dismiss, model::resolve, model::updateName, model::submitName)
    }
}
