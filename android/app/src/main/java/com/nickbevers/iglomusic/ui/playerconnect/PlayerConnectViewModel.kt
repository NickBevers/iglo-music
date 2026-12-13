package com.nickbevers.iglomusic.ui.playerconnect

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.connection.PlayerConnection
import com.nickbevers.iglomusic.connection.PlayerOrigin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal class PlayerConnectViewModel(
    private val loadSettings: suspend () -> PlayerConnection.Settings,
    private val probeKey: suspend (PlayerOrigin) -> String?,
    private val testConnection: suspend (PlayerOrigin, String?, String?) -> PlayerConnection.TestResult,
    private val save: suspend (PlayerOrigin, String?, String?) -> Unit,
    scope: CoroutineScope? = null,
) : ViewModel() {
    constructor(connection: PlayerConnection) : this(
        connection::settings, connection::probeKey, connection::test, connection::save,
    )

    sealed interface State {
        data object Ready : State
        data object Testing : State
        data object Saved : State
        data class NeedsTrust(val origin: PlayerOrigin, val pin: String, val changed: Boolean) : State
        data class Error(val problem: Problem) : State
    }

    enum class Problem { ADDRESS, PIN, PIN_MISMATCH, TOKEN, UNREACHABLE, STORAGE, RESPONSE }

    private enum class PinSource { ENTERED, SAVED, APPROVED }

    private class Draft(
        val origin: PlayerOrigin,
        val token: String?,
        val pin: String?,
        val pinSource: PinSource,
    )

    private val work = scope ?: viewModelScope
    private val initial = MutableStateFlow<PlayerConnection.Settings?>(null)
    val settings = initial.asStateFlow()
    private val current = MutableStateFlow<State>(State.Ready)
    val state = current.asStateFlow()
    private var awaitingTrust: Draft? = null

    init {
        work.launch { initial.value = loadSettings() }
    }

    fun clearError() {
        if (current.value is State.Error) current.value = State.Ready
    }

    fun test(address: String, token: String?, fingerprint: String) {
        if (current.value == State.Testing || current.value is State.NeedsTrust || current.value == State.Saved) return
        val origin = runCatching { PlayerOrigin.parseForPairing(address) }.getOrNull()
        if (origin == null) {
            current.value = State.Error(Problem.ADDRESS)
            return
        }
        val pin = fingerprint.takeIf { it.isNotBlank() }
        if (pin != null && !pin.compact().matches(Regex("[0-9a-fA-F]{64}"))) {
            current.value = State.Error(Problem.PIN)
            return
        }
        val saved = initial.value?.takeIf { it.origin == origin }?.fingerprint
        val draft = Draft(origin, token, pin ?: saved, if (pin == null) PinSource.SAVED else PinSource.ENTERED)
        run(draft)
    }

    fun trustKey() {
        val key = current.value as? State.NeedsTrust ?: return
        val draft = awaitingTrust ?: return
        awaitingTrust = null
        run(Draft(draft.origin, draft.token, key.pin, PinSource.APPROVED))
    }

    fun cancelTrust() {
        awaitingTrust = null
        if (current.value is State.NeedsTrust) current.value = State.Ready
    }

    private fun run(draft: Draft) {
        current.value = State.Testing
        work.launch {
            if (draft.pin == null) {
                val presented = probeKey(draft.origin)
                current.value = if (presented != null) trust(draft, presented, changed = false)
                    else State.Error(Problem.UNREACHABLE)
                return@launch
            }
            current.value = when (testConnection(draft.origin, draft.token, draft.pin)) {
                PlayerConnection.TestResult.Ok -> try {
                    save(draft.origin, draft.token, draft.pin)
                    State.Saved
                } catch (_: IllegalStateException) {
                    State.Error(Problem.STORAGE)
                } catch (_: IllegalArgumentException) {
                    State.Error(Problem.TOKEN)
                }
                PlayerConnection.TestResult.Unauthorized -> State.Error(Problem.TOKEN)
                PlayerConnection.TestResult.Unreachable -> {
                    val presented = probeKey(draft.origin)
                    if (presented != null && !presented.compact().equals(draft.pin.compact(), ignoreCase = true)) {
                        when (draft.pinSource) {
                            PinSource.ENTERED -> State.Error(Problem.PIN_MISMATCH)
                            PinSource.SAVED -> trust(draft, presented, changed = true)
                            PinSource.APPROVED -> State.Error(Problem.UNREACHABLE)
                        }
                    } else State.Error(Problem.UNREACHABLE)
                }
                is PlayerConnection.TestResult.Other -> State.Error(Problem.RESPONSE)
            }
        }
    }

    private fun trust(draft: Draft, presented: String, changed: Boolean): State.NeedsTrust {
        awaitingTrust = draft
        return State.NeedsTrust(draft.origin, presented, changed)
    }

    private fun String.compact() = filterNot { it == ' ' || it == ':' }
}
