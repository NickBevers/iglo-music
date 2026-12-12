package com.nickbevers.iglomusic.ui.playlists

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.offline.db.PlaylistConflict
import com.nickbevers.iglomusic.offline.db.PlaylistEntity
import com.nickbevers.iglomusic.offline.db.StoredPlaylist
import com.nickbevers.iglomusic.offline.playlists.PlaylistNameError
import com.nickbevers.iglomusic.offline.playlists.PlaylistNameExists
import com.nickbevers.iglomusic.offline.playlists.PlaylistTrackLimit
import com.nickbevers.iglomusic.offline.playlists.PlaylistRepository
import com.nickbevers.iglomusic.offline.playlists.playlistNameError
import com.nickbevers.iglomusic.offline.sync.SyncPaused
import com.nickbevers.iglomusic.offline.sync.message
import com.nickbevers.iglomusic.playback.PlaybackTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

internal class PlaylistViewModel(
    private val repository: PlaylistRepository,
    private val requestSync: suspend () -> Unit,
) : ViewModel() {
    val summaries = repository.summaries
    val destinations = summaries.map { rows -> rows.filter { !it.playlist.deleted && it.playlist.conflict == null } }
    fun observe(id: String) = repository.observe(id)

    private val currentDialog = MutableStateFlow<PlaylistDialog?>(null)
    val dialog = currentDialog.asStateFlow()
    private val eventsChannel = Channel<PlaylistEvent>(Channel.BUFFERED)
    val events = eventsChannel.receiveAsFlow()

    fun syncIfEmpty() {
        viewModelScope.launch {
            if (summaries.first().isEmpty()) {
                try {
                    requestSync()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    eventsChannel.send(PlaylistEvent.Message(R.string.download_sync_start_error))
                }
            }
        }
    }

    fun newPlaylist(track: PlaybackTrack? = null) =
        show(PlaylistPrompt.Name(PlaylistNameAction.Create(track)))
    fun rename(playlist: PlaylistEntity) =
        show(PlaylistPrompt.Name(PlaylistNameAction.Rename(playlist.localId)), name = playlist.name)
    fun delete(playlist: PlaylistEntity) = show(PlaylistPrompt.Delete(playlist))
    fun deleteBody(playlist: PlaylistEntity) = repository.hasDownload(playlist).map { downloaded ->
        if (downloaded) R.string.playlist_delete_download_body else R.string.playlist_delete_body
    }
    fun add(track: PlaybackTrack) = show(PlaylistPrompt.Pick(track))
    fun conflict(playlist: PlaylistEntity) {
        if (playlist.conflict == PlaylistConflict.NAME_TAKEN) {
            show(PlaylistPrompt.Name(PlaylistNameAction.Resolve(playlist.localId)))
        } else if (playlist.conflict != null) {
            show(PlaylistPrompt.Conflict(playlist.localId))
        }
    }

    fun updateName(name: String) {
        val current = currentDialog.value ?: return
        if (!current.busy) currentDialog.value = current.copy(name = name, error = null, nameError = null)
    }

    fun dismiss() {
        if (currentDialog.value?.busy != true) currentDialog.value = null
    }

    fun submitName() {
        val current = currentDialog.value ?: return
        val prompt = current.prompt as? PlaylistPrompt.Name ?: return
        if (current.busy) return
        val error = playlistNameError(current.name)
        if (error != null) {
            currentDialog.value = current.copy(nameError = error)
            return
        }
        val choice = if (prompt.action is PlaylistNameAction.Resolve) PlaylistChoice.SAVE_NAME else null
        runDialog(current, choice) {
            when (val action = prompt.action) {
                is PlaylistNameAction.Create -> {
                    repository.create(current.name, action.track)
                    action.track?.let { added(current.name) }
                }
                is PlaylistNameAction.Rename -> {
                    repository.rename(action.id, current.name)
                    null
                }
                is PlaylistNameAction.Resolve -> {
                    repository.resolveNameTaken(action.id, current.name)
                    if (repository.observe(action.id).first()?.playlist?.conflict == PlaylistConflict.NAME_TAKEN) {
                        throw LibraryError.Server(409)
                    }
                    null
                }
            }
        }
    }

    fun choose(playlist: PlaylistEntity) {
        val current = currentDialog.value ?: return
        val prompt = current.prompt as? PlaylistPrompt.Pick ?: return
        runDialog(current) {
            repository.addTrack(playlist.localId, prompt.track)
            added(repository.observe(playlist.localId).first()?.playlist?.name ?: playlist.name)
        }
    }

    fun confirmDelete() {
        val current = currentDialog.value ?: return
        val prompt = current.prompt as? PlaylistPrompt.Delete ?: return
        runDialog(current) {
            val id = prompt.playlist.localId
            repository.delete(id)
            PlaylistEvent.Deleted(id)
        }
    }

    fun resolve(keepPhone: Boolean) {
        val current = currentDialog.value ?: return
        val prompt = current.prompt as? PlaylistPrompt.Conflict ?: return
        runDialog(
            current, if (keepPhone) PlaylistChoice.PHONE else PlaylistChoice.SHARE,
            next = {
                when (repository.observe(prompt.id).first()?.playlist?.conflict) {
                    null -> null
                    PlaylistConflict.NAME_TAKEN -> PlaylistDialog(PlaylistPrompt.Name(PlaylistNameAction.Resolve(prompt.id)))
                    else -> current.copy(error = null)
                }
            },
        ) {
            if (keepPhone) repository.keepPhone(prompt.id) else repository.keepShare(prompt.id)
            null
        }
    }

    fun move(playlist: StoredPlaylist, position: Int, down: Boolean) {
        val entries = playlist.entries
        val moves = PlaylistMoves.at(position, entries.size)
        val target = (if (down) moves.down else moves.up) ?: return
        edit { repository.move(playlist.playlist.localId, position, target, entries) }
    }

    fun remove(playlist: StoredPlaylist, position: Int) {
        val entries = playlist.entries
        edit { repository.removeAt(playlist.playlist.localId, position, entries) }
    }

    private fun edit(action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                eventsChannel.send(PlaylistEvent.Message(error.playlistMessage()))
            }
        }
    }

    private fun runDialog(
        current: PlaylistDialog,
        choice: PlaylistChoice? = null,
        next: suspend () -> PlaylistDialog? = { null },
        action: suspend () -> PlaylistEvent?,
    ) {
        if (current.busy) return
        currentDialog.value = current.copy(busy = true, choice = choice, error = null, nameError = null)
        viewModelScope.launch {
            try {
                val event = action()
                currentDialog.value = next()
                if (event != null) eventsChannel.send(event)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                currentDialog.value = current.copy(busy = false, error = error.playlistMessage())
            }
        }
    }

    private fun show(prompt: PlaylistPrompt, name: String = "") {
        if (currentDialog.value?.busy != true) currentDialog.value = PlaylistDialog(prompt, name)
    }
}

