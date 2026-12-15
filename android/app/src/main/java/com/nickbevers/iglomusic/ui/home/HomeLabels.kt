package com.nickbevers.iglomusic.ui.home

import androidx.annotation.StringRes
import com.nickbevers.iglomusic.R

@get:StringRes
internal val HomeSection.label: Int get() = when (this) {
    HomeSection.QUICK_PICKS -> R.string.home_quick_picks
    HomeSection.JUMP_BACK_IN -> R.string.home_jump_back_in
    HomeSection.MOST_PLAYED -> R.string.home_most_played
    HomeSection.PLAYLISTS -> R.string.home_your_playlists
    HomeSection.RECENTLY_ADDED -> R.string.home_recently_added
    HomeSection.REDISCOVER -> R.string.home_rediscover
    HomeSection.AVAILABLE -> R.string.library_songs
    HomeSection.DOWNLOADED -> R.string.home_downloaded
    HomeSection.ALBUMS -> R.string.library_albums
    HomeSection.ARTISTS -> R.string.library_artists
}

@get:StringRes
internal val HomeKind.label: Int get() = when (this) {
    HomeKind.ALBUM -> R.string.home_album
    HomeKind.PLAYLIST -> R.string.home_playlist
    HomeKind.ARTIST -> R.string.home_artist
    HomeKind.SONG -> R.string.home_song
}

internal fun homeItemLabel(title: String, artist: String?, kind: String): String =
    listOfNotNull(title, artist?.takeIf { it.isNotBlank() }, kind).joinToString(", ")
