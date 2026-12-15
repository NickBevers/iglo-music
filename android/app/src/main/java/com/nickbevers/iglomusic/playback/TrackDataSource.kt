package com.nickbevers.iglomusic.playback

import com.nickbevers.iglomusic.offline.phone.isPhoneId
import android.net.Uri
import androidx.media3.datasource.ContentDataSource
import android.os.SystemClock
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.TransferListener
import com.nickbevers.iglomusic.library.LibraryError
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.runBlocking

@UnstableApi
internal class TrackDataSource(
    private val resolver: TrackSourceResolver,
    private val phoneSource: suspend (String) -> Pair<ContentDataSource, Uri>?,
) : DataSource {
    private val listeners = mutableListOf<TransferListener>()
    private var delegate: DataSource? = null
    private var trackUri: Uri? = null

    override fun addTransferListener(listener: TransferListener) {
        listeners.add(listener)
        delegate?.addTransferListener(listener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val track = try {
            SourceTrack.fromUri(URI.create(dataSpec.uri.toString()))
        } catch (_: IllegalArgumentException) {
            throw PlaybackRefusal("Invalid track URI.")
        }
        if (track.id.isPhoneId()) {
            val (source, uri) = runBlocking { phoneSource(track.id) } ?: throw PlaybackRefusal("Missing document.")
            delegate = source
            trackUri = dataSpec.uri
            listeners.forEach(source::addTransferListener)
            return try {
                source.open(dataSpec.withUri(uri))
            } catch (error: SecurityException) {
                throw IOException(error)
            }
        }
        val source = try {
            runBlocking { resolver.resolve(track) }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Track loading was interrupted.")
        }
        trackUri = dataSpec.uri
        val (dataSource, spec) = when (source) {
            is TrackSource.Download -> FileDataSource() to dataSpec.withUri(Uri.fromFile(source.file))
            is TrackSource.Stream -> StreamDataSource(source.endpoint, track.id) to dataSpec
        }
        delegate = dataSource
        listeners.forEach(dataSource::addTransferListener)
        return dataSource.open(spec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        checkNotNull(delegate).read(buffer, offset, length)

    override fun getUri(): Uri? = trackUri

    override fun close() {
        try {
            delegate?.close()
        } finally {
            delegate = null
            trackUri = null
        }
    }
}

@UnstableApi
private class StreamDataSource(private val endpoint: StreamingEndpoint, private val id: String) :
    BaseDataSource(true) {
    private var input: TrackStream? = null
    private var uri: Uri? = null
    private var nextNetworkCheck = 0L

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val stream = TrackStream.open(endpoint, id, dataSpec.position, dataSpec.length)
        nextNetworkCheck = SystemClock.elapsedRealtime() + 500
        input = stream
        uri = dataSpec.uri
        transferStarted(dataSpec)
        return stream.length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (SystemClock.elapsedRealtime() >= nextNetworkCheck) {
            endpoint.request(endpoint.checkNetwork)
            nextNetworkCheck = SystemClock.elapsedRealtime() + 500
        }
        val count = checkNotNull(input).read(buffer, offset, length)
        if (count > 0) bytesTransferred(count)
        return count
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        val stream = input ?: return
        input = null
        uri = null
        try {
            stream.close()
        } finally {
            transferEnded()
        }
    }
}

/** The HTTP part of the data source. It owns the pinned connection until closed. */
@UnstableApi
internal class TrackStream private constructor(
    private val endpoint: StreamingEndpoint,
    private val connection: HttpURLConnection,
    private val input: InputStream,
    val length: Long,
) : AutoCloseable {
    private var remaining = length

    fun read(buffer: ByteArray, offset: Int, count: Int): Int {
        if (count == 0) return 0
        if (remaining == 0L) return -1
        val size = if (remaining < 0) count else minOf(remaining, count.toLong()).toInt()
        val read = endpoint.request {
            val received = input.read(buffer, offset, size)
            if (received < 0 && remaining > 0) throw EOFException("The track ended early.")
            received
        }
        if (read > 0 && remaining > 0) remaining -= read
        return read
    }

    override fun close() {
        try {
            endpoint.request(input::close)
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private val partialRange = Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)")

        fun open(endpoint: StreamingEndpoint, id: String, position: Long, length: Long): TrackStream = endpoint.request {
            endpoint.checkNetwork()
            require(position >= 0 && (length == -1L || length > 0))
            val end = if (length == -1L) "" else Math.addExact(position, length - 1).toString()
            val range = if (position == 0L && length == -1L) null else "bytes=$position-$end"
            val connection = try {
                endpoint.client.openPlaybackFile(id, range)
            } catch (_: LibraryError) {
                throw PlaybackRefusal("Could not open the library track.")
            }
            try {
                val status = connection.responseCode
                val contentRange = connection.getHeaderField("Content-Range").orEmpty()
                if (status == 416) {
                    if (contentRange == "bytes */$position") {
                        return@request TrackStream(endpoint, connection, ByteArray(0).inputStream(), 0)
                    }
                    throw PlaybackRefusal(
                        "The track position is out of range.",
                        PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
                    )
                }
                val contentLength = when (status) {
                    200 -> {
                        if (position > 0) throw IOException("The library did not honor the track range.")
                        connection.contentLengthLong
                    }
                    206 -> rangeLength(contentRange, position)
                    in 400..499 -> throw PlaybackRefusal(
                        "The library returned HTTP $status for the track.",
                        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                    )
                    else -> throw IOException("The library returned HTTP $status for the track.")
                }
                val available = when {
                    length < 0 -> contentLength
                    contentLength < 0 -> length
                    else -> minOf(length, contentLength)
                }
                TrackStream(endpoint, connection, connection.inputStream, available)
            } catch (error: Exception) {
                connection.disconnect()
                throw error
            }
        }

        private fun rangeLength(header: String, position: Long): Long {
            val match = partialRange.matchEntire(header)
            val start = match?.groupValues?.get(1)?.toLongOrNull()
            val end = match?.groupValues?.get(2)?.toLongOrNull()
            val total = match?.groupValues?.get(3)?.toLongOrNull()
            if (start != position || end == null || end < position || end == Long.MAX_VALUE ||
                (total != null && end >= total)
            ) {
                throw IOException("The library returned an invalid track range.")
            }
            return end - position + 1
        }
    }
}
