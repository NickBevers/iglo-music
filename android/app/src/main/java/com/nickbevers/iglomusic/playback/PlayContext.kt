package com.nickbevers.iglomusic.playback

import org.json.JSONObject

enum class PlayContextKind { ALBUM, PLAYLIST, ARTIST, SONGS }

data class PlayContext(val kind: PlayContextKind, val id: String? = null) {
    internal fun encode(): JSONObject = JSONObject().put("kind", kind.name).put("id", id)

    companion object {
        internal fun decode(json: JSONObject?): PlayContext? {
            val kind = PlayContextKind.entries.find { it.name == json?.optString("kind") } ?: return null
            return PlayContext(kind, json?.opt("id") as? String)
        }
    }
}

enum class PlayOutput { PHONE, PI }

data class PlayKey(val id: String, val playedAt: Long, val output: PlayOutput, val listenedMs: Long = 0) {
    internal fun encode(): JSONObject = JSONObject().put("id", id).put("playedAt", playedAt).put("output", output.name).put("listenedMs", listenedMs)

    companion object {
        internal fun decode(json: JSONObject?): PlayKey? = json?.let {
            PlayKey(it.getString("id"), it.getLong("playedAt"), PlayOutput.valueOf(it.getString("output")), it.optLong("listenedMs"))
        }
    }
}
