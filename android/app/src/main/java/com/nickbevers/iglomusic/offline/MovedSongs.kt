package com.nickbevers.iglomusic.offline

import com.nickbevers.iglomusic.offline.db.TrackEntity

private data class SongTags(
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String,
    val number: Int,
    val disc: Int,
    val extension: String,
)

internal fun TrackEntity.hasMoveTags(): Boolean = albumArtist != null && disc != null

private fun TrackEntity.songTags(): SongTags? {
    if (title.isBlank()) return null
    return SongTags(title, artist, album, albumArtist ?: return null, number, disc ?: return null, extension)
}

internal fun TrackEntity.sameSong(other: TrackEntity): Boolean =
    songTags()?.let { it == other.songTags() && sameDuration(other) } == true

private fun TrackEntity.sameDuration(other: TrackEntity): Boolean =
    maxOf(durationSec, other.durationSec) <= minOf(durationSec, other.durationSec) + 0.05

internal fun matchSongMoves(
    sources: List<TrackEntity>,
    candidates: List<TrackEntity>,
): List<Pair<TrackEntity, TrackEntity>> {
    val candidatesByTags = candidates.groupBy(TrackEntity::songTags)
    val pairs = mutableListOf<Pair<TrackEntity, TrackEntity>>()
    val sourceCounts = mutableMapOf<String, Int>()
    for (old in sources) {
        val tags = old.songTags() ?: continue
        val matches = candidatesByTags[tags].orEmpty().filter(old::sameDuration)
        for (match in matches) sourceCounts.merge(match.id, 1, Int::plus)
        matches.singleOrNull()?.let { pairs.add(old to it) }
    }
    return pairs.filter { (_, new) -> sourceCounts[new.id] == 1 }
}
