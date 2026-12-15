package com.nickbevers.iglomusic.offline.playlists

import com.nickbevers.iglomusic.library.FakeLibrary
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.library.STATUS_JSON
import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.offline.FakeOfflineStorage
import com.nickbevers.iglomusic.offline.OfflineFileStore
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.offline.db.PlaylistDao
import com.nickbevers.iglomusic.offline.db.PlaylistEntryTrack
import com.nickbevers.iglomusic.offline.db.PlaylistEntity
import com.nickbevers.iglomusic.offline.db.PlaylistEntryEntity
import com.nickbevers.iglomusic.offline.db.PlaylistRemoteEntity
import com.nickbevers.iglomusic.offline.db.PlaylistPreview
import com.nickbevers.iglomusic.offline.db.PlaylistSummary
import com.nickbevers.iglomusic.offline.db.StoredPlaylist
import com.nickbevers.iglomusic.offline.download.DownloadScheduler
import com.nickbevers.iglomusic.offline.sync.MemorySyncStore
import com.nickbevers.iglomusic.offline.sync.PinSync
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

internal class PlaylistFixture(root: File) : AutoCloseable {
    data class Request(
        val method: String,
        val path: String,
        val match: String?,
        val requestFlag: String?,
        val body: String,
    )

    val requests = CopyOnWriteArrayList<Request>()
    val writes: List<Request> get() = requests.filter { it.method != "GET" }
    @Volatile var beforeReply: (Request) -> Unit = {}
    private val responses = ConcurrentHashMap<Pair<String, String>, Pair<Int, String>>()
    private val library = FakeLibrary { exchange ->
        val method = exchange.method
        val path = exchange.requestURI.rawPath.removePrefix("/api/")
        val request = Request(method, path, exchange.header("If-Match"), exchange.header("X-Iglo-Request"), exchange.readBody())
        requests.add(request)
        beforeReply(request)
        val (code, body) = responses[method to path] ?: (404 to """{"error":"Missing"}""")
        exchange.reply(code, body)
    }

    val client = LibraryClient(library.address, { null })
    val dao = FakePlaylistDao()
    val storage = FakeOfflineStorage()
    var online = true
    var syncRequests = 0
    var scheduledDownloads = 0
    var clock = 0L
    val files = OfflineFileStore(root)
    val downloads = OfflineRepository(
        storage, files, { if (online) client else throw LibraryError.Unreachable() },
        object : DownloadScheduler {
            override suspend fun enqueue() { scheduledDownloads++ }
            override suspend fun cancelAll() = Unit
        },
        now = { ++clock }, playlistDao = dao, loadPlaylistForPin = { repository.loadForPin(it) },
    )
    val repository: PlaylistRepository = PlaylistRepository(
        storage, dao, downloads, ::connect, requestSync = { syncRequests++ }, now = { ++clock },
    )
    val syncStore = MemorySyncStore()
    val sync = PinSync(downloads, ::connect, syncStore, repository)

    init {
        reply("GET", "status", STATUS_JSON)
        inventory()
    }

    private suspend fun connect() =
        if (online) client to client.status() else throw LibraryError.Unreachable()

    fun reply(method: String, path: String, body: String = "", code: Int = 200) {
        responses[method to path] = code to body
    }

    fun inventory(vararg summaries: JSONObject) = reply("GET", "playlists", JSONArray(summaries.toList()).toString())

    fun detail(value: JSONObject) = reply("GET", "playlists/${value.getString("name")}", value.toString())

    suspend fun seeded(detail: JSONObject = playlist("v1", "first")): String {
        inventory(detail)
        detail(detail)
        sync.run()
        return dao.all().single().localId.also { requests.clear() }
    }

    suspend fun row(id: String) = requireNotNull(dao.find(id))

    override fun close() = library.close()
}

internal fun playlist(
    version: String,
    vararg songs: String,
    name: String = "mix",
    id: String = "server-id",
    unavailableAt: Int? = null,
): JSONObject = JSONObject()
    .put("id", id).put("name", name).put("version", version)
    .put("count", songs.size).put("tracks", JSONArray(songs.map(::trackJson)))
    .apply {
        if (unavailableAt != null) {
            put("missing", 1)
            put("unavailable", JSONArray().put(JSONObject()
                .put("id", "missing").put("position", unavailableAt)
                .put("title", "Missing song").put("artist", "Artist").put("duration", 34.0)))
        }
    }

internal fun track(id: String) = Track.fromJson(trackJson(id))

private fun trackJson(id: String) = JSONObject()
    .put("id", id).put("path", "$id.flac").put("title", id).put("artist", "Artist")
    .put("albumArtist", "Artist").put("album", "Album").put("albumId", "album")
    .put("artistId", "artist").put("duration", 12.5).put("disc", 1)

internal class FakePlaylistDao : PlaylistDao {
    private val rows = linkedMapOf<String, PlaylistEntity>()
    private val tracks = mutableListOf<PlaylistEntryEntity>()
    private val remotes = mutableMapOf<String, PlaylistRemoteEntity>()
    private val changes = MutableStateFlow(0)

    override fun observeAll() = changes.map { all().sortedBy { it.name.lowercase() } }
    override fun observeSummaries() = observeAll().map { playlists ->
        playlists.filter { !it.deleted || it.conflict != null }.map { playlist ->
            PlaylistSummary(playlist, entries(playlist.localId).count { !it.unavailable })
        }
    }

    override fun observePreviews() = observeAll().map { playlists ->
        playlists.filterNot { it.deleted }.map { playlist ->
            val available = entries(playlist.localId).filterNot { it.unavailable }
            PlaylistPreview(
                playlist.localId, playlist.serverId, playlist.name, playlist.updatedAt,
                available.firstOrNull()?.albumId, null, available.joinToString(",") { it.trackId },
            )
        }
    }

    override fun observeEntryTracks() = changes.map {
        tracks.filterNot { it.remote }.map { PlaylistEntryTrack(it.localId, it.trackId, it.unavailable) }
    }
    override fun observe(id: String) = changes.map { find(id) }
    override suspend fun all() = rows.values.toList()
    override suspend fun localIdForServer(id: String) = rows.values.firstOrNull { it.serverId == id }?.localId
    override suspend fun find(id: String) =
        rows[id]?.let { StoredPlaylist(it, tracks.filter { row -> row.localId == id }, remotes[id]) }
    override suspend fun entries(id: String) = find(id)?.entries.orEmpty()

    override suspend fun upsert(playlist: PlaylistEntity) {
        check(playlist.serverId == null || rows.values.none {
            it.serverId == playlist.serverId && it.localId != playlist.localId
        })
        rows[playlist.localId] = playlist
        changes.value++
    }

    override suspend fun upsertRemote(remote: PlaylistRemoteEntity) {
        remotes[remote.localId] = remote
        changes.value++
    }

    override suspend fun clearRemote(id: String) {
        remotes.remove(id)
        changes.value++
    }

    override suspend fun clearEntries(id: String, remote: Boolean) {
        tracks.removeAll { it.localId == id && it.remote == remote }
        changes.value++
    }

    override suspend fun insertEntries(entries: List<PlaylistEntryEntity>) {
        tracks.addAll(entries)
        changes.value++
    }

    override suspend fun delete(id: String) {
        rows.remove(id)
        clearEntries(id, false)
        clearEntries(id, true)
        clearRemote(id)
    }
}
