package com.nickbevers.iglomusic.offline.download

import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryError
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

internal data class SongTransfer(
    val offset: Long,
    val total: Long,
    val validator: String?,
    val responseEnd: Long = total,
)

internal class DownloadFileError : Exception("Could not save the download.")

internal inline fun <T> fileOperation(block: () -> T): T = try {
    block()
} catch (_: IOException) {
    throw DownloadFileError()
}

internal suspend fun LibraryClient.downloadSong(
    id: String,
    partialSize: Long,
    validator: String?,
    open: suspend (SongTransfer) -> FileOutputStream?,
    progress: suspend (Long) -> Boolean,
): SongTransfer? {
    var restart = false
    suspend fun attempt(offset: Long, ifRange: String?): SongTransfer? =
        trackFile(id, offset, ifRange) { response ->
            if (response.responseCode == 416 && offset > 0) {
                restart = true
                return@trackFile null
            }
            val transfer = response.songTransfer(offset, ifRange)
            val output = open(transfer) ?: return@trackFile null
            output.use {
                val complete = response.copySong(transfer, output, progress)
                if (!complete) return@trackFile null
                fileOperation { output.fd.sync() }
            }
            transfer
        }

    val offset = if (validator.isNullOrEmpty()) 0 else partialSize
    val transfer = attempt(offset, validator)
    return if (restart) attempt(0, null) else transfer
}

private fun HttpURLConnection.songTransfer(offset: Long, ifRange: String?): SongTransfer {
    if (contentEncoding != null && !contentEncoding.equals("identity", ignoreCase = true)) {
        throw LibraryError.NotALibrary()
    }
    val mediaType = contentType?.substringBefore(';')?.trim()
    if (mediaType.equals("text/html", ignoreCase = true) || mediaType.equals("application/json", ignoreCase = true)) {
        throw LibraryError.NotALibrary()
    }
    val length = getHeaderField("Content-Length")?.toLongOrNull()
    val validator = getHeaderField("Last-Modified")?.takeIf { it.isNotBlank() }
        ?: getHeaderField("ETag")?.takeIf { it.startsWith('"') && it.endsWith('"') }
    return when (responseCode) {
        HttpURLConnection.HTTP_OK -> {
            if (length == null || length < 0) throw LibraryError.Unreachable()
            SongTransfer(0, length, validator)
        }
        HttpURLConnection.HTTP_PARTIAL -> {
            val range = getHeaderField("Content-Range")?.let(contentRange::matchEntire)
                ?: throw LibraryError.NotALibrary()
            val (start, end, total) = range.groupValues.drop(1).map { it.toLongOrNull() }
            val returnedValidator = getHeaderField(if (ifRange?.startsWith('"') == true) "ETag" else "Last-Modified")
            if (offset <= 0 || start != offset || end == null || total == null || end < start || end >= total ||
                (length != null && length != end - start + 1) ||
                (returnedValidator != null && returnedValidator != ifRange)
            ) throw LibraryError.NotALibrary()
            SongTransfer(start, total, ifRange, responseEnd = end + 1)
        }
        else -> throw LibraryError.NotALibrary()
    }
}

private suspend fun HttpURLConnection.copySong(
    transfer: SongTransfer,
    output: FileOutputStream,
    progress: suspend (Long) -> Boolean,
): Boolean = inputStream.use { input ->
    val buffer = ByteArray(32 * 1024)
    var bytes = transfer.offset
    var lastBytes = bytes
    var lastTime = System.nanoTime()
    while (true) {
        coroutineContext.ensureActive()
        val count = input.read(buffer)
        if (count < 0) break
        if (count > transfer.responseEnd - bytes) throw LibraryError.Unreachable()
        fileOperation { output.write(buffer, 0, count) }
        bytes += count
        val now = System.nanoTime()
        if (bytes - lastBytes >= 256 * 1024 || now - lastTime >= 500_000_000L) {
            if (!progress(bytes)) return@use false
            lastBytes = bytes
            lastTime = now
        }
    }
    if (bytes != transfer.total) throw LibraryError.Unreachable()
    true
}

private val contentRange = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)")
