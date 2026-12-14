package com.nickbevers.iglomusic.library.model

import org.json.JSONObject

data class Genre(
    val id: String,
    val name: String,
    val albums: Int,
    val tracks: Int,
    val coverAlbumId: String? = null,
) {
    companion object {
        fun fromJson(json: JSONObject): Genre = Genre(
            id = json.nonEmptyText("id"),
            name = json.nonEmptyText("name"),
            albums = json.integer("albums"),
            tracks = json.integer("tracks"),
        )
    }
}
