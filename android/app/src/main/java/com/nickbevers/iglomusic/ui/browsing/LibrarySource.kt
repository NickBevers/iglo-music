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
    private var client: LibraryClient? = null

    suspend fun client(reconnect: Boolean): LibraryClient = mutex.withLock {
        if (reconnect) client = null
        client ?: when (val result = connection.resolve()) {
            is LibraryConnection.Result.Connected -> connection.client(result.address).also { client = it }
            is LibraryConnection.Result.Failed -> throw listOfNotNull(result.away, result.home)
                .minByOrNull { it.priority } ?: LibraryError.Unreachable()
        }
    }

    private val LibraryError.priority: Int
        get() = when (this) {
            is LibraryError.WrongToken -> 0
            is LibraryError.NotALibrary -> 1
            is LibraryError.Server -> 2
            is LibraryError.Unreachable -> 3
        }
}
