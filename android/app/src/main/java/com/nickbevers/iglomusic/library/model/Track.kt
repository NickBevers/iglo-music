package com.nickbevers.iglomusic.library.model

import java.time.Instant
import java.time.format.DateTimeParseException
import org.json.JSONObject

data class Track(
    val id: String,
    val path: String,
    val title: String,
    val artist: String,
    val albumArtist: String,
    val album: String,
    val albumId: String,
    val artistId: String,
    val genres: List<String>,
    val number: Int,
    val disc: Int,
    val year: Int,
    val duration: Double,
    val cover: Boolean,
    val bpm: Double,
    val size: Long? = null,
    val added: Instant? = null,
) {
    companion object {
        fun fromJson(json: JSONObject): Track = Track(
            id = json.nonEmptyText("id"),
            path = json.text("path"),
            title = json.text("title"),
            artist = json.text("artist"),
            albumArtist = json.text("albumArtist"),
            album = json.text("album"),
            albumId = json.text("albumId"),
            artistId = json.text("artistId"),
            genres = json.strings("genres"),
            number = json.optionalInt("number") ?: 0,
            disc = json.optionalInt("disc") ?: 0,
            year = json.optionalInt("year") ?: 0,
            duration = json.decimal("duration"),
            cover = json.optionalFlag("cover") ?: false,
            bpm = json.optionalDecimal("bpm") ?: 0.0,
            size = json.optionalLong("size")?.takeIf { it > 0 },
            added = json.optionalText("added")?.let(::parseAdded),
        )
    }
}

private fun parseAdded(value: String): Instant? = try {
    Instant.parse(value)
} catch (_: DateTimeParseException) {
    null
}
