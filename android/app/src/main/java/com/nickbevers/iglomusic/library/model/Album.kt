package com.nickbevers.iglomusic.library.model

import org.json.JSONObject

data class Album(
    val id: String,
    val name: String,
    val artist: String,
    val artistId: String,
    val year: Int,
    val genres: List<String>,
    val tracks: Int,
    val duration: Double,
    val cover: String?,
) {
    companion object {
        fun fromJson(json: JSONObject): Album = Album(
            id = json.nonEmptyText("id"),
            name = json.nonEmptyText("name"),
            artist = json.text("artist"),
            artistId = json.text("artistId"),
            year = json.optionalInt("year") ?: 0,
            genres = json.strings("genres"),
            tracks = json.integer("tracks"),
            duration = json.decimal("duration"),
            cover = json.optionalText("cover"),
        )
    }
}
