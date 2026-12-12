package com.nickbevers.iglomusic.offline.playlists

import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.library.model.Playlist
import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.offline.db.PlaylistEntryEntity
import com.nickbevers.iglomusic.offline.db.TrackEntity
import com.nickbevers.iglomusic.offline.primaryGenre
import com.nickbevers.iglomusic.offline.releaseYear
import com.nickbevers.iglomusic.offline.requireSafeFileId
import com.nickbevers.iglomusic.offline.songExtension
import com.nickbevers.iglomusic.playback.PlaybackTrack

internal fun Track.playlistEntry(localId: String, position: Int, remote: Boolean = false): PlaylistEntryEntity =
    PlaylistEntryEntity(
        localId, position, id, title, artist, album, albumId, duration, songExtension(path),
        unavailable = false, number, albumArtist, disc, remote,
    )

internal fun Playlist.entries(localId: String, remote: Boolean = false): List<PlaylistEntryEntity> {
    val positions = unavailable.associateBy { it.position }
    val count = tracks.size + unavailable.size
    if (positions.size != unavailable.size || positions.keys.any { it !in 0 until count }) {
        throw LibraryError.NotALibrary()
    }
    val available = tracks.iterator()
    return List(count) { position ->
        val entry = positions[position]
        if (entry == null) available.next().playlistEntry(localId, position, remote)
        else PlaylistEntryEntity(
            localId, position, entry.id, entry.title, entry.artist, "", "", entry.duration, "",
            unavailable = true, 0, null, null, remote,
        )
    }
}

internal data class PlaylistTrackTags(val size: Long?, val genre: String?, val year: Int?) {
    constructor(track: Track, previousSize: Long?) : this(track.size ?: previousSize, track.primaryGenre, track.releaseYear)
}

internal fun PlaylistEntryEntity.downloadTrack(): TrackEntity {
    requireSafeFileId(trackId)
    if (albumId.isNotEmpty()) requireSafeFileId(albumId)
    return TrackEntity(
        trackId, title, artist, album, albumId, number, durationSec, extension, size = null, albumArtist, disc,
    )
}

internal fun PlaybackTrack.playlistEntry(localId: String, metadata: TrackEntity?): PlaylistEntryEntity =
    PlaylistEntryEntity(
        localId, 0, id, title, artist, album, albumId, durationMs / 1000.0, extension,
        unavailable = false, number = metadata?.number ?: 0, albumArtist = metadata?.albumArtist, disc = metadata?.disc,
    )

internal fun PlaylistEntryEntity.playbackTrack(): PlaybackTrack? =
    if (unavailable) null else PlaybackTrack(trackId, title, artist, album, albumId, (durationSec * 1000).toLong(), extension)

internal fun List<PlaylistEntryEntity>.keepEntryIds(previous: List<PlaylistEntryEntity>): List<PlaylistEntryEntity> {
    val byTrack = previous.groupBy { it.trackId }.mapValues { (_, entries) -> ArrayDeque(entries) }
    return map { entry ->
        byTrack[entry.trackId]?.removeFirstOrNull()?.let { entry.copy(entryId = it.entryId) } ?: entry
    }
}
