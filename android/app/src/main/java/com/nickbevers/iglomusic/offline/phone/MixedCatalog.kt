package com.nickbevers.iglomusic.offline.phone

import com.nickbevers.iglomusic.library.LibraryCatalog
import com.nickbevers.iglomusic.library.foldForSearch
import com.nickbevers.iglomusic.library.model.Album
import com.nickbevers.iglomusic.library.model.Artist
import com.nickbevers.iglomusic.library.model.SearchResult
import com.nickbevers.iglomusic.library.model.Track

internal suspend fun LibraryCatalog?.withPhone(phone: LibraryCatalog, onlyPhone: Boolean = false): LibraryCatalog =
    if (this == null || onlyPhone) phone else if (phone.tracks().isEmpty()) this else MixedCatalog(this, phone)

private class MixedCatalog(private val library: LibraryCatalog, private val phone: LibraryCatalog) : LibraryCatalog {
    private fun source(id: String) = if (id.isPhoneId()) phone else library
    override suspend fun artist(id: String) = source(id).artist(id)
    override suspend fun artistTracks(id: String) = source(id).artistTracks(id)
    override suspend fun album(id: String) = source(id).album(id)
    override suspend fun findGenre(id: String) = source(id).findGenre(id)
    override suspend fun genreTracks(id: String) = source(id).genreTracks(id)

    override suspend fun artists() = (library.artists() + phone.artists()).ordered(Artist::name)
    override suspend fun albums() = (library.albums() + phone.albums()).ordered(Album::name)
    override suspend fun genres() = (library.genres() + phone.genres()).ordered { it.name }
    override suspend fun tracks() = (library.tracks() + phone.tracks()).ordered(Track::title)

    override suspend fun search(query: String): SearchResult {
        val a = library.search(query)
        val b = phone.search(query)
        return SearchResult(
            (a.artists + b.artists).ordered(Artist::name),
            (a.albums + b.albums).ordered(Album::name),
            (a.tracks + b.tracks).ordered(Track::title),
        )
    }

    private fun <T> List<T>.ordered(name: (T) -> String) =
        map { name(it).foldForSearch().removePrefix("the ") to it }.sortedBy { it.first }.map { it.second }
}
