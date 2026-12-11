package com.nickbevers.iglomusic.library.model

import org.json.JSONObject

data class Artist(
    val id: String,
    val name: String,
    val albums: Int,
    val tracks: Int,
) {
    companion object {
        fun fromJson(json: JSONObject): Artist = Artist(
            id = json.nonEmptyText("id"),
            name = json.nonEmptyText("name"),
            albums = json.integer("albums"),
            tracks = json.integer("tracks"),
        )
    }
}
