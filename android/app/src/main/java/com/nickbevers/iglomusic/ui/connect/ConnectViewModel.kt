package com.nickbevers.iglomusic.ui.connect

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.library.LibraryAddress
import com.nickbevers.iglomusic.library.LibraryConnection
import com.nickbevers.iglomusic.secure.TokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface ConnectState {
    data object Ready : ConnectState
    data object Testing : ConnectState
    data object Removing : ConnectState
    data object StorageError : ConnectState
    data class Invalid(val home: Boolean, val away: Boolean, val token: Boolean) : ConnectState
    data class Failed(val result: LibraryConnection.Result.Failed) : ConnectState
    data class Saved(val result: LibraryConnection.Result.Connected) : ConnectState
}

internal class ConnectViewModel(
    private val connection: LibraryConnection,
    tokenStore: TokenStore,
    private val onTokenRemoved: () -> Unit,
) : ViewModel() {
    private val savedAddresses = MutableStateFlow<LibraryConnection.Addresses?>(null)
    val addresses = savedAddresses.asStateFlow()
    private val savedToken = MutableStateFlow<Boolean?>(null)
    val hasToken = savedToken.asStateFlow()
    private val currentState = MutableStateFlow<ConnectState>(ConnectState.Ready)
    val state = currentState.asStateFlow()

    init {
        viewModelScope.launch {
            val (addresses, hasToken) = withContext(Dispatchers.IO) {
                connection.addresses() to !tokenStore.read().isNullOrEmpty()
            }
            savedAddresses.value = addresses
            savedToken.value = hasToken
        }
    }

    fun clearMessage() {
        when (currentState.value) {
            is ConnectState.Invalid, is ConnectState.Failed, ConnectState.StorageError ->
                currentState.value = ConnectState.Ready
            else -> Unit
        }
    }

    fun test(homeText: String, awayText: String, token: String?, replacing: Boolean) {
        if (!canEdit()) return
        val home = LibraryAddress.parseOrNull(homeText)
        val away = LibraryAddress.parseOrNull(awayText)
        val invalidAway = away == null && awayText.isNotBlank()
        val invalidToken = replacing && savedToken.value == true && token.isNullOrEmpty()
        if (home == null || invalidAway || invalidToken) {
            currentState.value = ConnectState.Invalid(home == null, invalidAway, invalidToken)
            return
        }

        currentState.value = ConnectState.Testing
        viewModelScope.launch {
            val result = connection.test(home, away, token)
            currentState.value = when (result) {
                is LibraryConnection.Result.Failed -> ConnectState.Failed(result)
                is LibraryConnection.Result.Connected -> try {
                    connection.save(home, away, token)
                    ConnectState.Saved(result)
                } catch (_: IllegalStateException) {
                    ConnectState.StorageError
                }
            }
        }
    }

    fun removeToken() {
        if (!canEdit() || savedToken.value != true) return
        currentState.value = ConnectState.Removing
        viewModelScope.launch {
            try {
                connection.removeToken()
                savedToken.value = false
                onTokenRemoved()
                currentState.value = ConnectState.Ready
            } catch (_: IllegalStateException) {
                currentState.value = ConnectState.StorageError
            }
        }
    }

    private fun canEdit(): Boolean = savedToken.value != null &&
        currentState.value != ConnectState.Testing && currentState.value != ConnectState.Removing &&
        currentState.value !is ConnectState.Saved
}
