package com.nickbevers.iglomusic.offline

sealed interface PinState {
    data object None : PinState
    data object Unavailable : PinState
    data class Queued(val done: Int, val total: Int) : PinState
    data class Downloading(val done: Int, val total: Int, val bytes: Long) : PinState
    data object Done : PinState
    data class Failed(val reason: String) : PinState
}
