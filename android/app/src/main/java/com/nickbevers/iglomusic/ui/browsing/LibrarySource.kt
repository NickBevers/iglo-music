package com.nickbevers.iglomusic.ui.browsing

import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryConnection
import com.nickbevers.iglomusic.library.LibraryError
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class LibrarySource(
    private val connection: LibraryConnection,
) {
    private val mutex = Mutex()
    @Volatile private var client: LibraryClient? = null

    suspend fun client(reconnect: Boolean): LibraryClient = mutex.withLock {
        if (reconnect) client = null
        client ?: when (val result = connection.resolve()) {
            is LibraryConnection.Result.Connected -> connection.client(result.address).also { client = it }
            is LibraryConnection.Result.NeedsTrust -> throw LibraryError.TrustRequired()
            is LibraryConnection.Result.Failed -> throw listOfNotNull(result.away, result.home)
                .minByOrNull { it.priority } ?: LibraryError.Unreachable()
        }
    }

    fun isCurrent(loaded: LibraryClient?): Boolean = loaded != null && loaded === client

    suspend fun forget(failed: LibraryClient) = mutex.withLock {
        if (client === failed) client = null
    }

    private val LibraryError.priority: Int
        get() = when (this) {
            is LibraryError.KeyChanged -> 0
            is LibraryError.TrustRequired -> 1
            is LibraryError.WrongToken -> 2
            is LibraryError.NotALibrary -> 3
            is LibraryError.Server, is LibraryError.ResponseRead -> 4
            is LibraryError.Unreachable -> 5
        }
}
