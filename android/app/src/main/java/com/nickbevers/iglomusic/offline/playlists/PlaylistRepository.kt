package com.nickbevers.iglomusic.offline.playlists

import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.library.PlaylistWriteResult
import com.nickbevers.iglomusic.library.model.Playlist
import com.nickbevers.iglomusic.library.model.Status
import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.offline.db.OfflineStorage
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.offline.db.PlaylistConflict
import com.nickbevers.iglomusic.offline.db.PlaylistConflict.BOTH_CHANGED
import com.nickbevers.iglomusic.offline.db.PlaylistConflict.CANNOT_SAVE
import com.nickbevers.iglomusic.offline.db.PlaylistConflict.DELETED_ON_PHONE
import com.nickbevers.iglomusic.offline.db.PlaylistConflict.DELETED_ON_SHARE
import com.nickbevers.iglomusic.offline.db.PlaylistConflict.NAME_TAKEN
import com.nickbevers.iglomusic.offline.db.PlaylistDao
import com.nickbevers.iglomusic.offline.db.PlaylistEntity
import com.nickbevers.iglomusic.offline.db.PlaylistEntryEntity
import com.nickbevers.iglomusic.offline.db.PlaylistRemoteEntity
import com.nickbevers.iglomusic.offline.db.StoredPlaylist
import com.nickbevers.iglomusic.offline.sync.requireSyncAvailable
import com.nickbevers.iglomusic.playback.PlaybackTrack
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class SyncedPlaylists(
    val idsByName: Map<String, String>,
    val tagsByTrack: Map<String, PlaylistTrackTags>,
)

