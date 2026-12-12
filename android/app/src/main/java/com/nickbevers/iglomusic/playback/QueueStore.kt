package com.nickbevers.iglomusic.playback

import android.util.Log
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.READ
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.json.JSONException
import org.json.JSONObject

internal class QueueFile(
    private val file: File,
    private val warn: (String) -> Unit = { Log.w("QueueStore", it) },
) {
    private val positionFile = file.resolveSibling("${file.nameWithoutExtension}-position.json")
    private var contents: QueueContents? = null
    private var position: QueuePosition? = null
    private var revision: String? = null

    fun read(): QueueSnapshot {
        contents = null
        position = null
        revision = null
        val queue = readJson(file, allowLegacy = true) {
            QueueContents.decode(it) to if (it.has("version")) it.getString("revision") else null
        }
        val savedPosition = readJson(positionFile) {
            QueuePosition.decode(it) to it.getString("revision")
        }
        if (queue == null) return QueueSnapshot.empty
        contents = queue.first
        revision = queue.second
        position = if (revision == null) {
            readJson(file, allowLegacy = true, decode = QueuePosition::decode)
        } else {
            savedPosition?.first?.takeIf { savedPosition.second == revision }
        }
        return queue.first.withPosition(position)
    }

    fun write(snapshot: QueueSnapshot) {
        val next = snapshot.contents
        if (contents != next || revision == null) {
            val newRevision = UUID.randomUUID().toString()
            writeAtomic(file, next.encode(newRevision))
            contents = next
            revision = newRevision
            position = null
        }
        if (position != snapshot.position) {
            writeAtomic(positionFile, snapshot.position.encode(checkNotNull(revision)))
            position = snapshot.position
        }
    }

    private fun <T> readJson(file: File, allowLegacy: Boolean = false, decode: (JSONObject) -> T): T? = try {
        val json = JSONObject(file.readText())
        val version = json.opt("version")
        if (version == QUEUE_FILE_VERSION || (allowLegacy && version == null)) {
            decode(json)
        } else {
            warn("Ignoring ${file.name} with an unsupported version.")
            null
        }
    } catch (_: IOException) {
        null
    } catch (_: JSONException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun writeAtomic(target: File, encoded: String) {
        val temporary = target.resolveSibling("${target.name}.tmp")
        try {
            temporary.outputStream().use { stream ->
                stream.write(encoded.encodeToByteArray())
                stream.fd.sync()
            }
            Files.move(temporary.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            FileChannel.open(target.parentFile!!.toPath(), READ).use { it.force(true) }
        } finally {
            Files.deleteIfExists(temporary.toPath())
        }
    }
}

internal class QueueStore(file: File, scope: CoroutineScope) {
    private val storage = QueueFile(file)
    private val initial = scope.async(Dispatchers.IO) { storage.read() }
    private var latest: QueueSnapshot? = null
    private val writes = Channel<QueueSnapshot>(Channel.CONFLATED)

    init {
        scope.launch(Dispatchers.IO) {
            var written: QueueSnapshot? = initial.await()
            for (snapshot in writes) {
                if (snapshot == written) continue
                try {
                    storage.write(snapshot)
                    written = snapshot
                } catch (_: IOException) {
                    written = null
                    Log.w("QueueStore", "Could not save playback queue.")
                }
            }
        }
    }

    suspend fun load(): QueueSnapshot {
        val restored = initial.await()
        return latest ?: restored
    }

    fun save(snapshot: QueueSnapshot) {
        latest = snapshot
        writes.trySend(snapshot)
    }
}
