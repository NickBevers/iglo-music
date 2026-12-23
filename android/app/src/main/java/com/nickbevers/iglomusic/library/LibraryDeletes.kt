package com.nickbevers.iglomusic.library

import android.util.Log
import com.nickbevers.iglomusic.offline.phone.isPhoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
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

    private val running = mutableMapOf<String, Deferred<LibraryDeleteResult>>()
    private val runningKeys = MutableStateFlow<Set<String>>(emptySet())

    /** The keys of deletes that are still running, from [trackKey] and [albumKey]. */
    val inFlight: StateFlow<Set<String>> = runningKeys.asStateFlow()

    /** Songs on the phone only and libraries without a direct connection and a token can't delete. */
    fun available(id: String): Boolean = id.isNotBlank() && !id.isPhoneId() && canWrite()

    /** Throws a [LibraryError] when the library can't be reached. */
    suspend fun deleteTrack(id: String, title: String): LibraryDeleteResult =
        delete(trackKey(id), id, title, listOf(id), albumId = null) { it.deleteTrack(id) }

    /**
     * [trackIds] are the songs the user confirmed. The library refuses the
     * delete when the album has a different number of songs by now.
     * Throws a [LibraryError] when the library can't be reached.
     */
    suspend fun deleteAlbum(id: String, name: String, trackIds: Collection<String>): LibraryDeleteResult =
        delete(albumKey(id), id, name, trackIds, albumId = id) { it.deleteAlbum(id, trackIds.size) }

    /** Waits for a running delete, or returns null when none runs for [key]. */
    suspend fun join(key: String): LibraryDeleteResult? = synchronized(running) { running[key] }?.await()

    // A second request for the same key joins the first, so one confirmation sends one DELETE.
    private suspend fun delete(
        key: String,
        id: String,
        title: String,
        trackIds: Collection<String>,
        albumId: String?,
        send: suspend (LibraryClient) -> LibraryDeleteResult,
    ): LibraryDeleteResult {
        val job = synchronized(running) {
            running[key] ?: scope.async(start = CoroutineStart.LAZY) {
                try {
                    run(id, title, trackIds, albumId, send)
                } finally {
                    synchronized(running) {
                        running.remove(key)
                        runningKeys.value = running.keys.toSet()
                    }
                }
            }.also {
                running[key] = it
                runningKeys.value = running.keys.toSet()
            }
        }
        job.start()
        return job.await()
    }

    private suspend fun run(
        id: String,
        title: String,
        trackIds: Collection<String>,
        albumId: String?,
        send: suspend (LibraryClient) -> LibraryDeleteResult,
    ): LibraryDeleteResult {
        if (!available(id)) return LibraryDeleteResult.NO_TOKEN
        val result = send(connect())
        // A missing song is gone from the share too, for example after an answer that timed out.
        if (result == LibraryDeleteResult.DONE || result == LibraryDeleteResult.MISSING) {
            try {
                forgetPhoneCopies(trackIds, albumId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // The library deleted the files. The next sync marks a copy that stayed as missing.
                warn(error)
            }
        }
        if (result == LibraryDeleteResult.DONE) deleted.tryEmit(title)
        // A missing song, a changed library or a partial delete means the views are out of date too.
        if (result != LibraryDeleteResult.NO_TOKEN && result != LibraryDeleteResult.WRONG_TOKEN) {
            revision.update { it + 1 }
        }
        return result
    }

    companion object {
        fun trackKey(id: String) = "track:$id"
        fun albumKey(id: String) = "album:$id"
    }
}
