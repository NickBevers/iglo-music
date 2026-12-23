package com.nickbevers.iglomusic.offline

import android.util.Log
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryConnection
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.offline.db.CoverEntity
import com.nickbevers.iglomusic.offline.db.DownloadEntity
import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.OfflineStorage
import com.nickbevers.iglomusic.offline.db.PinCompletion
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.offline.db.PinTrackEntity
import com.nickbevers.iglomusic.offline.db.PlaylistDao
import com.nickbevers.iglomusic.offline.db.PlaylistEntity
import com.nickbevers.iglomusic.offline.db.PlaylistEntryEntity
import com.nickbevers.iglomusic.offline.db.PlaylistEntryTrack
import com.nickbevers.iglomusic.offline.db.TrackEntity
import com.nickbevers.iglomusic.offline.download.DownloadScheduler
import com.nickbevers.iglomusic.offline.download.NoOpDownloadScheduler
import com.nickbevers.iglomusic.offline.playlists.PlaylistTrackTags
import com.nickbevers.iglomusic.offline.playlists.downloadTrack
import com.nickbevers.iglomusic.offline.sync.SyncPaused
import com.nickbevers.iglomusic.offline.sync.SyncResult
import com.nickbevers.iglomusic.offline.sync.requireSyncAvailable
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.updateAndGet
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
    private val onTracksMoved: suspend (Map<String, String>) -> Unit = {},
    private val warnQueueRemap: () -> Unit = {
        Log.w("OfflineRepository", "Could not update the playback queue after a song moved.")
    },
    private val playlistDao: PlaylistDao? = null,
    private val loadPlaylistForPin: (suspend (String) -> String)? = null,
    browseScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val now: () -> Long = System::currentTimeMillis,
) {
    constructor(
        storage: OfflineStorage,
        files: FileStore,
        connection: LibraryConnection,
        scheduler: DownloadScheduler = NoOpDownloadScheduler,
    ) : this(storage, files, { connection.connectedClient() }, scheduler)

    private val pinChanges = Mutex()
    private var lastPinWrite = Long.MIN_VALUE
    private val storageLock = Mutex()
    private val downloadClaims = Mutex()
    private val songFileMoves = SongFileMoves(files)
    private val pendingQueueMoves = PendingQueueMoves(
        files.song("moves", "txt").parentFile!!.resolveSibling("queue-track-moves.txt"),
    )
    private val moveSignals = Channel<Unit>(Channel.CONFLATED)
    private val deliveringMoves = Mutex()
    private val pinDao = storage.pins()
    private val trackDao = storage.tracks()
    private val downloadDao = storage.downloads()
    private val coverDao = storage.covers()

    val pins: Flow<List<PinEntity>> = pinDao.observePins().distinctUntilChanged()

    val downloadedTrackIds: Flow<Set<String>> =
        downloadDao.observeDoneTrackIds().map { it.toSet() }.distinctUntilChanged()

    internal val completePins: Flow<Set<Pair<PinKind, String>>> =
        combine(
            pinDao.observeGroupCompletion().distinctUntilChanged(),
            playlistDao?.observeAll() ?: flowOf(emptyList()),
            ::completePinIds,
        ).distinctUntilChanged()
            .shareIn(browseScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), replay = 1)

    val songPinIds: Flow<Set<String>> = pins.map { pins ->
        pins.filter { it.kind == PinKind.SONG }.map { it.key }.toSet()
    }.distinctUntilChanged()

    internal val trackPinOwners: Flow<Map<String, String>> = pinDao.observeTrackOwners().map { owners ->
        buildMap { owners.forEach { putIfAbsent(it.trackId, it.title) } }
    }.distinctUntilChanged()

    private val catalogRevision = MutableStateFlow(0L)
    private val downloadedCatalogs by lazy {
        combine(downloadedTrackIds, storage.trackChanges(), catalogRevision) { ids, _, revision ->
            val rows = if (ids.isEmpty()) emptyList() else trackDao.downloaded()
            revision to rows
        }.distinctUntilChanged().map { (revision, rows) -> revision to DownloadedLibrary.load(rows, files) }
            .shareIn(browseScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), replay = 1)
    }

    /** The songs on the phone with their album and artist, without reading the files. */
    internal val downloadedSongs: Flow<List<SongKeys>> by lazy {
        combine(downloadedTrackIds, storage.trackChanges()) { ids, _ ->
            if (ids.isEmpty()) emptyList() else trackDao.downloaded().songKeys()
        }.distinctUntilChanged()
            .shareIn(browseScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), replay = 1)
    }

    internal val playlistTracks: Flow<List<PlaylistEntryTrack>> =
        (playlistDao?.observeEntryTracks() ?: flowOf(emptyList())).distinctUntilChanged()
            .shareIn(browseScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), replay = 1)

    internal val downloadedLibrary by lazy { downloadedCatalogs.map { it.second } }

    internal val freshDownloadedLibrary = flow {
        val revision = catalogRevision.updateAndGet { it + 1 }
        emitAll(downloadedCatalogs.filter { it.first >= revision }.map { it.second })
    }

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

    @OptIn(ExperimentalCoroutinesApi::class)
    fun state(kind: PinKind, key: String): Flow<PinState> {
        val dao = playlistDao
        if (kind != PinKind.PLAYLIST || dao == null) return pinState(kind, key)
        return combine(dao.observeAll(), pins) { playlists, pinned ->
            val playlist = playlists.findPlaylist(key)
            pinned.firstOrNull { it.kind == kind && playlist != null && it.linksTo(playlist) }?.key ?: key
        }.distinctUntilChanged().flatMapLatest { pinState(kind, it) }
    }

    private fun completePinIds(
        progress: List<PinCompletion>,
        playlists: List<PlaylistEntity>,
    ): Set<Pair<PinKind, String>> = buildSet {
        for ((pin, complete) in progress) {
            if (complete) add(pin.kind to pin.key)
        }
        val playlistPins = progress.filter { it.pin.kind == PinKind.PLAYLIST }
        if (playlistPins.isEmpty()) return@buildSet
        for (playlist in playlists) {
            val linked = playlistPins.firstOrNull { it.pin.linksTo(playlist) } ?: continue
            for (id in listOfNotNull(playlist.localId, playlist.serverId)) {
                if (linked.complete) add(PinKind.PLAYLIST to id)
                else remove(PinKind.PLAYLIST to id)
            }
        }
    }

    private fun pinState(kind: PinKind, key: String): Flow<PinState> =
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
        if (kind == PinKind.PLAYLIST && playlistDao != null) {
            pinLocalPlaylist(key, title, subtitle)?.let { return it }

            // The online browse page can supply a name before the first sync.
            val id = loadPlaylistForPin?.invoke(key) ?: throw LibraryError.Server(404)
            return pinLocalPlaylist(id, title, subtitle, legacyName = key) ?: throw LibraryError.Server(404)
        }
        val wasPinned = pinChanges.withLock { pinDao.find(kind, key) != null }
        val client = libraryClient()
        client.checkPinStatus(wasPinned)
        val tracks = resolveTracks(client, kind, key)
        client.checkPinStatus(wasPinned)
        if (tracks == null) throw LibraryError.Server(404)
        return pinChanges.withLock {
            val existing = pinDao.find(kind, key)
            val pin = existing?.copy(title = title, subtitle = subtitle)
                ?: PinEntity(kind, key, title, subtitle, now(), null)
            if (kind != PinKind.SONG || tracks.isNotEmpty()) saveResolution(pin, tracks)
            else if (existing != null) markMissing(pin)
            else throw LibraryError.Server(404)
        }
    }

    private suspend fun pinLocalPlaylist(
        key: String,
        title: String,
        subtitle: String?,
        legacyName: String? = null,
    ): PinEntity? = pinChanges.withLock {
        val dao = requireNotNull(playlistDao)
        val playlist = dao.all().findPlaylist(key) ?: return@withLock null
        if (playlist.deleted) throw LibraryError.Server(404)
        val kind = PinKind.PLAYLIST
        val existing = findPlaylistPin(key)
            ?: legacyName?.let { pinDao.find(kind, it)?.takeIf { pin -> pin.localPlaylistId == null } }
        val pin = existing?.copy(title = title, subtitle = subtitle, localPlaylistId = playlist.localId)
            ?: PinEntity(kind, playlist.pinKey, title, subtitle, now(), null, localPlaylistId = playlist.localId)
        saveResolution(pin, dao.entries(playlist.localId).availableTracks(), key = playlist.pinKey)
    }

    suspend fun resolve(pin: PinEntity) {
        val saved = pinChanges.withLock {
            if (pin.kind == PinKind.PLAYLIST) {
                val current = findPlaylistPin(pin.key) ?: return
                val id = current.localPlaylistId ?: playlistDao?.all()?.findPlaylist(pin.key)?.localId
                if (id != null) {
                    resolveLocalPlaylistPin(current.copy(localPlaylistId = id))
                    return
                }
                current
            } else pinDao.find(pin.kind, pin.key)
        } ?: return
        if (saved.kind == PinKind.PLAYLIST && loadPlaylistForPin != null) {
            val id = sourceOrMissing { loadPlaylistForPin.invoke(saved.key) }
            pinChanges.withLock {
                if (pinDao.find(saved.kind, saved.key) == saved) {
                    if (id == null) markMissing(saved)
                    else resolveLocalPlaylistPin(saved.copy(localPlaylistId = id))
                }
            }
            return
        }
        val client = libraryClient()
        client.status().requireSyncAvailable()
        if (saved.kind == PinKind.SONG) {
            resolveSong(saved, client.tracks(listOf(saved.key)).firstOrNull { it.id == saved.key }, client)
        } else resolve(saved, client)
    }

    internal suspend fun pinSnapshot(): List<PinEntity> = pinChanges.withLock { pins.first() }

    internal suspend fun resolve(pin: PinEntity, client: LibraryClient): Boolean =
        applyResolution(pin, resolveTracks(client, pin.kind, pin.key), client)

    internal suspend fun refreshPlaylistPins(id: String) = pinChanges.withLock {
        for (pin in pins.first().filter { it.kind == PinKind.PLAYLIST && it.localPlaylistId == id }) {
            resolveLocalPlaylistPin(pin)
        }
    }

    internal suspend fun resolvePlaylistPin(
        pin: PinEntity,
        legacyIds: Map<String, String>,
        tags: Map<String, PlaylistTrackTags>,
    ): Boolean =
        pinChanges.withLock {
            if (pinDao.find(pin.kind, pin.key) != pin) return@withLock false
            if (pin.localPlaylistId != null) return@withLock resolveLocalPlaylistPin(pin, tags)

            val serverId = legacyIds[pin.key] ?: return@withLock false
            val localId = playlistDao?.localIdForServer(serverId) ?: return@withLock false
            resolveLocalPlaylistPin(pin.copy(localPlaylistId = localId), tags)
        }

    private suspend fun resolveLocalPlaylistPin(pin: PinEntity, tags: Map<String, PlaylistTrackTags> = emptyMap()): Boolean {
        val dao = requireNotNull(playlistDao)
        val local = pin.localPlaylistId?.let { dao.find(it) }
            ?: dao.localIdForServer(pin.key)?.let { dao.find(it) }
        if (local == null || local.playlist.deleted) {
            markMissing(pin)
        } else {
            saveResolution(
                pin.copy(localPlaylistId = local.playlist.localId, title = local.playlist.name),
                local.entries.availableTracks(),
                key = local.playlist.pinKey,
                playlistTags = tags,
            )
        }
        return true
    }

    // The existing playlist page supplies a name. The download list supplies the stored key.
    private suspend fun findPlaylistPin(key: String): PinEntity? {
        val dao = playlistDao ?: return pinDao.find(PinKind.PLAYLIST, key)
        val playlist = dao.all().findPlaylist(key)
        return if (playlist == null) pinDao.find(PinKind.PLAYLIST, key)
        else pins.first().firstOrNull { it.kind == PinKind.PLAYLIST && it.linksTo(playlist) }
            ?: pinDao.find(PinKind.PLAYLIST, key)?.takeIf { it.localPlaylistId == null }
    }

    private fun PinEntity.linksTo(playlist: PlaylistEntity): Boolean =
        localPlaylistId == playlist.localId || (localPlaylistId != null && key == playlist.pinKey)

    internal suspend fun resolveSong(
        pin: PinEntity,
        track: Track?,
        client: LibraryClient,
        checkedIds: Set<String> = emptySet(),
        foundIds: Set<String> = emptySet(),
    ): Boolean =
        if (track != null) applyResolution(pin, listOf(track.offlineTrack()), client)
        else resolveMissingSong(pin, client, checkedIds, foundIds)

    internal suspend fun missingMoveTagIds(): List<String> = trackDao.idsMissingMoveTags()

    internal suspend fun missingBrowseTagIds(): List<String> = trackDao.idsMissingBrowseTags()

    internal suspend fun saveTrackTags(tracks: List<Track>) = withStorageLock {
        storage.transaction {
            for (track in tracks) {
                trackDao.fillMoveTags(track.id, track.albumArtist, track.disc)
                trackDao.saveBrowseTags(track.id, track.primaryGenre, track.releaseYear)
            }
        }
    }

    private suspend fun resolveMissingSong(
        pin: PinEntity,
        client: LibraryClient,
        checkedIds: Set<String>,
        foundIds: Set<String>,
    ): Boolean {
        val old = pinChanges.withLock {
            if (pinDao.find(pin.kind, pin.key) != pin) return false
            trackDao.find(pin.key)
        }
        val candidates = if (old != null && old.title.isNotBlank()) {
            val query = listOf(old.title, old.artist).filter(String::isNotBlank).joinToString(" ")
            if (query.isBlank()) emptyList() else client.search(query).tracks
                .filter { it.id != pin.key }.distinctBy { it.id }.map(Track::offlineTrack)
        } else emptyList()

        val (replacement, competing) = pinChanges.withLock {
            if (pinDao.find(pin.kind, pin.key) != pin) return false
            val current = trackDao.find(pin.key)
            val matching = if (current == null) emptyList() else candidates.filter {
                current.sameSong(it) && pinDao.find(PinKind.SONG, it.id) == null
            }
            val replacement = matching.singleOrNull()
            val competing = if (replacement == null) emptyList() else pins.first()
                .filter { it.kind == PinKind.SONG && it.key != pin.key && it.key !in foundIds }
                .mapNotNull { trackDao.find(it.key) }
                .filter { it.sameSong(replacement) }.map { it.id }
            replacement to competing
        }
        val hasOtherSource = if (competing.any { it in checkedIds }) {
            true
        } else {
            val present = client.tracks(competing).mapTo(mutableSetOf()) { it.id }
            competing.any { it !in present }
        }
        client.status().requireSyncAvailable()
        return pinChanges.withLock {
            if (pinDao.find(pin.kind, pin.key) != pin) return@withLock false
            if (replacement == null || hasOtherSource || pinDao.find(PinKind.SONG, replacement.id) != null) {
                markMissing(pin)
            } else {
                saveResolution(pin, listOf(replacement), key = replacement.id)
            }
            true
        }
    }

    private suspend fun applyResolution(pin: PinEntity, tracks: List<TrackEntity>?, client: LibraryClient): Boolean {
        client.status().requireSyncAvailable()
        return pinChanges.withLock {
            // A pin may change while we fetch its tracks.
            if (pinDao.find(pin.kind, pin.key) != pin) return@withLock false
            if (tracks == null) markMissing(pin) else saveResolution(pin, tracks)
            true
        }
    }

    private suspend fun markMissing(pin: PinEntity): PinEntity {
        val missing = pin.copy(missingSince = pin.missingSince ?: pinWriteTime(pin))
        if (pinDao.find(pin.kind, pin.key) != missing) storage.transaction { pinDao.upsert(missing) }
        return missing
    }

    // Give each write a new timestamp even when two edits happen in the same millisecond.
    private fun pinWriteTime(pin: PinEntity): Long {
        lastPinWrite = maxOf(now(), lastPinWrite + 1, (pin.lastResolvedAt ?: Long.MIN_VALUE) + 1,
            (pin.missingSince ?: Long.MIN_VALUE) + 1)
        return lastPinWrite
    }

    suspend fun unpin(kind: PinKind, key: String) {
        pinChanges.withLock {
            val storedKey = if (kind == PinKind.PLAYLIST) findPlaylistPin(key)?.key ?: return else key
            withStorageLock { deletePin(kind, storedKey) }
        }
    }

    internal fun playlistHasDownload(playlist: PlaylistEntity): Flow<Boolean> =
        pins.map { pins -> pins.any { it.belongsToPlaylist(playlist) } }.distinctUntilChanged()

    internal suspend fun unpinDeletedPlaylist(playlist: PlaylistEntity, markDeleted: suspend () -> Unit) {
        pinChanges.withLock {
            val keys = pins.first().filter { it.belongsToPlaylist(playlist) }.map { it.key }
            withStorageLock { deletePins(PinKind.PLAYLIST, keys, markDeleted) }
        }
    }

    private fun PinEntity.belongsToPlaylist(playlist: PlaylistEntity): Boolean =
        kind == PinKind.PLAYLIST && (linksTo(playlist) || (localPlaylistId == null &&
            (key == playlist.pinKey || (playlist.serverId != null && !playlist.nameDirty && key == playlist.name))))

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

    /**
     * Removes the phone copies of songs deleted from the library: their song
     * pins, the album pin of a deleted album, and the songs in other downloads.
     * The rest of an album, artist or playlist download stays.
     */
    internal suspend fun forgetDeletedSongs(trackIds: Collection<String>, albumId: String? = null) {
        val ids = trackIds.distinct()
        if (ids.isEmpty() && albumId == null) return
        pinChanges.withLock {
            withStorageLock {
                withContext(NonCancellable) {
                    val (removed, hasPins) = storage.transaction {
                        ids.forEach { pinDao.delete(PinKind.SONG, it) }
                        if (albumId != null) pinDao.delete(PinKind.ALBUM, albumId)
                        ids.chunked(FORGET_BATCH_SIZE).forEach { pinDao.forgetTracks(it) }
                        removeUnused().files to pinDao.hasPins()
                    }
                    try {
                        deleteFiles(removed)
                    } finally {
                        if (!hasPins) scheduler.cancelAll()
                    }
                }
            }
        }
    }

    private suspend fun deletePin(kind: PinKind, key: String): Boolean = deletePins(kind, listOf(key))

    private suspend fun deletePins(
        kind: PinKind,
        keys: List<String>,
        beforeDelete: suspend () -> Unit = {},
    ): Boolean = withContext(NonCancellable) {
        val (removed, hasPins) = storage.transaction {
            beforeDelete()
            if (keys.sumOf { pinDao.delete(kind, it) } == 0) return@transaction null
            removeUnused().files to pinDao.hasPins()
        } ?: return@withContext false
        try {
            deleteFiles(removed)
        } finally {
            if (!hasPins) scheduler.cancelAll()
        }
        true
    }

    // A pass can queue a new ID before a later pin releases the downloaded file.
    internal suspend fun <T> withDownloadClaimsLock(block: suspend () -> T): T =
        downloadClaims.withLock { block() }

    internal suspend fun <T> withStorageLock(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        var notify = false
        suspend fun recover() = withContext(NonCancellable) {
            songFileMoves.recover({ trackDao.find(it) != null }) { moves ->
                try {
                    pendingQueueMoves.add(moves)
                    notify = true
                } catch (_: Exception) {
                    warnQueueRemap()
                }
            }
        }
        try {
            storageLock.withLock {
                recover()
                try {
                    block()
                } catch (error: Throwable) {
                    try {
                        recover()
                    } catch (recoveryError: Exception) {
                        error.addSuppressed(recoveryError)
                    }
                    throw error
                }.also {
                    // After a commit, recovery can retry from the journal without undoing the saved rows.
                    recover()
                }
            }
        } finally {
            if (notify) moveSignals.trySend(Unit)
        }
    }

    internal suspend fun watchQueueMoves() {
        moveSignals.receiveAsFlow().onStart { emit(Unit) }.collect { deliverPendingQueueMoves() }
    }

    internal suspend fun deliverPendingQueueMoves() = deliveringMoves.withLock {
        try {
            val moves = withStorageLock { pendingQueueMoves.snapshot() }
            if (moves.isNotEmpty()) {
                onTracksMoved(moves)
                withContext(Dispatchers.IO) { pendingQueueMoves.acknowledge(moves) }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            warnQueueRemap()
        }
    }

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

    private suspend fun saveResolution(
        pin: PinEntity,
        tracks: List<TrackEntity>,
        key: String = pin.key,
        playlistTags: Map<String, PlaylistTrackTags> = emptyMap(),
    ): PinEntity {
        val timestamp = pinWriteTime(pin)
        val resolved = pin.copy(key = key, lastResolvedAt = timestamp, missingSince = null)
        withStorageLock {
            withContext(NonCancellable) {
                val (removed, needsWorker) = storage.transaction {
                    writeResolution(pin, resolved, tracks, timestamp, playlistTags)
                }
                try {
                    deleteFiles(removed)
                } finally {
                    if (needsWorker) scheduler.enqueue()
                }
            }
        }
        return resolved
    }

    private suspend fun writeResolution(
        pin: PinEntity,
        resolved: PinEntity,
        tracks: List<TrackEntity>,
        timestamp: Long,
        playlistTags: Map<String, PlaylistTrackTags>,
    ): Pair<List<File>, Boolean> {
        val changedFormats = mutableSetOf<String>()
        val updatedTracks = tracks.map { incoming ->
            val stored = trackDao.find(incoming.id)
            val track = if (resolved.localPlaylistId != null) {
                val tags = playlistTags[incoming.id]
                if (tags == null) incoming.copy(genre = stored?.genre, year = stored?.year)
                else incoming.copy(size = tags.size, genre = tags.genre, year = tags.year)
            } else incoming
            if (stored?.extension != track.extension) {
                if (stored != null) changedFormats.add(track.id)
                track
            } else {
                track.copy(size = track.size ?: stored.size)
            }
        }
        if (pin.key != resolved.key) pinDao.delete(pin.kind, pin.key)
        pinDao.upsert(resolved)
        trackDao.upsert(updatedTracks)
        pinDao.clearTracks(resolved.kind, resolved.key)
        pinDao.insertTracks(tracks.mapIndexed { position, track ->
            PinTrackEntity(resolved.kind, resolved.key, track.id, position)
        })
        updatedTracks.forEach { queueSong(it, timestamp, it.id in changedFormats) }
        val albumIds = tracks.map { it.albumId }.filter { it.isNotEmpty() }.distinct()
        coverDao.insertMissing(albumIds.flatMap { albumId ->
            coverSizes.map { CoverEntity(albumId, it, DownloadState.QUEUED) }
        })
        albumIds.forEach { coverDao.retryFailed(it) }
        val removed = removeUnused()
        val needsWorker = !removed.movedSongs || downloadDao.nextQueued() != null || coverDao.nextQueued() != null
        return removed.files to needsWorker
    }

    private suspend fun resolveTracks(client: LibraryClient, kind: PinKind, key: String): List<TrackEntity>? {
        val tracks = when (kind) {
            PinKind.ALBUM -> sourceOrMissing { client.album(key) }?.trackList
            PinKind.ARTIST -> sourceOrMissing { client.artist(key) }?.albumList
                ?.flatMap { album -> sourceOrMissing { client.album(album.id) }?.trackList.orEmpty() }
            PinKind.PLAYLIST -> sourceOrMissing { client.playlist(key) }
                ?.takeUnless { it.tracks.isEmpty() && it.missing > 0 }?.tracks
            PinKind.SONG -> client.tracks(listOf(key)).filter { it.id == key }
        }
        return tracks?.distinctBy { it.id }?.map(Track::offlineTrack)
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

    private data class UnusedFiles(val files: List<File>, val movedSongs: Boolean)

    private suspend fun removeUnused(): UnusedFiles {
        val unused = trackDao.unused()
        val reused = reuseUnusedSongs(unused)
        val songs = unused.flatMap { track ->
            listOf(files.song(track.id, track.extension), files.partialSong(track.id, track.extension))
        }
        trackDao.deleteUnused()
        val covers = coverDao.unused().flatMap {
            val cover = files.cover(it.albumId, it.size)
            listOf(cover, cover.coverPartial())
        }
        coverDao.deleteUnused()
        val replacedPartials = reused.map { files.partialSong(it.id, it.extension) }
        return UnusedFiles(songs + covers + replacedPartials, reused.isNotEmpty())
    }

    private suspend fun reuseUnusedSongs(unused: List<TrackEntity>): List<TrackEntity> {
        val sources = unused.mapNotNull { track ->
            if (downloadDao.find(track.id)?.state != DownloadState.DONE) return@mapNotNull null
            val file = files.song(track.id, track.extension)
            if (!file.isRegularFile()) return@mapNotNull null
            track.copy(size = Files.size(file.toPath()))
        }
        if (sources.isEmpty()) return emptyList()

        val candidates = trackDao.awaitingDownload().filter { track ->
            Files.notExists(files.song(track.id, track.extension).toPath(), NOFOLLOW_LINKS)
        }
        val matches = matchSongMoves(sources, candidates)
        val timestamp = now()
        val transfers = matches.map { (old, new) ->
            val size = checkNotNull(old.size)
            SongFileMove(old.id, new.id, old.extension) to DownloadEntity(
                new.id, DownloadState.DONE, bytes = size, total = size, updatedAt = timestamp,
            )
        }
        songFileMoves.move(transfers.map { it.first })
        transfers.forEach { (_, download) -> downloadDao.upsert(download) }
        return matches.map { (_, track) -> track }
    }

    private fun deleteFiles(removed: List<File>) {
        removed.forEach { Files.deleteIfExists(it.toPath()) }
    }
}

private fun Track.offlineTrack(): TrackEntity {
    requireSafeFileId(id)
    if (albumId.isNotEmpty()) requireSafeFileId(albumId)
    return TrackEntity(
        id, title, artist, album, albumId, number, duration, songExtension(path), size = size,
        albumArtist = albumArtist, disc = disc, genre = primaryGenre, year = releaseYear,
    )
}

// The stored tag holds the first genre. The server can list a song under several.
internal val Track.primaryGenre: String
    get() = genres.firstOrNull { it.isNotBlank() }.orEmpty()

internal val Track.releaseYear: Int
    get() = year.coerceAtLeast(0)

internal suspend fun LibraryConnection.connectedClient(homeFirst: Boolean = false): LibraryClient =
    client(requireConnected(homeFirst).address)

internal suspend fun LibraryConnection.requireConnected(homeFirst: Boolean = false): LibraryConnection.Result.Connected =
    resolve(homeFirst).requireConnected()

internal fun LibraryConnection.Result.requireConnected(): LibraryConnection.Result.Connected =
    when (val result = this) {
        is LibraryConnection.Result.Connected -> result
        is LibraryConnection.Result.NeedsTrust -> throw LibraryError.TrustRequired()
        is LibraryConnection.Result.Failed -> {
            val errors = listOfNotNull(result.home, result.away)
            throw errors.firstOrNull { it is LibraryError.KeyChanged }
                ?: errors.firstOrNull { it !is LibraryError.Unreachable }
                ?: LibraryError.Unreachable()
        }
    }

private suspend fun LibraryClient.checkPinStatus(wasPinned: Boolean) {
    try {
        status().requireSyncAvailable()
    } catch (error: SyncPaused) {
        if (!wasPinned && error.result == SyncResult.LIBRARY_EMPTY) throw LibraryError.Server(404)
        throw error
    }
}

private suspend fun <T> sourceOrMissing(fetch: suspend () -> T): T? = try {
    fetch()
} catch (error: LibraryError.Server) {
    if (error.code != 404) throw error
    null
}

private fun List<PlaylistEntity>.findPlaylist(key: String): PlaylistEntity? =
    firstOrNull { it.localId == key || it.serverId == key }
        ?: firstOrNull { it.serverId != null && it.name == key && !it.deleted && !it.nameDirty }

private fun List<PlaylistEntryEntity>.availableTracks(): List<TrackEntity> =
    filterNot { it.unavailable }.distinctBy { it.trackId }.map(PlaylistEntryEntity::downloadTrack)

// SQLite allows 999 bound values in one statement on older Android versions.
private const val FORGET_BATCH_SIZE = 500
