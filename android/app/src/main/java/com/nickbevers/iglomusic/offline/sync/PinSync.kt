package com.nickbevers.iglomusic.offline.sync

import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.library.model.Status
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.offline.playlists.PlaylistRepository
import com.nickbevers.iglomusic.offline.playlists.SyncedPlaylists
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class PinSync(
    private val repository: OfflineRepository,
    private val connect: suspend () -> Pair<LibraryClient, Status>,
    private val store: SyncStore,
    private val playlists: PlaylistRepository? = null,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val runs = Mutex()
    private val missingFromLibrary = mutableSetOf<String>()
    private val state = MutableStateFlow(SyncState(record = store.read()))
    val status = state.asStateFlow()

    suspend fun run() = runs.withLock {
        if (playlists == null && repository.pinSnapshot().isEmpty()) return@withLock

        val previous = state.value.record
        state.value = SyncState(previous, running = true)
        val progress = SyncProgress()
        try {
            val (client, library) = connect()
            library.requireSyncAvailable()
            val scanChanged = previous.lastGoodAt == null || previous.scanIncomplete || previous.scanned != library.scanned
            val syncedPlaylists = if (playlists == null) null else progress.fetchPlaylist {
                playlists.sync(client, scanChanged) { action ->
                    progress.fetchPlaylist {
                        action()
                        progress.markSynced()
                    }
                }
            } ?: SyncedPlaylists(emptyMap(), emptyMap())
            val pins = repository.pinSnapshot()
            repository.withDownloadClaimsLock { syncPins(pins, client, scanChanged, progress, syncedPlaylists) }

            val finished = now()
            if (progress.failed && !progress.synced) {
                save(previous.copy(lastFinishedAt = finished, result = SyncResult.ERROR, pausedAfterProgress = false))
            } else {
                val scanned = if (progress.failed) previous.scanned else library.scanned
                save(SyncRecord(finished, SyncResult.OK, finished, scanned, scanIncomplete = scanChanged && progress.failed))
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val result = when (error) {
                is SyncPaused -> error.result
                is LibraryError.Unreachable -> SyncResult.UNREACHABLE
                is LibraryError.TrustRequired -> SyncResult.TRUST_REQUIRED
                is LibraryError.KeyChanged -> SyncResult.KEY_CHANGED
                else -> SyncResult.ERROR
            }
            save(previous.copy(
                lastFinishedAt = now(),
                result = result,
                pausedAfterProgress = error is SyncPaused && progress.synced,
            ))
        } finally {
            state.value = state.value.copy(running = false)
        }
    }

    private suspend fun syncPins(
        pins: List<PinEntity>,
        client: LibraryClient,
        scanChanged: Boolean,
        progress: SyncProgress,
        syncedPlaylists: SyncedPlaylists?,
    ) {
        if (scanChanged) missingFromLibrary.clear()
        backfillTrackTags(client, progress)
        for (pin in pins) {
            if (pin.kind == PinKind.PLAYLIST && syncedPlaylists != null) {
                val resolved = progress.fetchPlaylist {
                    repository.resolvePlaylistPin(pin, syncedPlaylists.idsByName, syncedPlaylists.tagsByTrack)
                }
                if (resolved == true) progress.markSynced()
            } else if (pin.kind != PinKind.SONG && (scanChanged || pin.kind == PinKind.PLAYLIST)) {
                progress.resolve { repository.resolve(pin, client) }
            }
        }
        if (scanChanged) {
            val songs = pins.filter { it.kind == PinKind.SONG }
            for (batch in songs.chunked(LibraryClient.TRACK_BATCH_SIZE)) {
                val ids = batch.mapTo(linkedSetOf()) { it.key }
                val tracks = progress.fetch { client.tracks(ids) }?.associateBy { it.id } ?: continue
                for (pin in batch) {
                    progress.resolve { repository.resolveSong(pin, tracks[pin.key], client, ids, tracks.keys) }
                }
            }
        }
    }

    private suspend fun backfillTrackTags(client: LibraryClient, progress: SyncProgress) {
        val missing = (repository.missingMoveTagIds() + repository.missingBrowseTagIds()).toSet()
        missingFromLibrary.retainAll(missing)
        for (batch in missing.filterNot(missingFromLibrary::contains).chunked(LibraryClient.TRACK_BATCH_SIZE)) {
            val tracks = progress.fetch { client.tracks(batch) } ?: continue
            val found = tracks.filter { it.id in batch }
            repository.saveTrackTags(found)
            missingFromLibrary.addAll(batch - found.mapTo(mutableSetOf()) { it.id })
        }
    }

    private fun save(record: SyncRecord) {
        val previous = state.value.record
        val changed = previous.result?.message(previous.pausedAfterProgress) !=
            record.result?.message(record.pausedAfterProgress)
        store.write(record)
        state.value = SyncState(record, announceResult = changed)
    }
}

private class SyncProgress {
    var failed = false
        private set
    var synced = false
        private set

    fun markSynced() { synced = true }

    suspend fun <T> fetchPlaylist(action: suspend () -> T): T? = try {
        action()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        failed = true
        null
    }

    suspend fun resolve(action: suspend () -> Boolean) {
        if (fetch(action) == true) synced = true
    }

    suspend fun <T> fetch(action: suspend () -> T): T? = try {
        action()
    } catch (error: Exception) {
        when (error) {
            is SyncPaused, is CancellationException, is LibraryError.Unreachable,
            is LibraryError.TrustRequired, is LibraryError.KeyChanged, is LibraryError.ResponseRead -> throw error
            is LibraryError.Server -> if (error.retryable) throw error else null.also { failed = true }
            else -> null.also { failed = true }
        }
    }
}
