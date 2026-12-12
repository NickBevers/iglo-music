package com.nickbevers.iglomusic.library.model

import org.json.JSONObject

data class Playlist(
    val name: String,
    val tracks: List<Track>,
    val count: Int,
    val missing: Int,
    val id: String? = null,
    val version: String? = null,
    val unavailable: List<UnavailablePlaylistEntry> = emptyList(),
) {
    companion object {
        fun fromJson(json: JSONObject): Playlist = Playlist(
            name = json.nonEmptyText("name"),
            tracks = json.optionalArray("tracks").objects(Track::fromJson),
            count = json.integer("count"),
            missing = json.optionalInt("missing") ?: 0,
            id = json.optionalText("id"),
            version = json.optionalText("version"),
            unavailable = json.optionalArray("unavailable").objects(UnavailablePlaylistEntry::fromJson),
        )
    }
}

data class UnavailablePlaylistEntry(
    val position: Int,
    val id: String,
    val title: String,
    val artist: String,
    val duration: Double,
) {
    companion object {
        internal fun fromJson(json: JSONObject) = UnavailablePlaylistEntry(
            json.integer("position"),
            json.nonEmptyText("id"),
            json.optionalText("title").orEmpty(),
            json.optionalText("artist").orEmpty(),
            json.optionalDecimal("duration") ?: 0.0,
        )
    }
}
