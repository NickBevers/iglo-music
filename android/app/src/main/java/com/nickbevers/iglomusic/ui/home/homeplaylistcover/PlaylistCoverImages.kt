package com.nickbevers.iglomusic.ui.home.homeplaylistcover

internal suspend fun <T : Any> playlistCoverImages(
    candidates: List<String>,
    load: suspend (String) -> T?,
): List<T> {
    val loaded = mutableListOf<T>()
    for (albumId in candidates) {
        load(albumId)?.let(loaded::add)
        if (loaded.size == 4) return loaded
    }
    return loaded.take(1)
}
