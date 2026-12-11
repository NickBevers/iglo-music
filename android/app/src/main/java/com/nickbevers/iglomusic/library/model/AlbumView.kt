package com.nickbevers.iglomusic.library.model

import org.json.JSONObject

data class AlbumView(
    val id: String,
    val name: String,
    val artist: String,
    val artistId: String,
    val year: Int,
    val genres: List<String>,
    val tracks: Int,
    val duration: Double,
    val cover: String?,
    val trackList: List<Track>,
) {
    companion object {
        fun fromJson(json: JSONObject): AlbumView = with(Album.fromJson(json)) {
            AlbumView(
                id = id,
                name = name,
                artist = artist,
                artistId = artistId,
                year = year,
                genres = genres,
                tracks = tracks,
                duration = duration,
                cover = cover,
                trackList = json.array("trackList").objects(Track::fromJson),
            )
        }
    }
}
