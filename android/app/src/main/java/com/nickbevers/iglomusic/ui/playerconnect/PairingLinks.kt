package com.nickbevers.iglomusic.ui.playerconnect

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class PairingLinks : ViewModel() {
    // We drop any pending link if the process dies.
    private var pending: String? = null
    private var nextDelivery = 0L
    private val delivery = MutableStateFlow(0L)
    val pendingDelivery = delivery.asStateFlow()

    fun offer(link: String) {
        pending = link
        delivery.value = ++nextDelivery
    }

    fun take(): String? {
        val link = pending
        pending = null
        delivery.value = 0
        return link
    }
}
