package com.nickbevers.iglomusic.ui.browsing

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

internal fun CoroutineScope.observeLibraryNetwork(networks: Flow<*>, revalidate: () -> Unit) {
    launch {
        networks.drop(1).collect { revalidate() }
    }
}
