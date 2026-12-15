package com.nickbevers.iglomusic.playback

import com.nickbevers.iglomusic.offline.phone.isPhoneId
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.annotation.OptIn as Media3OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceException
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryConnection
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.offline.requireSafeFileId
import com.nickbevers.iglomusic.settings.StreamingSettings
import java.io.File
import java.io.IOException
import java.net.URI
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val supportedExtensions = setOf("m4a", "mp4", "aac", "opus", "ogg", "oga", "mp3", "flac", "wav")

internal fun supportsPlaybackFormat(extension: String) = extension.lowercase() in supportedExtensions

internal data class PlaybackNetwork(val wifi: Boolean, val cellular: Boolean) {
    // A VPN can report both transports. It still needs permission to use mobile data.
    fun allowsStreaming(mobileData: Boolean): Boolean = if (cellular) mobileData else wifi
}

internal class StreamingAccess(
    private val connectivity: ConnectivityManager,
    private val settings: StreamingSettings,
    private val connection: LibraryConnection,
) {
    private fun allowedNetwork(mobileData: Boolean = settings.streamOnMobileData.value): Network? {
        if (connection.addresses().home == null) return null
        val network = connectivity.activeNetwork ?: return null
        val caps = connectivity.getNetworkCapabilities(network) ?: return null
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return null
        val transport = PlaybackNetwork(
            wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
            cellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
        )
        return network.takeIf { transport.allowsStreaming(mobileData) }
    }

    private val endpoints = StreamingEndpointCache({ allowedNetwork() }, SystemClock::elapsedRealtime) { network ->
        val result = connection.resolveForPlayback(network)
        if (result is LibraryConnection.Result.Connected) connection.client(result.address, network) else null
    }

    private val networkChanges = MutableStateFlow(0L)

    init {
        connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                endpoints.networkChanged(network)
                networkChanges.update { it + 1 }
            }

            override fun onLost(network: Network) {
                endpoints.networkLost(network)
                networkChanges.update { it + 1 }
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                networkChanges.update { it + 1 }
            }
        })
    }

    suspend fun reachableEndpoint(): StreamingEndpoint? = endpoints.get()

    suspend fun libraryTrackIds(ids: Set<String>): Set<String>? = try {
        reachableEndpoint()?.client?.tracks(ids)?.mapTo(mutableSetOf()) { it.id }
    } catch (_: LibraryError) {
        null
    }

    @Media3OptIn(UnstableApi::class)
    suspend fun streamEndpoint(): StreamingEndpoint? {
        val network = allowedNetwork() ?: throw streamingNotAllowed()
        val endpoint = reachableEndpoint()
        val current = allowedNetwork() ?: throw streamingNotAllowed()
        if (network != current) throw DataSourceException(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        return endpoint
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val reachable: Flow<Boolean> = combine(networkChanges, settings.streamOnMobileData) { _, mobile ->
        allowedNetwork(mobile)
    }.distinctUntilChanged().flatMapLatest { network ->
        if (network == null) flowOf(false) else flow {
            while (true) {
                emit(reachableEndpoint() != null)
                delay(ENDPOINT_LIFETIME_MS)
            }
        }
    }.distinctUntilChanged()
}

internal fun playableTracks(
    tracks: List<PlaybackTrack>,
    downloadedIds: Flow<Set<String>>,
    streamingReady: Flow<Boolean>,
): Flow<Set<String>> {
    val supportedIds = tracks.filter { !it.id.isPhoneId() && supportsPlaybackFormat(it.extension) }.mapTo(mutableSetOf()) { it.id }
    val phone = tracks.filter { it.id.isPhoneId() }.map { it.id }
    return combine(downloadedIds, streamingReady) { downloaded, streaming ->
        (if (streaming) supportedIds else supportedIds.intersect(downloaded)) + phone.filter(downloaded::contains)
    }.distinctUntilChanged()
}

private const val ENDPOINT_LIFETIME_MS = 60_000L

internal class StreamingEndpoint(
    val client: LibraryClient,
    val onConnectionFailure: () -> Unit = {},
    val checkNetwork: () -> Unit,
) {
    @Media3OptIn(UnstableApi::class)
    fun <T> request(block: () -> T): T = try {
        block()
    } catch (error: PlaybackRefusal) {
        throw error
    } catch (error: IOException) {
        onConnectionFailure()
        if (error is DataSourceException) throw error
        throw DataSourceException(error, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
    }
}

@Media3OptIn(UnstableApi::class)
private fun streamingNotAllowed() = PlaybackRefusal(
    "Streaming is unavailable on this network.",
    PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
)

@Media3OptIn(UnstableApi::class)
internal class StreamingEndpointCache<N : Any>(
    private val allowedNetwork: () -> N?,
    private val elapsedRealtime: () -> Long,
    private val probe: suspend (N) -> LibraryClient?,
) {
    private val lock = Any()
    private val probes = Mutex()
    private var network: N? = null
    private var generation = 0L
    private var cached: Entry? = null

    private class Entry(val endpoint: StreamingEndpoint, val expiresAt: Long, val identity: Any)

    fun networkChanged(active: N) = synchronized(lock) { selectNetwork(active) }

    fun networkLost(lost: N) = synchronized(lock) {
        if (network == lost) selectNetwork(null)
    }

    private fun selectNetwork(active: N?) {
        if (network != active) {
            network = active
            generation++
            cached = null
        }
    }

    suspend fun get(): StreamingEndpoint? = probes.withLock {
        val (active, version) = synchronized(lock) {
            selectNetwork(allowedNetwork())
            val active = network ?: return null
            cached?.takeIf { elapsedRealtime() < it.expiresAt }?.let { return it.endpoint }
            active to generation
        }
        val client = probe(active) ?: return null
        synchronized(lock) {
            selectNetwork(allowedNetwork())
            if (version != generation) return null
            val entry = Any()
            val endpoint = StreamingEndpoint(client, onConnectionFailure = { invalidate(entry) }) {
                val current = allowedNetwork()
                if (current == null) throw streamingNotAllowed()
                if (current != active) {
                    throw DataSourceException(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
                }
            }
            cached = Entry(endpoint, elapsedRealtime() + ENDPOINT_LIFETIME_MS, entry)
            endpoint
        }
    }

    private fun invalidate(entry: Any) = synchronized(lock) {
        if (entry === cached?.identity) cached = null
    }
}

internal sealed interface TrackSource {
    data class Download(val file: File) : TrackSource
    data class Stream(val endpoint: StreamingEndpoint) : TrackSource
}

@Media3OptIn(UnstableApi::class)
internal class TrackSourceResolver(
    private val downloadedFile: suspend (String) -> File?,
    private val reachableEndpoint: suspend () -> StreamingEndpoint?,
) {
    suspend fun resolve(track: SourceTrack): TrackSource {
        if (!supportsPlaybackFormat(track.extension)) throw PlaybackRefusal("Unsupported audio format.")
        downloadedFile(track.id)?.let { return TrackSource.Download(it) }
        val endpoint = reachableEndpoint() ?: throw PlaybackRefusal(
            "The library is unreachable.", PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        )
        return TrackSource.Stream(endpoint)
    }
}

/** A playback URI carries only the track ID and format. The format is needed before opening a file. */
internal data class SourceTrack(val id: String, val extension: String) {
    fun uri(): URI {
        if (id.isPhoneId()) {
            require(phoneId.matches(id))
            return URI("iglo-phone", id.removePrefix("local:"), "/audio", null, null)
        }
        requireSafeFileId(id)
        require(extensionPattern.matches(extension))
        return URI("iglo-track", id, "/$extension", null, null)
    }

    companion object {
        private val phoneId = Regex("local:[0-9a-f]{32}")
        private val extensionPattern = Regex("[A-Za-z0-9]{1,24}")

        fun fromUri(uri: URI): SourceTrack {
            if (uri.scheme == "iglo-phone") {
                val track = SourceTrack("local:${uri.rawAuthority}", "audio")
                require(track.uri() == uri)
                return track
            }
            require(uri.scheme == "iglo-track" && uri.rawQuery == null && uri.rawFragment == null)
            val id = requireNotNull(uri.rawAuthority)
            requireSafeFileId(id)
            val extension = uri.rawPath.removePrefix("/")
            require(extensionPattern.matches(extension))
            return SourceTrack(id, extension)
        }
    }
}
