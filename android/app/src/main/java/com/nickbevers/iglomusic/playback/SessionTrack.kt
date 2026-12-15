package com.nickbevers.iglomusic.playback

import com.nickbevers.iglomusic.offline.phone.isPhoneId
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import com.nickbevers.iglomusic.offline.requireSafeFileId

internal const val EXTRA_SHUFFLE = "iglo.shuffle"
internal const val EXTRA_STOPPED = "iglo.stopped"
internal const val EXTRA_SKIPPED = "iglo.skipped"
internal const val EXTRA_ALBUM_ID = "iglo.albumId"
private const val EXTRA_ARTIST_ID = "iglo.artistId"
private const val EXTRA_DURATION = "iglo.durationMs"
private const val EXTRA_EXTENSION = "iglo.extension"
private const val EXTRA_SLOT = "iglo.slot"

internal fun MediaItem.queueSlot(): Int = mediaMetadata.extras?.getInt(EXTRA_SLOT) ?: 0

internal fun MediaItem.playbackTrack(): PlaybackTrack = with(mediaMetadata) {
    PlaybackTrack(
        mediaId,
        title?.toString().orEmpty(),
        artist?.toString().orEmpty(),
        albumTitle?.toString().orEmpty(),
        extras?.getString(EXTRA_ALBUM_ID).orEmpty(),
        extras?.getLong(EXTRA_DURATION) ?: 0,
        extras?.getString(EXTRA_EXTENSION).orEmpty(),
        extras?.getString(EXTRA_ARTIST_ID),
    )
}

private fun PlaybackTrack.source() = SourceTrack(id, extension.ifBlank { "unknown" })

internal fun PlaybackTrack.validateSource() {
    source().uri()
    if (albumId.isNotEmpty() && !albumId.isPhoneId()) requireSafeFileId(albumId)
}

@UnstableApi
internal fun PlaybackTrack.mediaItem(slot: Int): MediaItem {
    validateSource()
    return MediaItem.Builder()
        .setMediaId(id)
        .setUri(source().uri().toString())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setExtras(Bundle().apply {
                    putString(EXTRA_ALBUM_ID, albumId)
                    artistId?.let { putString(EXTRA_ARTIST_ID, it) }
                    putLong(EXTRA_DURATION, durationMs)
                    putString(EXTRA_EXTENSION, extension)
                    putInt(EXTRA_SLOT, slot)
                })
                .build(),
        ).build()
}