internal data class PlaylistDialog(
    val prompt: PlaylistPrompt,
    val name: String = "",
    val nameError: PlaylistNameError? = null,
    @param:StringRes val error: Int? = null,
    val busy: Boolean = false,
    val choice: PlaylistChoice? = null,
)

internal enum class PlaylistChoice { PHONE, SHARE, SAVE_NAME }

internal sealed interface PlaylistPrompt {
    data class Pick(val track: PlaybackTrack) : PlaylistPrompt
    data class Name(val action: PlaylistNameAction) : PlaylistPrompt
    data class Delete(val playlist: PlaylistEntity) : PlaylistPrompt
    data class Conflict(val id: String) : PlaylistPrompt
}

internal sealed interface PlaylistNameAction {
    data class Create(val track: PlaybackTrack?) : PlaylistNameAction
    data class Rename(val id: String) : PlaylistNameAction
    data class Resolve(val id: String) : PlaylistNameAction
}

internal sealed interface PlaylistEvent {
    data class Message(@param:StringRes val text: Int, val name: String? = null) : PlaylistEvent
    data class Deleted(val id: String) : PlaylistEvent
}

internal data class PlaylistMoves(val up: Int?, val down: Int?) {
    companion object {
        fun at(position: Int, count: Int) = PlaylistMoves(
            up = (position - 1).takeIf { position in 1 until count },
            down = (position + 1).takeIf { position in 0 until count - 1 },
        )
    }
}

private fun added(name: String) = PlaylistEvent.Message(R.string.playlist_added, name)

@StringRes
private fun Exception.playlistMessage(): Int = when (this) {
    is LibraryError.Server -> if (code == 409) R.string.playlist_conflict_name_taken else stringRes()
    is LibraryError -> stringRes()
    is SyncPaused -> result.message()
    is PlaylistNameExists -> R.string.playlist_name_exists
    is PlaylistTrackLimit -> R.string.playlist_track_limit
    else -> R.string.playlist_edit_failed
}
