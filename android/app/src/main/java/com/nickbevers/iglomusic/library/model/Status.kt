package com.nickbevers.iglomusic.library.model

import org.json.JSONObject

data class Status(
    val tracks: Int,
    val albums: Int,
    val artists: Int,
    val genres: Int,
    val scanning: Boolean,
    val scanned: String?,
    val error: String?,
) {
    companion object {
        fun fromJson(json: JSONObject): Status = Status(
            tracks = json.integer("tracks"),
            albums = json.integer("albums"),
            artists = json.integer("artists"),
            genres = json.integer("genres"),
            scanning = json.flag("scanning"),
            scanned = json.optionalText("scanned"),
            error = json.optionalText("error"),
        )
    }
}
