package com.nickbevers.iglomusic.offline.sync

import com.nickbevers.iglomusic.library.FakeLibrary
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.model.Status
import com.nickbevers.iglomusic.offline.FakeOfflineStorage
import com.nickbevers.iglomusic.offline.OfflineFileStore
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.offline.download.DownloadEngine
import com.nickbevers.iglomusic.offline.download.DownloadScheduler
import com.nickbevers.iglomusic.secure.FakeTokenStore
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONArray
import org.json.JSONObject

internal class PinSyncFixture(private val root: File) : AutoCloseable {
    val storage = FakeOfflineStorage()
    val requests = CopyOnWriteArrayList<String>()
    val responses = ConcurrentHashMap<String, Pair<Int, String>>()
    @Volatile var beforeReply: (String) -> Unit = {}
    var time = 100L
    val files = OfflineFileStore(root)
    private val library = FakeLibrary { request ->
        val path = request.requestURI.toString()
        requests.add(path)
        beforeReply(path)
        val (code, body) = responses[path] ?: (404 to """{"error":"Missing"}""")
        request.reply(code, body)
    }
    private val client = LibraryClient(library.address, FakeTokenStore())
    var enqueued = 0
    val moved = mutableMapOf<String, String>()
    private val scheduler = object : DownloadScheduler {
        override suspend fun enqueue() { enqueued++ }
        override suspend fun cancelAll() = Unit
    }
    var moveWarnings = 0
    var onTracksMoved: suspend (Map<String, String>) -> Unit = { moved.putAll(it) }
    val repository = newRepository()

    fun newRepository() = OfflineRepository(
        storage, files, { client }, scheduler,
        onTracksMoved = { onTracksMoved(it) },
        warnQueueRemap = { moveWarnings++ },
        now = { time },
    )
    val store = MemorySyncStore()
    val sync = newSync()

    init { scanned("initial") }

    fun search(query: String, vararg tracks: JSONObject) {
        val body = JSONObject().put("artists", JSONArray()).put("albums", JSONArray())
            .put("tracks", JSONArray(tracks.toList()))
        respond("/api/search?q=${query.replace(" ", "%20")}", body.toString())
    }

    fun newSync(connect: suspend () -> Pair<LibraryClient, Status> = { client to client.status() }) =
        PinSync(repository, connect, store) { time }

    fun downloadEngine(source: LibraryClient = client, onConnect: () -> Unit = {}) =
        DownloadEngine(storage, files, repository, {
            onConnect()
            source
        }) { time }

    suspend fun runSync() {
        sync.run()
        repository.deliverPendingQueueMoves()
    }

    fun respond(path: String, body: String, code: Int = 200) { responses[path] = code to body }

    fun scanned(scan: String) = respond("/api/status", status(scan))

    fun status(scan: String, scanning: Boolean = false, error: String? = null, tracks: Int = 10): String =
        JSONObject().put("scanned", scan).put("scanning", scanning).put("error", error)
            .put("tracks", tracks).put("albums", 2).put("artists", 1).put("genres", 0).toString()

    fun album(id: String, vararg songs: String) =
        albumTracks(id, *songs.map { track(it, id) }.toTypedArray())

    fun albumTracks(id: String, vararg tracks: JSONObject) = respond(
        "/api/albums/$id",
        albumData(id, tracks.size).put("trackList", JSONArray(tracks.toList())).toString(),
    )

    fun artist(vararg albums: String) = respond(
        "/api/artists/artist",
        JSONObject().put("id", "artist").put("name", "Artist").put("albums", albums.size)
            .put("tracks", albums.size).put("albumList", JSONArray(albums.map { albumData(it, 1) }))
            .toString(),
    )

    fun playlist(vararg ids: String, missing: Int = 0) = respond(
        "/api/playlists/mix",
        JSONObject().put("name", "mix").put("count", ids.size).put("missing", missing)
            .put("tracks", JSONArray(ids.map { track(it) })).toString(),
    )

    fun songs(vararg ids: String) =
        respond("/api/tracks?ids=${ids.joinToString(",")}", JSONArray(ids.map { track(it) }).toString())

    suspend fun pin(kind: PinKind, key: String) {
        repository.pin(kind, key, key)
        time++
    }

    suspend fun saved(kind: PinKind, key: String): PinEntity? = storage.pins().find(kind, key)

    suspend fun tracks(kind: PinKind, key: String) = storage.pins().tracks(kind, key).map { it.id }

    suspend fun download(id: String): File {
        val row = storage.downloadRows.getValue(id)
        storage.downloads().update(row.copy(state = DownloadState.DONE))
        return files.song(id, "flac").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1))
        }
    }

    private fun albumData(id: String, tracks: Int) = JSONObject()
        .put("id", id).put("name", id).put("artist", "Artist").put("artistId", "artist")
        .put("tracks", tracks).put("duration", 12.5 * tracks)

    fun track(id: String, album: String = "a", title: String = id, duration: Double = 12.5) = JSONObject()
        .put("id", id).put("path", "$id.flac").put("title", title).put("albumId", album)
        .put("album", album).put("artist", "Artist").put("albumArtist", "Artist").put("artistId", "artist")
        .put("number", 3).put("disc", 2).put("duration", duration)
        .put("genres", JSONArray(listOf("Rock", "Pop"))).put("year", 2005)

    override fun close() = library.close()
}

internal class MemorySyncStore : SyncStore {
    var record = SyncRecord()
    override fun read() = record
    override fun write(record: SyncRecord) { this.record = record }
}
