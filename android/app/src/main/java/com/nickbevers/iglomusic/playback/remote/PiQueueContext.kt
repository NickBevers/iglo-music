package com.nickbevers.iglomusic.playback.remote

import android.content.SharedPreferences
import com.nickbevers.iglomusic.connection.PlayerOrigin
import com.nickbevers.iglomusic.playback.PlayContext
import com.nickbevers.iglomusic.playback.PlayKey
import java.security.MessageDigest
import java.util.Base64
import org.json.JSONObject

internal class PiQueueContext(
    private val read: (String) -> String?,
    private val write: (String, String?) -> Unit,
) {
    constructor(preferences: SharedPreferences) : this(
        { key -> preferences.getString(key, null) },
        { key, value -> preferences.edit().putString(key, value).apply() },
    )

    data class Saved(
        val context: PlayContext?,
        val playKey: PlayKey? = null,
        val trackId: String? = null,
        val index: Int = -1,
        val positionMs: Long = 0,
    )

    fun load(origin: PlayerOrigin, ids: List<String>): Saved? {
        val saved = read(origin.url)?.let(::JSONObject) ?: return null
        if (saved.optString("queue") != signature(ids)) return null
        return Saved(
            PlayContext.decode(saved.optJSONObject("context")), PlayKey.decode(saved.optJSONObject("playKey")),
            saved.opt("trackId") as? String, saved.optInt("index", -1), saved.optLong("positionMs"),
        )
    }

    fun save(origin: PlayerOrigin, ids: List<String>, saved: Saved) {
        val value = if ((saved.context == null && saved.playKey == null) || ids.isEmpty()) null
        else JSONObject()
            .put("context", saved.context?.encode())
            .put("playKey", saved.playKey?.encode())
            .put("trackId", saved.trackId)
            .put("index", saved.index)
            .put("positionMs", saved.positionMs)
            .put("queue", signature(ids)).toString()
        write(origin.url, value)
    }

    private fun signature(ids: List<String>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        for (id in ids.sorted()) {
            digest.update(id.toByteArray(Charsets.UTF_8))
            digest.update(0)
        }
        return Base64.getEncoder().encodeToString(digest.digest())
    }
}
