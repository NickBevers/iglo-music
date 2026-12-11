package com.nickbevers.iglomusic.library.model

import org.json.JSONObject

data class ArtistView(
    val id: String,
    val name: String,
    val albums: Int,
    val tracks: Int,
    val albumList: List<Album>,
) {
    companion object {
        fun fromJson(json: JSONObject): ArtistView = with(Artist.fromJson(json)) {
            ArtistView(id, name, albums, tracks, json.array("albumList").objects(Album::fromJson))
        }
    }
}
