package com.nickbevers.iglomusic.ui.downloads

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

internal fun ConnectivityManager.defaultNetwork() = callbackFlow {
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            trySend(network)
        }

        override fun onLost(network: Network) {
            trySend(null)
        }
    }
    registerDefaultNetworkCallback(callback)
    trySend(activeNetwork)
    awaitClose { unregisterNetworkCallback(callback) }
}.distinctUntilChanged()

internal fun ConnectivityManager.unmeteredNetwork() = callbackFlow {
    fun update(capabilities: NetworkCapabilities?) {
        trySend(
            capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
        )
    }

    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            update(capabilities)
        }

        override fun onLost(network: Network) {
            update(null)
        }
    }
    registerDefaultNetworkCallback(callback)
    update(getNetworkCapabilities(activeNetwork))
    awaitClose { unregisterNetworkCallback(callback) }
}.distinctUntilChanged()
