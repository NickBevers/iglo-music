package com.nickbevers.iglomusic.library

import com.nickbevers.iglomusic.library.model.Playlist

sealed interface PlaylistWriteResult<out T> {
    data class Saved<T>(val value: T) : PlaylistWriteResult<T>
    data class Changed(val current: Playlist) : PlaylistWriteResult<Nothing>
    data object NameTaken : PlaylistWriteResult<Nothing>
    data object Missing : PlaylistWriteResult<Nothing>
}
