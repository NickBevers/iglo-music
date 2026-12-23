package com.nickbevers.iglomusic.library

import android.net.Network
import com.nickbevers.iglomusic.library.model.Album
import com.nickbevers.iglomusic.library.model.AlbumView
import com.nickbevers.iglomusic.library.model.Artist
import com.nickbevers.iglomusic.library.model.ArtistView
import com.nickbevers.iglomusic.library.model.Genre
import com.nickbevers.iglomusic.library.model.GenreView
import com.nickbevers.iglomusic.library.model.Playlist
import com.nickbevers.iglomusic.library.model.SearchResult
import com.nickbevers.iglomusic.library.model.Status
import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.library.model.objects
import com.nickbevers.iglomusic.library.tls.PeerKeyChanged
import com.nickbevers.iglomusic.library.tls.PinnedTls
import com.nickbevers.iglomusic.library.tls.probeFingerprint
import com.nickbevers.iglomusic.secure.TokenStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.EmptyCoroutineContext

class LibraryClient internal constructor(
    private val address: LibraryAddress,
    private val readToken: () -> String?,
    private val pinnedTls: () -> PinnedTls? = { null },
    private val network: Network? = null,
    private val onError: (LibraryError) -> Unit = {},
) : LibraryCatalog {
    constructor(
        address: LibraryAddress,
        tokenStore: TokenStore,
        onError: (LibraryError) -> Unit = {},
    ) : this(address, tokenStore::read, onError = onError)

    internal suspend fun probeKey(onSocket: (Closeable) -> Unit = {}): String? = withContext(Dispatchers.IO) {
        if (!address.isEncrypted || pinnedTls() != null) return@withContext null
        try {
            probeFingerprint(address, TIMEOUT_MS, onSocket)
        } catch (_: IOException) {
            fail(LibraryError.Unreachable())
        }
    }

    // A blocked HTTP read can outlive coroutine cancellation. Release the caller and close the transport.
    internal suspend fun probeForResolution(): Pair<String?, Status?> = suspendCancellableCoroutine { result ->
        val transport = AtomicReference<Closeable>()
        fun closeTransport() {
            transport.getAndSet(null)?.let { connection ->
                Dispatchers.IO.dispatch(EmptyCoroutineContext, Runnable { runCatching { connection.close() } })
            }
        }
        fun register(connection: Closeable) {
            transport.set(connection)
            if (!result.isActive) closeTransport()
        }

        val worker = CoroutineScope(Dispatchers.IO).launch {
            result.resumeWith(runCatching {
                val fingerprint = probeKey(::register)
                ensureActive()
                val status = if (fingerprint == null) {
                    obj("status", Status::fromJson, onConnection = { register(Closeable(it::disconnect)) })
                } else null
                fingerprint to status
            })
        }
        result.invokeOnCancellation {
            worker.cancel()
            closeTransport()
        }
    }

    suspend fun status(): Status = obj("status", Status::fromJson)
    override suspend fun artists(): List<Artist> = list("artists", Artist::fromJson)
    override suspend fun artist(id: String): ArtistView = obj("artists/${encode(id)}", ArtistView::fromJson)
    override suspend fun artistTracks(id: String): List<Track> = list("artists/${encode(id)}/tracks", Track::fromJson)
    override suspend fun tracks(): List<Track> = list("tracks", Track::fromJson)

    suspend fun tracks(ids: Collection<String>): List<Track> =
        ids.distinct().chunked(TRACK_BATCH_SIZE).flatMap { batch ->
            val query = batch.joinToString(",", transform = ::encode)
            list("tracks?ids=$query", Track::fromJson)
        }
    suspend fun track(id: String): Track? = obj("tracks/${encode(id)}", Track::fromJson, onNotFound = { null })
    override suspend fun albums(): List<Album> = list("albums", Album::fromJson)
    override suspend fun album(id: String): AlbumView = obj("albums/${encode(id)}", AlbumView::fromJson)
    override suspend fun genres(): List<Genre> = list("genres", Genre::fromJson)
    suspend fun genre(id: String): GenreView = obj("genres/${encode(id)}", GenreView::fromJson)
    override suspend fun findGenre(id: String): GenreView? =
        obj("genres/${encode(id)}", GenreView::fromJson, onNotFound = { null })
    override suspend fun genreTracks(id: String): List<Track> = list("genres/${encode(id)}/tracks", Track::fromJson)
    suspend fun playlists(): List<Playlist> = list("playlists", Playlist::fromJson)
    suspend fun playlist(name: String): Playlist = obj("playlists/${encode(name)}", Playlist::fromJson)
    suspend fun createPlaylist(name: String): PlaylistWriteResult<Playlist> =
        playlistWrite("playlists", "POST", body = JSONObject().put("name", name), parse = ::readPlaylist)

    suspend fun putPlaylist(name: String, version: String, trackIds: List<String>): PlaylistWriteResult<Playlist> =
        playlistWrite(
            "playlists/${encode(name)}", "PUT", version,
            JSONObject().put("tracks", JSONArray(trackIds)).put("exact", true), ::readPlaylist,
        )

    suspend fun renamePlaylist(name: String, version: String, newName: String): PlaylistWriteResult<Playlist> =
        playlistWrite(
            "playlists/${encode(name)}/rename", "POST", version,
            JSONObject().put("name", newName), ::readPlaylist,
        )

    suspend fun deletePlaylist(name: String, version: String): PlaylistWriteResult<Unit> =
        playlistWrite("playlists/${encode(name)}", "DELETE", version) {}

    /** Deletes the song's file from the share for every device. There is no undo. */
    suspend fun deleteTrack(id: String): LibraryDeleteResult = deleteFromLibrary("tracks/${encode(id)}", album = false)

    /**
     * Deletes every song of the album from the share for every device. There is no undo.
     * [count] is the number of songs the user confirmed. The library refuses a different count.
     */
    suspend fun deleteAlbum(id: String, count: Int): LibraryDeleteResult =
        deleteFromLibrary("albums/${encode(id)}?count=$count", album = true)

    // Like uploads, a delete needs the token, so it never goes over plain HTTP.
    private suspend fun deleteFromLibrary(path: String, album: Boolean): LibraryDeleteResult {
        if (!address.isEncrypted) fail(LibraryError.TrustRequired())
        return request(
            path, "DELETE", requireToken = true,
            onConnection = { it.readTimeout = DELETE_TIMEOUT_MS },
            onResponse = { code, connection ->
                when (code) {
                    401 -> LibraryDeleteResult.WRONG_TOKEN
                    403 -> LibraryDeleteResult.NO_TOKEN
                    404 -> LibraryDeleteResult.MISSING
                    409 -> if (album) albumConflict(connection) else LibraryDeleteResult.CHANGED
                    500 -> LibraryDeleteResult.PARTIAL
                    else -> null
                }
            },
        ) { LibraryDeleteResult.DONE }
    }

    // The library says why it refused an album. Match its text, never show it.
    private fun albumConflict(connection: HttpURLConnection): LibraryDeleteResult {
        val error = try {
            (readJson(connection.errorStream?.readBody().orEmpty()) as? JSONObject)?.opt("error") as? String
        } catch (_: JSONException) {
            null
        } catch (_: LibraryError) {
            null
        } catch (_: IOException) {
            null
        }.orEmpty()
        return when {
            "more than one folder" in error -> LibraryDeleteResult.SPLIT_ALBUM
            "album changed" in error -> LibraryDeleteResult.ALBUM_CHANGED
            else -> LibraryDeleteResult.CHANGED
        }
    }

    private suspend fun <T> playlistWrite(
        path: String,
        method: String,
        version: String? = null,
        body: JSONObject? = null,
        parse: (InputStream) -> T,
    ): PlaylistWriteResult<T> = request(
        path, method,
        headers = buildMap {
            if (version != null) put("If-Match", "\"$version\"")
            if (body != null) put("Content-Type", "application/json")
        },
        body = body?.toString(),
        onResponse = { code, connection ->
            when (code) {
                404 -> PlaylistWriteResult.Missing
                409 -> PlaylistWriteResult.NameTaken
                412 -> PlaylistWriteResult.Changed(
                    readPlaylist(connection.errorStream ?: throw LibraryError.NotALibrary()),
                )
                else -> null
            }
        },
    ) { PlaylistWriteResult.Saved(parse(it.inputStream)) }

    private fun readPlaylist(stream: InputStream): Playlist =
        Playlist.fromJson(readJson(stream.readBody()) as? JSONObject ?: throw LibraryError.NotALibrary())

    override suspend fun search(query: String): SearchResult = obj("search?q=${encode(query)}", SearchResult::fromJson)

    suspend fun cover(id: String, size: Int = 320): ByteArray? =
        request("albums/${encode(id)}/cover?size=$size", onNotFound = { null }) { connection ->
            val mediaType = connection.contentType?.substringBefore(';')?.trim()
            if (!mediaType.equals("image/jpeg", ignoreCase = true)) throw LibraryError.NotALibrary()
            connection.inputStream.use { it.readBytes() }
        }

    internal suspend fun upload(name: String, size: Long?, open: () -> InputStream?): UploadResult =
        withContext(Dispatchers.IO) {
            if (!address.isEncrypted) throw LibraryError.TrustRequired()
            if (size != null && size > (1L shl 30)) return@withContext UploadResult(UploadState.TOO_BIG)
            if (readToken().isNullOrBlank()) return@withContext askWithoutToken(name)
            val connection = openRequest("upload?name=${encode(name)}", "POST", emptyMap(), requireToken = true)
            // HttpURLConnection has no write timeout. Close a stalled upload or a cancelled worker.
            val deadline = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    delay(UPLOAD_TIMEOUT_MS.toLong())
                } finally {
                    connection.disconnect()
                }
            }
            try {
                connection.doOutput = true
                connection.readTimeout = UPLOAD_TIMEOUT_MS
                if (size != null && size >= 0) connection.setFixedLengthStreamingMode(size)
                else connection.setChunkedStreamingMode(64 * 1024)
                val code = try {
                    connection.outputStream.use { output ->
                        val input = readPhoneFile(open) ?: throw PhoneReadFailure()
                        input.use {
                            val buffer = ByteArray(64 * 1024)
                            var sent = 0L
                            while (true) {
                                ensureActive()
                                val count = readPhoneFile { it.read(buffer) }
                                if (count < 0) break
                                sent += count
                                if (size != null && size >= 0 && sent > size) throw PhoneReadFailure()
                                output.write(buffer, 0, count)
                            }
                            if (size != null && size >= 0 && sent != size) throw PhoneReadFailure()
                        }
                    }
                    connection.responseCode
                } catch (_: PhoneReadFailure) {
                    return@withContext UploadResult(UploadState.FILE)
                } catch (error: IOException) {
                    // A rejection can arrive before the last byte is written.
                    connection.responseCode.takeIf { it >= 400 } ?: throw error
                }
                when (code) {
                    201, 200 -> {
                        val json = JSONObject(connection.inputStream.readBody())
                        val id = json.getJSONObject("track").opt("id") as? String
                        if (id.isNullOrBlank() || id.startsWith("local:") || json.opt("duplicate") != (code == 200)) {
                            UploadResult(UploadState.INVALID_RESPONSE)
                        } else UploadResult(if (code == 201) UploadState.DONE else UploadState.DUPLICATE, id)
                    }
                    400 -> UploadResult(UploadState.BAD_NAME)
                    401 -> UploadResult(UploadState.WRONG_TOKEN)
                    403 -> UploadResult(UploadState.NO_TOKEN)
                    409 -> UploadResult(UploadState.NAME_TAKEN)
                    413 -> UploadResult(UploadState.TOO_BIG)
                    415 -> UploadResult(UploadState.BAD_FORMAT)
                    500 -> UploadResult(UploadState.SERVER)
                    else -> UploadResult(UploadState.INVALID_RESPONSE)
                }
            } catch (_: JSONException) {
                UploadResult(UploadState.INVALID_RESPONSE)
            } catch (error: IOException) {
                val changed = generateSequence<Throwable>(error) { it.cause }.filterIsInstance<PeerKeyChanged>().firstOrNull()
                if (changed != null) throw LibraryError.KeyChanged(changed.fingerprint)
                throw LibraryError.Unreachable()
            } finally {
                deadline.cancel()
            }
        }

    private class PhoneReadFailure : Exception()

    private inline fun <T> readPhoneFile(read: () -> T): T = try {
        read()
    } catch (_: IOException) {
        throw PhoneReadFailure()
    } catch (_: SecurityException) {
        throw PhoneReadFailure()
    } catch (_: IllegalArgumentException) {
        throw PhoneReadFailure()
    }

    internal suspend fun <T> trackFile(
        id: String,
        offset: Long,
        validator: String?,
        read: suspend (HttpURLConnection) -> T,
    ): T = request(
        "tracks/${encode(id)}/file",
        headers = buildMap {
            put("Accept-Encoding", "identity")
            if (offset > 0 && validator != null) {
                put("Range", "bytes=$offset-")
                put("If-Range", validator)
            }
        },
        acceptUnsatisfiedRange = true,
        read = read,
    )

    private suspend fun <T> obj(
        path: String,
        parse: (JSONObject) -> T,
        onNotFound: (() -> T)? = null,
        onConnection: (HttpURLConnection) -> Unit = {},
    ): T = request(path, onNotFound = onNotFound, onConnection = onConnection) {
        parse(readJson(it.inputStream.readBody()) as? JSONObject ?: throw LibraryError.NotALibrary())
    }

    private suspend fun <T> list(path: String, parse: (JSONObject) -> T): List<T> = request(path) {
        val array = readJson(it.inputStream.readBody()) as? JSONArray ?: throw LibraryError.NotALibrary()
        array.objects(parse)
    }

    private fun InputStream.readBody(): String =
        bufferedReader(Charsets.UTF_8).use { it.readText() }

    private fun readJson(body: String): Any {
        val json = JSONTokener(body)
        val value = json.nextValue()
        if (json.nextClean() != '\u0000') throw LibraryError.NotALibrary()
        return value
    }

    private suspend fun <T> request(
        path: String,
        method: String = "GET",
        onNotFound: (() -> T)? = null,
        headers: Map<String, String> = emptyMap(),
        acceptUnsatisfiedRange: Boolean = false,
        body: String? = null,
        onResponse: ((Int, HttpURLConnection) -> T?)? = null,
        onConnection: (HttpURLConnection) -> Unit = {},
        requireToken: Boolean = false,
        read: suspend (HttpURLConnection) -> T,
    ): T = withContext(Dispatchers.IO) {
        var receivedResponse = false
        try {
            val connection = openRequest(path, method, headers, requireToken)
            try {
                onConnection(connection)
                ensureActive()
                if (body != null) {
                    connection.doOutput = true
                    connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val code = connection.responseCode
                receivedResponse = code != -1
                onResponse?.invoke(code, connection)?.let { return@withContext it }
                when {
                    code == HttpURLConnection.HTTP_UNAUTHORIZED -> throw LibraryError.WrongToken()
                    isRetryableStatus(code) -> throw LibraryError.Server(code)
                    code in 200..299 || (code == 416 && acceptUnsatisfiedRange) -> read(connection)
                    code == -1 || code in 300..399 -> throw LibraryError.NotALibrary()
                    else -> {
                        val stream = if (code >= 400) connection.errorStream else connection.inputStream
                        val body = stream?.readBody().orEmpty()
                        val onMissing = onNotFound.takeIf { code == HttpURLConnection.HTTP_NOT_FOUND }
                        if (body.isNotEmpty() || onMissing == null) {
                            val error = readJson(body) as? JSONObject
                            if (error?.opt("error") !is String) throw LibraryError.NotALibrary()
                        }
                        if (onMissing != null) onMissing() else throw LibraryError.Server(code)
                    }
                }
            } finally {
                connection.disconnect()
            }
        } catch (error: IOException) {
            val changed = generateSequence<Throwable>(error) { it.cause }
                .filterIsInstance<PeerKeyChanged>().firstOrNull()
            fail(when {
                changed != null -> LibraryError.KeyChanged(changed.fingerprint)
                receivedResponse -> LibraryError.ResponseRead()
                else -> LibraryError.Unreachable()
            })
        } catch (_: JSONException) {
            fail(LibraryError.NotALibrary())
        } catch (error: LibraryError) {
            fail(error)
        }
    }

    /** The caller owns the connection and must disconnect it. */
    internal fun openPlaybackFile(id: String, range: String?): HttpURLConnection {
        if (!address.isEncrypted) throw LibraryError.TrustRequired()
        val headers = buildMap {
            put("Accept-Encoding", "identity")
            if (range != null) put("Range", range)
        }
        return openRequest("tracks/${encode(id)}/file", "GET", headers)
    }

    // With no token on the phone, an empty request lets the library say why.
    // It answers 403 when it has no token itself and 401 when it has one the
    // phone lacks. Neither writes anything.
    private fun askWithoutToken(name: String): UploadResult {
        val connection = openRequest("upload?name=${encode(name)}", "POST", emptyMap())
        try {
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(0)
            connection.outputStream.close()
            return UploadResult(if (connection.responseCode == 403) UploadState.NO_TOKEN else UploadState.WRONG_TOKEN)
        } catch (error: IOException) {
            val changed = generateSequence<Throwable>(error) { it.cause }.filterIsInstance<PeerKeyChanged>().firstOrNull()
            if (changed != null) throw LibraryError.KeyChanged(changed.fingerprint)
            throw LibraryError.Unreachable()
        } finally {
            connection.disconnect()
        }
    }

    private fun openRequest(path: String, method: String, headers: Map<String, String>, requireToken: Boolean = false): HttpURLConnection {
        val url = URL("${address.url}api/$path")
        val connection = (network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
        try {
            if (connection is HttpsURLConnection) {
                val tls = pinnedTls() ?: throw LibraryError.TrustRequired()
                tls.configure(connection)
            }
            connection.requestMethod = method
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.useCaches = false

            headers.forEach(connection::setRequestProperty)
            val token = readToken()
            if (requireToken && token.isNullOrBlank()) throw LibraryError.WrongToken()
            if (!token.isNullOrEmpty()) {
                if (token.any { it !in ' '..'~' }) throw LibraryError.WrongToken()
                connection.setRequestProperty("Authorization", "Bearer $token")
            }
            if (method != "GET") connection.setRequestProperty("X-Iglo-Request", "1")
            return connection
        } catch (error: Exception) {
            connection.disconnect()
            throw error
        }
    }

    private fun fail(error: LibraryError): Nothing {
        onError(error)
        throw error
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20").replace(".", "%2E")

    internal companion object {
        const val TRACK_BATCH_SIZE = 100
        private const val UPLOAD_TIMEOUT_MS = 30 * 60_000
        // The library scans before it answers a delete.
        private const val DELETE_TIMEOUT_MS = 5 * 60_000
        private const val TIMEOUT_MS = 5_000
    }
}
