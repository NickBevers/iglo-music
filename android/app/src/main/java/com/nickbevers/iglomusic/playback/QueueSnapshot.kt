package com.nickbevers.iglomusic.playback

import org.json.JSONArray
import org.json.JSONObject

internal data class QueueEntry(val slot: Int, val track: PlaybackTrack)

internal data class QueueSnapshot(
    val entries: List<QueueEntry>,
    val original: List<Int>,
    val index: Int,
    val positionMs: Long,
    val shuffle: Boolean,
    val repeat: PlaybackRepeat,
    val context: PlayContext? = null,
    val playKey: PlayKey? = null,
) {
    fun restorePaused(
        pause: () -> Unit,
        setQueue: (List<QueueEntry>, Int, Long) -> Unit,
        setRepeat: (PlaybackRepeat) -> Unit,
    ) {
        pause()
        if (entries.isNotEmpty()) setQueue(entries, index, positionMs)
        setRepeat(repeat)
    }

    fun remapTracks(ids: Map<String, String>): QueueSnapshot {
        if (entries.none { it.track.id in ids }) return this
        return copy(entries = entries.map { entry ->
            val id = ids[entry.track.id]
            if (id == null) entry else entry.copy(track = entry.track.copy(id = id))
        })
    }

    val contents get() = QueueContents(entries, original, shuffle, context)
    val position get() = QueuePosition(index, positionMs, repeat, playKey)

    companion object {
        val empty = QueueSnapshot(emptyList(), emptyList(), -1, 0, false, PlaybackRepeat.OFF)
    }
}

internal const val QUEUE_FILE_VERSION = 1

internal data class QueueContents(
    val entries: List<QueueEntry>,
    val original: List<Int>,
    val shuffle: Boolean,
    val context: PlayContext? = null,
) {
    fun withPosition(saved: QueuePosition?): QueueSnapshot {
        val index = saved?.index?.takeIf { it in entries.indices }
        return QueueSnapshot(
            entries, original, index ?: if (entries.isEmpty()) -1 else 0,
            if (index != null) saved.positionMs else 0,
            shuffle, saved?.repeat ?: PlaybackRepeat.OFF, context, saved?.playKey?.takeIf { index != null },
        )
    }

    fun encode(revision: String): String = JSONObject()
        .put("version", QUEUE_FILE_VERSION)
        .put("revision", revision)
        .put("entries", JSONArray(entries.map { (slot, track) ->
            JSONObject()
                .put("slot", slot)
                .put("id", track.id)
                .put("title", track.title)
                .put("artist", track.artist)
                .put("album", track.album)
                .put("albumId", track.albumId)
                .put("artistId", track.artistId)
                .put("durationMs", track.durationMs)
                .put("extension", track.extension)
        }))
        .put("original", JSONArray(original))
        .put("shuffle", shuffle)
        .put("context", context?.encode())
        .toString()

    companion object {
        fun decode(json: JSONObject): QueueContents = with(json) {
            val queue = getJSONArray("entries")
            require(queue.length() <= MAX_QUEUE_TRACKS)
            val entries = List(queue.length()) { i ->
                with(queue.getJSONObject(i)) {
                    val track = PlaybackTrack(
                        getString("id"), getString("title"), getString("artist"), getString("album"),
                        getString("albumId"), getLong("durationMs"), getString("extension"),
                        optString("artistId").takeIf(String::isNotBlank),
                    )
                    QueueEntry(getInt("slot"), track)
                }
            }
            val slots = entries.map(QueueEntry::slot).toSet()
            require(slots.size == entries.size && slots.all { it in 0 until Int.MAX_VALUE })
            val savedOrder = getJSONArray("original")
            val original = List(savedOrder.length(), savedOrder::getInt)
            val shuffle = getBoolean("shuffle")
            require(if (shuffle) original.size == slots.size && original.toSet() == slots else original.isEmpty())
            QueueContents(entries, original, shuffle, PlayContext.decode(optJSONObject("context")))
        }
    }
}

internal data class QueuePosition(
    val index: Int, val positionMs: Long, val repeat: PlaybackRepeat, val playKey: PlayKey? = null,
) {
    fun encode(revision: String): String = JSONObject()
        .put("version", QUEUE_FILE_VERSION)
        .put("revision", revision)
        .put("index", index)
        .put("positionMs", positionMs)
        .put("repeat", repeat.name)
        .put("playKey", playKey?.encode())
        .toString()

    companion object {
        fun decode(json: JSONObject) = QueuePosition(
            json.getInt("index"), json.getLong("positionMs").coerceAtLeast(0),
            PlaybackRepeat.valueOf(json.getString("repeat")), PlayKey.decode(json.optJSONObject("playKey")),
        )
    }
}

/** Queue edits can save immediately. Position alone is sampled every ten seconds. */
internal class QueueCheckpoint(private var saved: QueueSnapshot) {
    private var sampledAt: Long? = null

    fun update(snapshot: QueueSnapshot, playing: Boolean, forcePosition: Boolean, now: Long): QueueSnapshot? {
        val previous = saved.entries.getOrNull(saved.index)?.slot
        val current = snapshot.entries.getOrNull(snapshot.index)?.slot
        val due = sampledAt?.let { now - it >= 10_000 } ?: true
        val sample = !playing || forcePosition || previous != current || due
        val next = if (sample) snapshot else snapshot.copy(positionMs = saved.positionMs)
        if (sample) sampledAt = now
        if (next == saved) return null
        saved = next
        return next
    }
}
