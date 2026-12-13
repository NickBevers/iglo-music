package com.nickbevers.iglomusic.ui.output

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.connection.PlayerConnection
import com.nickbevers.iglomusic.playback.Handoff
import com.nickbevers.iglomusic.playback.PlaybackMode
import com.nickbevers.iglomusic.playback.PlaybackRouter
import com.nickbevers.iglomusic.playback.remote.RemotePlaybackController
import java.io.IOException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal class OutputViewModel(
    private val router: PlaybackRouter,
    private val player: PlayerConnection,
    private val handoff: Handoff,
    private val remote: RemotePlaybackController,
) : ViewModel() {
    data class Sheet(
        val open: Boolean = false,
        val pairing: Boolean = false,
        val offer: PlaybackMode? = null,
        val busy: Boolean = false,
        val error: Handoff.Result? = null,
    )

    val hasPairing = player.targets.map { it != null }.distinctUntilChanged()
    val mode = router.mode
    val connection = remote.connection
    val volume = remote.volume
    private val current = MutableStateFlow(Sheet())
    val sheet = current.asStateFlow()
    private val completed = MutableSharedFlow<Handoff.Result>(extraBufferCapacity = 1)
    val notices = completed.asSharedFlow()

    fun open() {
        if (!current.value.busy) current.value = Sheet(open = true)
    }

    fun close() {
        if (!current.value.busy) current.value = Sheet()
    }

    fun choose(mode: PlaybackMode) {
        if (current.value.busy || (mode == PlaybackMode.LOCAL && mode == this.mode.value)) return
        current.value = Sheet(open = true, busy = true)
        viewModelScope.launch {
            val pairing = mode == PlaybackMode.REMOTE && player.settings().fingerprint == null
            when {
                pairing -> current.value = Sheet(pairing = true)
                mode == this@OutputViewModel.mode.value -> current.value = Sheet(open = true)
                router.active.value.state.value.queue.isNotEmpty() -> current.value = Sheet(open = true, offer = mode)
                else -> {
                    val result = saveMode(mode)
                    current.value = if (result.problem == null) Sheet(open = true)
                        else Sheet(open = true, error = result)
                }
            }
        }
    }

    fun paired() {
        if (mode.value == PlaybackMode.REMOTE) open() else choose(PlaybackMode.REMOTE)
    }

    fun retry() {
        if (current.value.busy) return
        current.value = current.value.copy(busy = true)
        viewModelScope.launch {
            val settings = player.settings()
            val pin = settings.fingerprint
            val address = settings.origin
            val changed = if (pin != null && address != null && connection.value != RemotePlaybackController.Connection.Unauthorized) {
                val presented = player.probeKey(address)
                presented != null && presented != pin
            } else false
            if (pin == null || changed || connection.value == RemotePlaybackController.Connection.Unauthorized) {
                retryPairing()
            } else {
                remote.retry()
                current.value = current.value.copy(busy = false)
            }
        }
    }

    fun pairAgain() {
        if (!current.value.busy) retryPairing()
    }

    fun retryPairing() { current.value = Sheet(pairing = true) }

    fun move() = resolve(move = true)
    fun keepBoth() = resolve(move = false)

    private fun resolve(move: Boolean) {
        val state = current.value
        val target = state.offer ?: return
        if (state.busy) return
        current.value = state.copy(busy = true, error = null)
        viewModelScope.launch {
            val result = if (move) handoff.move(target) else saveMode(target)
            if (result.problem == null) {
                current.value = Sheet()
                if (result.skipped.isNotEmpty() || result.startedFromBeginning) completed.tryEmit(result)
            } else {
                current.value = Sheet(open = true, offer = target, error = result)
            }
        }
    }

    private suspend fun saveMode(mode: PlaybackMode): Handoff.Result = try {
        handoff.keepBoth(mode)
        Handoff.Result()
    } catch (_: IOException) {
        Handoff.Result(Handoff.Problem.TRANSFER)
    }

    fun setVolume(volume: Int) = remote.setVolume(volume)
}