internal class PlaylistRepository(
    private val storage: OfflineStorage,
    private val dao: PlaylistDao,
    private val downloads: OfflineRepository,
    private val connect: suspend () -> Pair<LibraryClient, Status>,
    private val requestSync: suspend () -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val networkWrites = Mutex()
    private val changes = Mutex()

    val playlists = dao.observeAll().map { rows ->
        rows.filter { !it.deleted || it.conflict != null }
    }.distinctUntilChanged()

    val summaries = dao.observeSummaries().distinctUntilChanged()
    val previews = dao.observePreviews().distinctUntilChanged()

    fun observe(id: String) = dao.observe(id).distinctUntilChanged()

    fun hasDownload(playlist: PlaylistEntity) = downloads.playlistHasDownload(playlist)

    suspend fun pin(id: String) = changes.withLock {
        val playlist = requireNotNull(dao.find(id)?.playlist)
        downloads.pin(PinKind.PLAYLIST, playlist.localId, playlist.name)
    }

    suspend fun loadForPin(name: String): String = networkWrites.withLock {
        val (client, status) = connect()
        status.requireSyncAvailable()
        val detail = client.playlist(name)
        val serverId = detail.requiredId()
        changes.withLock cacheLock@{
            val existing = dao.localIdForServer(serverId)
            if (existing != null) return@cacheLock existing

            val local = newPlaylist(detail.name).copy(serverId = serverId)
            replace(local, detail)
            local.localId
        }
    }

    suspend fun create(name: String, track: PlaybackTrack? = null): String {
        checkName(name)
        val playlist = newPlaylist(name).copy(dirty = true)
        changes.withLock {
            checkFreeName(name)
            val entries = track?.let { listOf(it.playlistEntry(playlist.localId, storage.tracks().find(it.id))) }
            saveEdit(playlist, entries)
        }
        return playlist.localId
    }

    suspend fun rename(id: String, name: String) {
        checkName(name)
        edit(id) { current ->
            val playlist = current.playlist
            checkFreeName(name, id)
            if (playlist.name != name) saveEdit(playlist.copy(name = name, nameDirty = true))
        }
    }

    suspend fun addTracks(id: String, tracks: List<Track>) = editEntries(id) { entries ->
        checkCapacity(entries.size, tracks.size)
        entries.addAll(tracks.map { it.playlistEntry(id, position = 0) })
    }

    suspend fun addTrack(id: String, track: PlaybackTrack) = editEntries(id) { entries ->
        checkCapacity(entries.size, 1)
        entries.add(track.playlistEntry(id, storage.tracks().find(track.id)))
    }

    suspend fun removeAt(id: String, position: Int, expected: List<PlaylistEntryEntity>? = null) =
        editEntries(id, expected) { entries ->
            entries.removeAt(position)
        }

    suspend fun move(id: String, from: Int, to: Int, expected: List<PlaylistEntryEntity>? = null) =
        editEntries(id, expected) { entries ->
            require(from in entries.indices && to in entries.indices)
            entries.add(to, entries.removeAt(from))
        }

    suspend fun delete(id: String) = edit(id) { saveEdit(it.playlist.copy(deleted = true)) }

    private suspend fun edit(id: String, action: suspend (StoredPlaylist) -> Unit) = changes.withLock {
        val current = requireNotNull(dao.find(id))
        check(current.playlist.conflict == null && !current.playlist.deleted)
        action(current)
    }

    private suspend fun editEntries(
        id: String,
        expected: List<PlaylistEntryEntity>? = null,
        action: suspend (MutableList<PlaylistEntryEntity>) -> Unit,
    ) = edit(id) { current ->
        val original = current.entries
        check(expected == null || original == expected)
        val entries = original.toMutableList()
        action(entries)
        val ordered = entries.mapIndexed { position, entry -> entry.copy(position = position) }
        if (ordered != original) saveEdit(current.playlist, ordered)
    }

    private suspend fun saveEdit(playlist: PlaylistEntity, entries: List<PlaylistEntryEntity>? = null) =
        withContext(NonCancellable) {
            val edited = playlist.copy(dirty = true, updatedAt = maxOf(now(), playlist.updatedAt + 1))
            if (!edited.deleted) save(edited, entries)
            try {
                if (edited.deleted) downloads.unpinDeletedPlaylist(edited) { dao.upsert(edited) }
                else downloads.refreshPlaylistPins(edited.localId)
            } finally {
                requestSync()
            }
        }

    suspend fun keepPhone(id: String) = resolve(id) { client, local ->
        val playlist = local.playlist
        when (playlist.conflict) {
            BOTH_CHANGED, CANNOT_SAVE -> {
                val remote = resolutionCopy(client, local)
                send(client, local, remote.name, remote.version)
            }
            DELETED_ON_SHARE -> createOnShare(client, local)
            DELETED_ON_PHONE -> {
                val remote = requireNotNull(local.remote)
                deleteOnShare(client, local, remote.name, remote.version)
            }
            else -> error("This conflict needs another name.")
        }
    }

    suspend fun keepShare(id: String) = resolve(id) { client, local ->
        val fetched = if (local.playlist.conflict == CANNOT_SAVE && local.remote == null) {
            fetchById(client, local.playlist.serverId)
        } else null
        ifCurrent(local) {
            when (local.playlist.conflict) {
                DELETED_ON_SHARE -> dao.delete(id)
                BOTH_CHANGED, DELETED_ON_PHONE, CANNOT_SAVE -> {
                    // Keeping the share's copy after a phone deletion restores the playlist without a pin.
                    if (fetched != null) replace(local.playlist, fetched, local.entries)
                    else {
                        val remote = requireNotNull(local.remote)
                        save(
                            local.playlist.clean(remote.name, remote.version),
                            local.remoteEntries.map { it.copy(remote = false) }.keepEntryIds(local.entries),
                            clearRemote = true,
                        )
                    }
                }
                else -> error("This conflict needs another name.")
            }
        }
    }

    suspend fun resolveNameTaken(id: String, name: String) {
        checkName(name)
        resolve(id) { client, local ->
            val playlist = local.playlist
            check(playlist.conflict == NAME_TAKEN)
            changes.withLock { checkFreeName(name, id) }
            val renamed = playlist.copy(name = name, nameDirty = true)
            if (playlist.serverId == null) createOnShare(client, local, renamed)
            else {
                val inventory = client.playlists()
                val server = inventory.firstOrNull { it.id == playlist.serverId }
                if (server == null) {
                    if (inventory.isEmpty()) throw LibraryError.Unreachable()
                    ifCurrent(local) { conflict(renamed, DELETED_ON_SHARE) }
                } else reconcile(client, local, server, guardMissing = false, desired = renamed)
            }
        }
    }

    private suspend fun resolutionCopy(client: LibraryClient, local: StoredPlaylist): PlaylistRemoteEntity {
        local.remote?.let { return it }
        val detail = fetchById(client, local.playlist.serverId)
        return PlaylistRemoteEntity(local.playlist.localId, detail.name, detail.requiredVersion())
    }

    private suspend fun fetchById(client: LibraryClient, id: String?): Playlist {
        val summary = client.playlists().firstOrNull { it.id == id } ?: throw LibraryError.Server(404)
        return fetch(client, summary)
    }

    private suspend fun resolve(id: String, action: suspend (LibraryClient, StoredPlaylist) -> Unit) =
        networkWrites.withLock {
            val (client, _) = connect()
            client.status().requireSyncAvailable()
            val local = requireNotNull(dao.find(id))
            check(local.playlist.conflict != null)
            try {
                action(client, local)
            } finally {
                if (dao.find(id) != local) downloads.refreshPlaylistPins(id)
            }
        }

    suspend fun sync(
        client: LibraryClient,
        scanChanged: Boolean,
        attempt: suspend (suspend () -> Unit) -> Unit,
    ): SyncedPlaylists = networkWrites.withLock {
        val tags = mutableMapOf<String, PlaylistTrackTags>()
        val rememberTags: (Playlist) -> Unit = { playlist ->
            for (track in playlist.tracks) {
                val previous = tags[track.id]
                tags[track.id] = PlaylistTrackTags(track, previous?.size)
            }
        }
        val inventory = client.playlists()
        val server = inventory.mapNotNull { summary -> summary.id?.let { it to summary } }.toMap()
        val incomplete = server.size != inventory.size
        if (incomplete) attempt { throw LibraryError.NotALibrary() }
        val locals = dao.all()
        val knownIds = locals.mapNotNullTo(mutableSetOf()) { it.serverId }
        val guardMissing = incomplete || (server.isEmpty() && knownIds.isNotEmpty())

        val adopted = mutableMapOf<String, Playlist>()
        for ((serverId, summary) in server) {
            if (serverId in knownIds) continue
            attempt {
                val detail = fetch(client, summary)
                changes.withLock {
                    val pending = if (detail.tracks.isEmpty() && detail.unavailable.isEmpty() && detail.missing == 0 &&
                        inventory.count { it.name.equals(detail.name, ignoreCase = true) } == 1
                    ) {
                        dao.all().singleOrNull {
                            it.serverId == null && !it.deleted && it.conflict == null &&
                                it.name.equals(detail.name, ignoreCase = true)
                        }
                    } else null
                    if (pending != null) {
                        save(pending.copy(
                            serverId = serverId, name = detail.name, baseVersion = detail.requiredVersion(),
                            dirty = true, nameDirty = false,
                        ))
                        adopted[pending.localId] = detail
                    } else {
                        val local = newPlaylist(detail.name).copy(serverId = serverId)
                        replace(local, detail)
                    }
                }
                rememberTags(detail)
            }
        }
        for (id in (locals.map { it.localId } + adopted.keys).distinct()) {
            attempt {
                val local = dao.find(id)
                if (local != null && local.playlist.conflict == null) {
                    val summary = adopted[id] ?: server[local.playlist.serverId]
                    reconcile(client, local, summary, guardMissing, scanChanged, onDetails = rememberTags)
                }
            }
        }
        SyncedPlaylists(server.values.associate { it.name to it.requiredId() }, tags)
    }

    private suspend fun reconcile(
        client: LibraryClient,
        local: StoredPlaylist,
        server: Playlist?,
        guardMissing: Boolean,
        scanChanged: Boolean = false,
        desired: PlaylistEntity = local.playlist,
        onDetails: (Playlist) -> Unit = {},
    ) {
        val playlist = desired
        when {
            playlist.serverId == null -> {
                if (!playlist.deleted) createOnShare(client, local, playlist, onDetails)
                else if (!guardMissing) ifCurrent(local) { dao.delete(playlist.localId) }
            }
            server == null -> if (!guardMissing) ifCurrent(local) { missing(playlist) }
            server.requiredVersion() != playlist.baseVersion -> {
                val detail = fetch(client, server).also(onDetails)
                ifCurrent(local) {
                    val entries = detail.entries(playlist.localId)
                    when {
                        playlist.deleted -> conflict(playlist, DELETED_ON_PHONE, detail)
                        (playlist.dirty || playlist.nameDirty) && !matches(playlist, local.entries, detail, entries) ->
                            conflict(playlist, BOTH_CHANGED, detail)
                        else -> replace(playlist, detail, local.entries)
                    }
                }
            }
            playlist.deleted -> deleteOnShare(client, local, server.name, server.requiredVersion())
            playlist.dirty || playlist.nameDirty -> send(client, local, server.name, server.requiredVersion(), playlist, onDetails)
            scanChanged -> {
                val detail = fetch(client, server).also(onDetails)
                ifCurrent(local) { replace(playlist, detail, local.entries) }
            }
            playlist.name != server.name -> ifCurrent(local) { save(playlist.clean(server.name, server.requiredVersion())) }
        }
    }

    private suspend fun fetch(client: LibraryClient, server: Playlist): Playlist =
        client.playlist(server.name).requireIdentity(server.requiredId())

    private fun matches(
        playlist: PlaylistEntity,
        entries: List<PlaylistEntryEntity>,
        remote: Playlist,
        remoteEntries: List<PlaylistEntryEntity>,
    ): Boolean = playlist.name == remote.name && entries.map { it.trackId } == remoteEntries.map { it.trackId }

    // Only the database check and commit hold the edit lock.
    private suspend fun ifCurrent(local: StoredPlaylist, action: suspend () -> Unit) =
        changes.withLock {
            if (dao.find(local.playlist.localId)?.playlist == local.playlist) action()
        }

    private suspend fun send(
        client: LibraryClient,
        local: StoredPlaylist,
        serverName: String,
        version: String,
        desired: PlaylistEntity = local.playlist,
        onDetails: (Playlist) -> Unit = {},
    ) {
        var snapshot = local
        var playlist = desired
        var name = serverName
        var base = version
        if (playlist.nameDirty && playlist.name != serverName) {
            val renamed = accept(local, playlist.copy(baseVersion = base), client.renamePlaylist(name, base, playlist.name))
                ?: return
            renamed.requireIdentity(playlist.serverId)
            name = renamed.name
            base = renamed.requiredVersion()
            snapshot = checkpoint(local, playlist, renamed) ?: return
            playlist = snapshot.playlist
        }

        val result = try {
            client.putPlaylist(name, base, snapshot.entries.map { it.trackId })
        } catch (error: LibraryError.Server) {
            if (error.code != 400) throw error
            val remote = try {
                client.playlist(name).requireIdentity(playlist.serverId)
            } catch (_: LibraryError) {
                null
            }
            ifCurrent(snapshot) { conflict(playlist, CANNOT_SAVE, remote) }
            return
        }
        val matchingCopy = (result as? PlaylistWriteResult.Changed)?.current?.let { remote ->
            remote.takeIf {
                matches(playlist.copy(name = name), snapshot.entries, remote, remote.entries(playlist.localId))
            }
        }
        val saved = matchingCopy ?: accept(snapshot, playlist, result) ?: return
        saved.requireIdentity(playlist.serverId)
        onDetails(saved)
        changes.withLock {
            val current = dao.find(playlist.localId) ?: return@withLock
            if (current.playlist == snapshot.playlist) replace(playlist, saved, snapshot.entries)
            else save(current.playlist.copy(
                baseVersion = saved.requiredVersion(),
                dirty = true,
                nameDirty = current.playlist.name != saved.name,
            ))
        }
    }

    private suspend fun createOnShare(
        client: LibraryClient,
        local: StoredPlaylist,
        desired: PlaylistEntity = local.playlist,
        onDetails: (Playlist) -> Unit = {},
    ) {
        val created = when (val result = client.createPlaylist(desired.name)) {
            is PlaylistWriteResult.Saved -> result.value
            PlaylistWriteResult.NameTaken -> {
                ifCurrent(local) { conflict(desired.copy(serverId = null, baseVersion = null), NAME_TAKEN) }
                return
            }
            PlaylistWriteResult.Missing -> throw LibraryError.Server(404)
            is PlaylistWriteResult.Changed -> throw LibraryError.NotALibrary()
        }
        val attached = checkpoint(local, desired, created) ?: return
        send(client, attached, created.name, created.requiredVersion(), onDetails = onDetails)
    }

    // Keep the accepted server version even if another local edit arrived during the request.
    private suspend fun checkpoint(
        before: StoredPlaylist,
        desired: PlaylistEntity,
        server: Playlist,
    ): StoredPlaylist? = changes.withLock {
        val current = dao.find(before.playlist.localId) ?: return@withLock null
        val unchanged = current.playlist == before.playlist
        val header = if (unchanged) desired.copy(name = server.name) else current.playlist
        val saved = header.copy(
            serverId = server.requiredId(), baseVersion = server.requiredVersion(), dirty = true,
            nameDirty = header.name != server.name, conflict = null,
        )
        save(saved, clearRemote = true)
        if (unchanged) current.copy(playlist = saved, remote = null) else null
    }

    private suspend fun deleteOnShare(client: LibraryClient, local: StoredPlaylist, name: String, version: String) {
        when (val result = client.deletePlaylist(name, version)) {
            is PlaylistWriteResult.Saved, PlaylistWriteResult.Missing ->
                ifCurrent(local) { withContext(NonCancellable) { dao.delete(local.playlist.localId) } }
            is PlaylistWriteResult.Changed -> ifCurrent(local) { conflict(local.playlist, DELETED_ON_PHONE, result.current) }
            PlaylistWriteResult.NameTaken -> throw LibraryError.Server(409)
        }
    }

    private suspend fun accept(
        before: StoredPlaylist,
        desired: PlaylistEntity,
        result: PlaylistWriteResult<Playlist>,
    ): Playlist? = when (result) {
        is PlaylistWriteResult.Saved -> result.value
        is PlaylistWriteResult.Changed -> {
            ifCurrent(before) { conflict(desired, BOTH_CHANGED, result.current) }
            null
        }
        PlaylistWriteResult.NameTaken -> {
            ifCurrent(before) { conflict(desired, NAME_TAKEN) }
            null
        }
        // The name can change between inventory and write. Check the ID in the next pass.
        PlaylistWriteResult.Missing -> throw LibraryError.Server(404)
    }

    private suspend fun checkFreeName(name: String, except: String? = null) {
        if (dao.all().any { !it.deleted && it.localId != except && it.name.equals(name, ignoreCase = true) }) {
            throw PlaylistNameExists()
        }
    }

    private suspend fun missing(playlist: PlaylistEntity) {
        if (playlist.deleted || (!playlist.dirty && !playlist.nameDirty)) dao.delete(playlist.localId)
        else conflict(playlist, DELETED_ON_SHARE)
    }

    private suspend fun conflict(playlist: PlaylistEntity, reason: PlaylistConflict, remote: Playlist? = null) =
        withContext(NonCancellable) {
            remote?.requireIdentity(playlist.serverId)
            val entries = remote?.entries(playlist.localId, remote = true).orEmpty()
            storage.transaction {
                dao.upsert(playlist.copy(conflict = reason, updatedAt = now()))
                dao.clearEntries(playlist.localId, remote = true)
                dao.clearRemote(playlist.localId)
                if (remote != null) {
                    dao.upsertRemote(PlaylistRemoteEntity(playlist.localId, remote.name, remote.requiredVersion()))
                    dao.insertEntries(entries)
                }
            }
        }

    private suspend fun replace(
        playlist: PlaylistEntity,
        remote: Playlist,
        previous: List<PlaylistEntryEntity> = emptyList(),
    ) = save(
        playlist.clean(remote.name, remote.requiredVersion()),
        remote.entries(playlist.localId).keepEntryIds(previous),
        clearRemote = true,
    )

    private suspend fun save(
        playlist: PlaylistEntity,
        entries: List<PlaylistEntryEntity>? = null,
        clearRemote: Boolean = false,
    ) = withContext(NonCancellable) {
        storage.transaction {
            dao.upsert(playlist)
            if (entries != null) {
                dao.clearEntries(playlist.localId, remote = false)
                dao.insertEntries(entries)
            }
            if (clearRemote) {
                dao.clearRemote(playlist.localId)
                dao.clearEntries(playlist.localId, remote = true)
            }
        }
    }

    private fun newPlaylist(name: String) = PlaylistEntity(
        UUID.randomUUID().toString(), null, name, null,
        dirty = false, nameDirty = false, deleted = false, conflict = null, updatedAt = now(),
    )

    private fun PlaylistEntity.clean(name: String, version: String) = copy(
        name = name, baseVersion = version,
        dirty = false, nameDirty = false, deleted = false, conflict = null, updatedAt = now(),
    )
}

