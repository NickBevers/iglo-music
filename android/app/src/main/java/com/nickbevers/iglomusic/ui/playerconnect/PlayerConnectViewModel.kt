package com.nickbevers.iglomusic.ui.playerconnect

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.connection.PairingReply
import com.nickbevers.iglomusic.connection.PlayerConnection
import com.nickbevers.iglomusic.connection.PlayerOrigin
import com.nickbevers.iglomusic.connection.QrPairing
import com.nickbevers.iglomusic.library.LibraryAddress
import com.nickbevers.iglomusic.library.LibraryConnection
import com.nickbevers.iglomusic.playback.remote.PlayerHttpError
import com.nickbevers.iglomusic.playback.remote.PlayerPairingResponseError
import com.nickbevers.iglomusic.playback.remote.PlayerPinMismatch
import java.io.IOException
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
    private val library: LibraryConnection,
    private val draftAway: String? = null,
    private val exchangeCode: suspend (PlayerOrigin, String, String) -> PairingReply,
) : ViewModel() {
    constructor(connection: PlayerConnection, library: LibraryConnection, draftAway: String?) : this(
        connection::settings, connection::probeKey, connection::test, connection::save,
        library = library,
        draftAway = draftAway,
        exchangeCode = connection::exchangePairingCode,
    )

    sealed interface State {
        data object Ready : State
        data object Testing : State
        data object Saved : State
        data object SavedWithLibrary : State
        class ConfirmQr(
            val hostPort: String,
            val pin: String,
            val replacesHost: String?,
            val library: LibraryDetails? = null,
            val storageError: Boolean = false,
        ) : State
        data class NeedsTrust(val origin: PlayerOrigin, val pin: String, val changed: Boolean) : State
        data class Error(val problem: Problem) : State
    }

    class LibraryDetails(val address: LibraryAddress, val fingerprint: String, val replacesHome: LibraryAddress?)

    enum class Problem {
        ADDRESS, PIN, PIN_MISMATCH, TOKEN, UNREACHABLE, STORAGE, RESPONSE,
        INVALID_QR, EXPIRED_CODE, TOO_MANY_TRIES, QR_UNREACHABLE,
    }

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
    private class PendingPair(val qr: QrPairing, val reply: PairingReply? = null)

    private var awaitingPair: PendingPair? = null

    init {
        work.launch { initial.value = loadSettings() }
    }

    fun clearError() {
        if (current.value is State.Error) current.value = State.Ready
    }

    fun test(address: String, token: String?, fingerprint: String) {
        if (current.value != State.Ready && current.value !is State.Error) return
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

    fun receiveLink(links: PairingLinks): Boolean {
        when (current.value) {
            State.Testing, State.Saved, State.SavedWithLibrary -> return false
            else -> Unit
        }
        val link = links.take() ?: return false
        if (current.value is State.ConfirmQr) return false
        val pairing = QrPairing.parse(link)
        if (pairing == null) {
            awaitingTrust = null
            awaitingPair = null
            current.value = State.Error(Problem.INVALID_QR)
        } else {
            confirmQr(pairing)
        }
        return true
    }

    fun confirmQr(pairing: QrPairing) {
        when (current.value) {
            State.Testing, State.Saved, State.SavedWithLibrary, is State.ConfirmQr -> return
            else -> Unit
        }
        val saved = initial.value
        val replacesHost = if (saved?.fingerprint != null &&
            (saved.origin != pairing.origin || saved.fingerprint != pairing.fingerprint)
        ) saved.origin?.host else null
        awaitingTrust = null
        awaitingPair = PendingPair(pairing)
        current.value = State.ConfirmQr(pairing.hostPort, pairing.fingerprint, replacesHost)
    }

    fun cancelQr(confirmation: State.ConfirmQr) {
        if (current.value !== confirmation) return
        awaitingPair = null
        current.value = State.Ready
    }

    fun pairQr(confirmation: State.ConfirmQr) {
        if (current.value !== confirmation) return
        val pairing = awaitingPair ?: return
        awaitingPair = null
        current.value = State.Testing
        work.launch {
            current.value = if (pairing.reply == null) redeem(pairing.qr, confirmation)
                else saveBoth(pairing.qr, pairing.reply, confirmation)
        }
    }

    private suspend fun redeem(pairing: QrPairing, confirmation: State.ConfirmQr): State {
        val reply = try {
            exchangeCode(pairing.origin, pairing.fingerprint, pairing.code)
        } catch (_: PlayerPairingResponseError) {
            return State.Error(Problem.RESPONSE)
        } catch (_: PlayerPinMismatch) {
            return State.Error(Problem.PIN_MISMATCH)
        } catch (error: PlayerHttpError) {
            return State.Error(when (error.code) {
                403 -> Problem.EXPIRED_CODE
                429 -> Problem.TOO_MANY_TRIES
                else -> Problem.RESPONSE
            })
        } catch (_: IOException) {
            return State.Error(Problem.QR_UNREACHABLE)
        }
        val offered = reply.library ?: return savePairing(pairing.origin, reply.token, pairing.fingerprint)
        awaitingPair = PendingPair(pairing, reply)
        return State.ConfirmQr(
            confirmation.hostPort, confirmation.pin, confirmation.replacesHost,
            LibraryDetails(offered.address, offered.fingerprint, library.replacedHome(offered)),
        )
    }

    private suspend fun saveBoth(pairing: QrPairing, reply: PairingReply, confirmation: State.ConfirmQr): State {
        val offered = checkNotNull(reply.library)
        val saved = savePairing(pairing.origin, reply.token, pairing.fingerprint)
        if (saved != State.Saved) return saved
        return try {
            library.savePairing(offered, draftAway)
            State.SavedWithLibrary
        } catch (_: IllegalStateException) {
            awaitingPair = PendingPair(pairing, reply)
            State.ConfirmQr(
                confirmation.hostPort, confirmation.pin, confirmation.replacesHost,
                confirmation.library, storageError = true,
            )
        }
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
                PlayerConnection.TestResult.Ok -> savePairing(draft.origin, draft.token, draft.pin)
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

    private suspend fun savePairing(origin: PlayerOrigin, token: String?, pin: String): State = try {
        save(origin, token, pin)
        State.Saved
    } catch (_: IllegalStateException) {
        State.Error(Problem.STORAGE)
    } catch (_: IllegalArgumentException) {
        State.Error(Problem.TOKEN)
    }

    private fun trust(draft: Draft, presented: String, changed: Boolean): State.NeedsTrust {
        awaitingTrust = draft
        return State.NeedsTrust(draft.origin, presented, changed)
    }

    private fun String.compact() = filterNot { it == ' ' || it == ':' }
}
