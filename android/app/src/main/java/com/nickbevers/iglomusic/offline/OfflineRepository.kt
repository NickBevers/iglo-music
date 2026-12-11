package com.nickbevers.iglomusic.offline

import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryConnection
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.offline.db.CoverEntity
import com.nickbevers.iglomusic.offline.db.DownloadEntity
import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.OfflineStorage
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.offline.db.PinTrackEntity
import com.nickbevers.iglomusic.offline.db.TrackEntity
import com.nickbevers.iglomusic.offline.download.DownloadScheduler
import com.nickbevers.iglomusic.offline.download.NoOpDownloadScheduler
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal sealed interface SongRemoval {
    data class Kept(val owner: String) : SongRemoval
    data object Removed : SongRemoval
    data object NeedsConfirmation : SongRemoval
    data object Missing : SongRemoval
}

class OfflineRepository internal constructor(
    private val storage: OfflineStorage,
    private val files: FileStore,
    private val libraryClient: suspend () -> LibraryClient,
    private val scheduler: DownloadScheduler,
    private val now: () -> Long = System::currentTimeMillis,
) {
    constructor(
        storage: OfflineStorage,
        files: FileStore,
        connection: LibraryConnection,
        scheduler: DownloadScheduler = NoOpDownloadScheduler,
    ) : this(storage, files, { connection.connectedClient() }, scheduler)

    private val pinChanges = Mutex()
    private val storageLock = Mutex()
    private val pinDao = storage.pins()
    private val trackDao = storage.tracks()
    private val downloadDao = storage.downloads()
    private val coverDao = storage.covers()

    val pins: Flow<List<PinEntity>> = pinDao.observePins().distinctUntilChanged()

    val downloadedTrackIds: Flow<Set<String>> =
        downloadDao.observeDoneTrackIds().map { it.toSet() }.distinctUntilChanged()

    val songPinIds: Flow<Set<String>> = pins.map { pins ->
        pins.filter { it.kind == PinKind.SONG }.map { it.key }.toSet()
    }.distinctUntilChanged()

    internal val trackPinOwners: Flow<Map<String, String>> = pinDao.observeTrackOwners().map { owners ->
        buildMap { owners.forEach { putIfAbsent(it.trackId, it.title) } }
    }.distinctUntilChanged()

    internal val savedSongs = pinDao.observeSavedSongs().distinctUntilChanged()

    private val orphanFilesRemoved = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    internal val hasPendingPins: Flow<Boolean> = pinDao.observePendingPins().distinctUntilChanged()

    val spaceUsed: Flow<Long> = merge(storage.changes().map {}, orphanFilesRemoved)
        .map { withStorageLock { files.spaceUsed() } }
        .distinctUntilChanged()

    /** Returns the indexed track details for a row in the offline library. */
    suspend fun offlineTrack(trackId: String): TrackEntity? = trackDao.find(trackId)

    internal suspend fun downloadedFile(trackId: String): File? = withStorageLock {
        val track = trackDao.find(trackId) ?: return@withStorageLock null
        if (downloadDao.find(trackId)?.state != DownloadState.DONE) return@withStorageLock null
        files.song(trackId, track.extension).takeIf(File::isRegularFile)
    }

    internal suspend fun playbackCover(albumId: String): ByteArray? = withStorageLock {
        for (size in coverSizes) {
            if (coverDao.find(albumId, size)?.state != DownloadState.DONE) continue
            val file = files.cover(albumId, size)
            if (file.isRegularFile()) return@withStorageLock file.readBytes()
        }
        null
    }

    fun state(kind: PinKind, key: String): Flow<PinState> =
        pinDao.observeProgress(kind, key).map { rows ->
            val total = rows.count { it.trackId != null }
            val done = rows.count { it.state == DownloadState.DONE }
            val failed = rows.firstOrNull { it.state == DownloadState.FAILED }
            when {
                rows.isEmpty() -> PinState.None
                failed != null -> PinState.Failed(failed.error ?: "Download failed.")
                total == 0 && kind == PinKind.SONG -> PinState.Unavailable
                done == total -> PinState.Done
                rows.any { it.state == DownloadState.RUNNING } ->
                    PinState.Downloading(done, total, rows.sumOf { it.bytes ?: 0L })
                else -> PinState.Queued(done, total)
            }
        }.distinctUntilChanged()

    suspend fun pin(kind: PinKind, key: String, title: String, subtitle: String? = null): PinEntity {
        val tracks = resolveTracks(kind, key)
        return pinChanges.withLock {
            val existing = pinDao.find(kind, key)
            val pin = PinEntity(kind, key, title, subtitle, existing?.createdAt ?: now(), null)
            saveResolution(pin, tracks)
        }
    }

    suspend fun resolve(pin: PinEntity) {
        if (pin.kind == PinKind.SONG) {
            refreshSongs(listOf(pin.key))
            return
        }
        val saved = pinDao.find(pin.kind, pin.key) ?: return
        val tracks = resolveTracks(pin.kind, pin.key)
        pinChanges.withLock {
            if (pinDao.find(pin.kind, pin.key) == saved) saveResolution(saved, tracks)
        }
    }

    internal suspend fun refreshSongs(ids: Collection<String>) {
        val saved = ids.distinct().mapNotNull { pinDao.find(PinKind.SONG, it) }
        if (saved.isEmpty()) return
        val tracks = libraryClient().tracks(saved.map { it.key }).associateBy { it.id }
        pinChanges.withLock {
            for (pin in saved) {
                // A pin may change while we fetch its tracks.
                if (pinDao.find(pin.kind, pin.key) == pin) {
                    saveResolution(pin, listOfNotNull(tracks[pin.key]?.offlineTrack()))
                }
            }
        }
    }

    suspend fun unpin(kind: PinKind, key: String) {
        pinChanges.withLock {
            withStorageLock { deletePin(kind, key) }
        }
    }

    internal suspend fun removeSong(id: String, allowFileRemoval: Boolean): SongRemoval =
        pinChanges.withLock {
            withStorageLock {
                val owner = pinDao.findTrackOwner(id)
                when {
                    pinDao.find(PinKind.SONG, id) == null -> SongRemoval.Missing
                    owner == null && !allowFileRemoval -> SongRemoval.NeedsConfirmation
                    !deletePin(PinKind.SONG, id) -> SongRemoval.Missing
                    owner != null -> SongRemoval.Kept(owner)
                    else -> SongRemoval.Removed
                }
            }
        }

    private suspend fun deletePin(kind: PinKind, key: String): Boolean = withContext(NonCancellable) {
        val (removed, hasPins) = storage.transaction {
            if (pinDao.delete(kind, key) == 0) return@transaction null
            removeUnused() to pinDao.hasPins()
        } ?: return@withContext false
        try {
            deleteFiles(removed)
        } finally {
            if (!hasPins) scheduler.cancelAll()
        }
        true
    }

    internal suspend fun <T> withStorageLock(block: suspend () -> T): T =
        withContext(Dispatchers.IO) { storageLock.withLock { block() } }

    // The engine calls this with storageLock held.
    internal suspend fun removeOrphanFiles() {
        val removed = files.removeOrphans(
            keepSong = { name ->
                val id = name.substringBefore('.')
                val track = trackDao.find(id)
                if (track == null) {
                    false
                } else {
                    val song = "$id.${track.extension}"
                    when (downloadDao.find(id)?.state) {
                        DownloadState.DONE -> name == song
                        DownloadState.QUEUED, DownloadState.RUNNING -> name == "$song.part"
                        else -> false
                    }
                }
            },
            keepCover = { name ->
                val stem = name.removeSuffix(".jpg")
                val id = stem.substringBeforeLast('-')
                val size = stem.substringAfterLast('-').toIntOrNull()
                size != null && size in coverSizes && name == "$id-$size.jpg" &&
                    coverDao.find(id, size) != null
            },
        )
        if (removed) orphanFilesRemoved.tryEmit(Unit)
    }

    private suspend fun saveResolution(pin: PinEntity, tracks: List<TrackEntity>): PinEntity {
        val timestamp = now()
        val resolved = pin.copy(lastResolvedAt = timestamp)
        withStorageLock {
            withContext(NonCancellable) {
                val removed = storage.transaction {
                    pinDao.upsert(resolved)
                    val changedFormats = buildSet {
                        for (track in tracks) {
                            val previous = trackDao.find(track.id)
                            if (previous != null && previous.extension != track.extension) add(track.id)
                        }
                    }
                    trackDao.upsert(tracks)
                    pinDao.clearTracks(pin.kind, pin.key)
                    pinDao.insertTracks(tracks.mapIndexed { position, track ->
                        PinTrackEntity(pin.kind, pin.key, track.id, position)
                    })
                    tracks.forEach { queueSong(it, timestamp, it.id in changedFormats) }
                    val albumIds = tracks.map { it.albumId }.filter { it.isNotEmpty() }.distinct()
                    coverDao.insertMissing(albumIds.flatMap { albumId ->
                        coverSizes.map { CoverEntity(albumId, it, DownloadState.QUEUED) }
                    })
                    albumIds.forEach { coverDao.retryFailed(it) }
                    removeUnused()
                }
                try {
                    deleteFiles(removed)
                } finally {
                    scheduler.enqueue()
                }
            }
        }
        return resolved
    }

    private suspend fun resolveTracks(kind: PinKind, key: String): List<TrackEntity> {
        val client = libraryClient()
        val tracks = when (kind) {
            PinKind.ALBUM -> client.album(key).trackList
            PinKind.ARTIST -> client.artist(key).albumList.flatMap { client.album(it.id).trackList }
            PinKind.PLAYLIST -> client.playlist(key).tracks
            PinKind.SONG -> client.tracks(listOf(key)).filter { it.id == key }
        }
        return tracks.distinctBy { it.id }.map(Track::offlineTrack)
    }

    private suspend fun queueSong(track: TrackEntity, timestamp: Long, changedFormat: Boolean) {
        val current = if (changedFormat) null else downloadDao.find(track.id)
        when (current?.state) {
            DownloadState.QUEUED, DownloadState.RUNNING -> return
            DownloadState.DONE -> if (files.song(track.id, track.extension).isRegularFile()) return
            else -> Unit
        }
        val retry = current?.takeIf { it.state == DownloadState.FAILED }
        downloadDao.upsert(
            retry?.copy(state = DownloadState.QUEUED, error = null, updatedAt = timestamp)
                ?: DownloadEntity(track.id, DownloadState.QUEUED, total = track.size, updatedAt = timestamp),
        )
    }

    private suspend fun removeUnused(): List<File> {
        val songs = trackDao.unused().flatMap { track ->
            listOf(files.song(track.id, track.extension), files.partialSong(track.id, track.extension))
        }
        trackDao.deleteUnused()
        val covers = coverDao.unused().flatMap {
            val cover = files.cover(it.albumId, it.size)
            listOf(cover, cover.coverPartial())
        }
        coverDao.deleteUnused()
        return songs + covers
    }

    private fun deleteFiles(removed: List<File>) {
        removed.forEach { Files.deleteIfExists(it.toPath()) }
    }
}

private fun Track.offlineTrack(): TrackEntity {
    requireSafeFileId(id)
    if (albumId.isNotEmpty()) requireSafeFileId(albumId)
    return TrackEntity(id, title, artist, album, albumId, number, duration, songExtension(path), size = null)
}

internal suspend fun LibraryConnection.connectedClient(homeFirst: Boolean = false): LibraryClient =
    when (val result = resolve(homeFirst)) {
        is LibraryConnection.Result.Connected -> client(result.address)
        is LibraryConnection.Result.NeedsTrust -> throw LibraryError.TrustRequired()
        is LibraryConnection.Result.Failed -> {
            val errors = listOfNotNull(result.home, result.away)
            throw errors.firstOrNull { it is LibraryError.KeyChanged }
                ?: errors.firstOrNull { it !is LibraryError.Unreachable }
                ?: LibraryError.Unreachable()
        }
    }