private fun Playlist.requiredId(): String = id ?: throw LibraryError.NotALibrary()
private fun Playlist.requiredVersion(): String = version ?: throw LibraryError.NotALibrary()

private fun Playlist.requireIdentity(expectedId: String?): Playlist {
    if (requiredId() != expectedId) throw LibraryError.NotALibrary()
    return this
}

internal enum class PlaylistNameError { LENGTH, OUTER_SPACE, LEADING_DOT, SLASH, CONTROL }

internal fun playlistNameError(name: String): PlaylistNameError? = when {
    name.isEmpty() || name.codePointCount(0, name.length) > 100 -> PlaylistNameError.LENGTH
    name.any { it.isISOControl() } -> PlaylistNameError.CONTROL
    name != name.trim() -> PlaylistNameError.OUTER_SPACE
    name.startsWith('.') -> PlaylistNameError.LEADING_DOT
    name.any { it == '/' || it == '\\' } -> PlaylistNameError.SLASH
    else -> null
}

private fun checkName(name: String) {
    require(playlistNameError(name) == null) { "Invalid playlist name." }
}

internal class PlaylistNameExists : Exception()
internal class PlaylistTrackLimit : Exception()

private fun checkCapacity(size: Int, added: Int) {
    if (added > 0 && added > 10_000 - size) throw PlaylistTrackLimit()
}
