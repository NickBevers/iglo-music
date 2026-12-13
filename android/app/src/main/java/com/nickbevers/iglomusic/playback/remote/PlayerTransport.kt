package com.nickbevers.iglomusic.playback.remote

import com.nickbevers.iglomusic.connection.PairedLibrary
import com.nickbevers.iglomusic.connection.PairingReply
import com.nickbevers.iglomusic.connection.PlayerOrigin
import com.nickbevers.iglomusic.library.tls.PeerKeyChanged
import com.nickbevers.iglomusic.library.tls.PinnedTls
import java.io.BufferedReader
import java.io.FilterInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal interface PlayerTransport {
    suspend fun getState(): PlayerSnapshot
    suspend fun post(path: String, body: JSONObject?)
    /** Calls onOpen once the player returns a valid event stream. */
    suspend fun openEvents(onOpen: () -> Unit, onRead: () -> Unit, onState: () -> Unit)
}

internal class PlayerHttpError(val code: Int) : IOException("The player returned HTTP $code.")

internal class PlayerPairingResponseError : IOException("The player returned an invalid pairing response.")

internal class PlayerPinMismatch : IOException("The player key did not match.")

internal class HttpPlayerTransport(
    private val origin: PlayerOrigin,
    private val token: String?,
    private val tls: PinnedTls?,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : PlayerTransport {
    suspend fun stateStatus(): Int = request("api/state") { connection, _ -> connection.responseCode }

    override suspend fun getState(): PlayerSnapshot = request("api/state") { connection, _ ->
        connection.requireSuccess()
        connection.inputStream.bufferedReader().use { reader ->
            val state = JSONObject(reader.readText())
            if (!token.isNullOrEmpty() && !state.isNull("error")) {
                state.put("error", state.getString("error").replace(token, "[redacted]"))
            }
            PlayerSnapshot.fromJson(state)
        }
    }

    suspend fun exchangePairingCode(code: String): PairingReply = request("api/pair", method = "POST") { connection, _ ->
        connection.writeJson(JSONObject().put("code", code))
        connection.requireSuccess()
        connection.inputStream.bufferedReader().use { reader ->
            val input = JSONTokener(reader.readText())
            try {
                val response = input.nextValue() as? JSONObject ?: throw PlayerPairingResponseError()
                val token = response.opt("token") as? String
                if (token == null || input.nextClean() != '\u0000') throw PlayerPairingResponseError()
                PairingReply(token, response.optJSONObject("library")?.let(PairedLibrary::parseOrNull))
            } catch (_: JSONException) {
                throw PlayerPairingResponseError()
            }
        }
    }

    override suspend fun post(path: String, body: JSONObject?) {
        request(path, method = "POST") { connection, _ ->
            if (body != null) connection.writeJson(body)
            connection.requireSuccess()
        }
    }

    private fun HttpURLConnection.writeJson(body: JSONObject) {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        try {
            setRequestProperty("Content-Type", "application/json")
            doOutput = true
            setFixedLengthStreamingMode(bytes.size)
            outputStream.use { it.write(bytes) }
        } finally {
            bytes.fill(0)
        }
    }

    override suspend fun openEvents(onOpen: () -> Unit, onRead: () -> Unit, onState: () -> Unit) {
        request("api/events", readTimeoutMs = EVENT_TIMEOUT_MS) { connection, active ->
            connection.setRequestProperty("Accept", "text/event-stream")
            connection.requireSuccess()
            if (!connection.contentType.orEmpty().substringBefore(';').trim().equals("text/event-stream", true)) {
                throw IOException("The player returned an invalid event stream.")
            }
            if (active()) onOpen()
            val input = object : FilterInputStream(connection.inputStream) {
                override fun read(bytes: ByteArray, offset: Int, length: Int): Int =
                    super.read(bytes, offset, length).also { if (it > 0 && active()) onRead() }
            }
            input.bufferedReader().use { it.readEvents(active, onState) }
        }
    }

    private fun BufferedReader.readEvents(active: () -> Boolean, onState: () -> Unit) {
        var stateEvent = false
        while (active()) {
            val line = readLine() ?: return
            if (line.isEmpty()) {
                if (stateEvent && active()) onState()
                stateEvent = false
            } else if (line.startsWith("event:")) {
                stateEvent = line.substringAfter(':').removePrefix(" ") == "state"
            }
        }
    }

    private fun HttpURLConnection.requireSuccess() {
        val code = responseCode
        if (code !in 200..299) throw PlayerHttpError(code)
    }

    private suspend fun <T> request(
        path: String,
        method: String = "GET",
        readTimeoutMs: Int = TIMEOUT_MS,
        read: (HttpURLConnection, () -> Boolean) -> T,
    ): T = suspendCancellableCoroutine { result ->
        val workers = CoroutineScope(io)
        val connection = try {
            if (!origin.isHttps) throw IOException("The player requires HTTPS.")
            (URL(origin.url + path).openConnection() as HttpsURLConnection).apply {
                requestMethod = method
                connectTimeout = TIMEOUT_MS
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                useCaches = false
                (tls ?: throw IOException("The player key needs to be trusted.")).configure(this)
                if (!token.isNullOrEmpty()) {
                    if (token.any { it !in ' '..'~' }) throw PlayerHttpError(401)
                    setRequestProperty("Authorization", "Bearer $token")
                }
                if (method == "POST") setRequestProperty("X-Iglo-Request", "1")
            }
        } catch (_: PlayerHttpError) {
            result.resumeWithException(PlayerHttpError(401))
            return@suspendCancellableCoroutine
        } catch (_: Exception) {
            result.resumeWithException(IOException("Could not connect to the player."))
            return@suspendCancellableCoroutine
        }
        // Closing a blocked HTTP read can itself block. Keep it off the collector's thread.
        result.invokeOnCancellation { workers.launch { connection.disconnect() } }
        workers.launch {
            if (!result.isActive) return@launch
            try {
                result.resume(read(connection) { result.isActive })
            } catch (error: PlayerHttpError) {
                result.resumeWithException(error)
            } catch (error: PlayerPairingResponseError) {
                result.resumeWithException(error)
            } catch (_: JSONException) {
                result.resumeWithException(IOException("The player returned an invalid state."))
            } catch (error: Exception) {
                val keyChanged = generateSequence<Throwable>(error) { it.cause }.any { it is PeerKeyChanged }
                result.resumeWithException(
                    if (keyChanged) PlayerPinMismatch() else IOException("Could not read from the player."),
                )
            } finally {
                connection.disconnect()
            }
        }
    }

    companion object {
        const val TIMEOUT_MS = 5_000
        private const val EVENT_TIMEOUT_MS = 45_000
    }
}
