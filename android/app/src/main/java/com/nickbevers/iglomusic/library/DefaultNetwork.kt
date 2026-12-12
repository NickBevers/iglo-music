package com.nickbevers.iglomusic.library

import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

internal fun ConnectivityManager.defaultNetwork() = callbackFlow {
    val lock = Any()
    var current: Network? = null
    var receivedCallback = false
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            synchronized(lock) {
                receivedCallback = true
                current = network
                trySend(network)
            }
        }

        override fun onLost(network: Network) {
            synchronized(lock) {
                if (!receivedCallback || current == network) {
                    current = null
                    trySend(null)
                }
                receivedCallback = true
            }
        }
    }
    registerDefaultNetworkCallback(callback)
    synchronized(lock) {
        if (!receivedCallback) {
            current = activeNetwork
            trySend(current)
        }
    }
    awaitClose { unregisterNetworkCallback(callback) }
}.distinctUntilChanged()
