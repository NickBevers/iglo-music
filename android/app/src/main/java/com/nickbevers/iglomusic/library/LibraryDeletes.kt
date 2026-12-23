package com.nickbevers.iglomusic.library

import android.util.Log
import com.nickbevers.iglomusic.offline.phone.isPhoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Deletes songs and albums from the library for every device. A delete
 * runs in the app scope, so closing the sheet can't stop it halfway between
 * the library and the phone.
 */
internal class LibraryDeletes(
    private val canWrite: () -> Boolean,
    private val connect: suspend () -> LibraryClient,
    private val forgetPhoneCopies: suspend (trackIds: Collection<String>, albumId: String?) -> Unit,
    private val scope: CoroutineScope,
    private val warn: (Exception) -> Unit = {
        Log.w("LibraryDeletes", "Could not remove the phone copy of a deleted song.", it)
    },
) {
    private val revision = MutableStateFlow(0)

    /** Counts the deletes that changed the library, so browsing can load it again. */
    val changes: StateFlow<Int> = revision.asStateFlow()

    private val deleted = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** The titles of songs and albums that were deleted. */
    val done = deleted.asSharedFlow()

    /** Songs on the phone only and libraries without a direct connection and a token can't delete. */
    fun available(id: String): Boolean = id.isNotBlank() && !id.isPhoneId() && canWrite()

    /** Throws a [LibraryError] when the library can't be reached. */
    suspend fun deleteTrack(id: String, title: String): LibraryDeleteResult =
        delete(id, title, listOf(id), albumId = null) { it.deleteTrack(id) }

    /** Throws a [LibraryError] when the library can't be reached. */
    suspend fun deleteAlbum(id: String, name: String, trackIds: Collection<String>): LibraryDeleteResult =
        delete(id, name, trackIds, albumId = id) { it.deleteAlbum(id) }

    private suspend fun delete(
        id: String,
        title: String,
        trackIds: Collection<String>,
        albumId: String?,
        send: suspend (LibraryClient) -> LibraryDeleteResult,
    ): LibraryDeleteResult = scope.async {
        if (!available(id)) return@async LibraryDeleteResult.NO_TOKEN
        val result = send(connect())
        if (result == LibraryDeleteResult.DONE) {
            try {
                forgetPhoneCopies(trackIds, albumId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // The library deleted the files. The next sync marks a copy that stayed as missing.
                warn(error)
            }
            deleted.tryEmit(title)
        }
        // A missing song, a changed library or a partial delete means the views are out of date too.
        if (result != LibraryDeleteResult.NO_TOKEN && result != LibraryDeleteResult.WRONG_TOKEN) {
            revision.update { it + 1 }
        }
        result
    }.await()
}
