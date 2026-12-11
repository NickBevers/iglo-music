package com.nickbevers.iglomusic.library.model

import org.json.JSONObject

data class SearchResult(
    val artists: List<Artist>,
    val albums: List<Album>,
    val tracks: List<Track>,
) {
    companion object {
        fun fromJson(json: JSONObject): SearchResult = SearchResult(
            artists = json.array("artists").objects(Artist::fromJson),
            albums = json.array("albums").objects(Album::fromJson),
            tracks = json.array("tracks").objects(Track::fromJson),
        )
    }
}
