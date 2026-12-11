package com.nickbevers.iglomusic.library.model

import org.json.JSONObject

data class Playlist(
    val name: String,
    val tracks: List<Track>,
    val count: Int,
    val missing: Int,
) {
    companion object {
        fun fromJson(json: JSONObject): Playlist = Playlist(
            name = json.nonEmptyText("name"),
            tracks = json.optionalArray("tracks").objects(Track::fromJson),
            count = json.integer("count"),
            missing = json.optionalInt("missing") ?: 0,
        )
    }
}
