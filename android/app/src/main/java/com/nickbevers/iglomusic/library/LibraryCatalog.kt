package com.nickbevers.iglomusic.library

import com.nickbevers.iglomusic.library.model.Album
import com.nickbevers.iglomusic.library.model.AlbumView
import com.nickbevers.iglomusic.library.model.Artist
import com.nickbevers.iglomusic.library.model.ArtistView
import com.nickbevers.iglomusic.library.model.Genre
import com.nickbevers.iglomusic.library.model.GenreView
import com.nickbevers.iglomusic.library.model.SearchResult
import com.nickbevers.iglomusic.library.model.Track

interface LibraryCatalog {
    suspend fun tracks(): List<Track>
    suspend fun artists(): List<Artist>
    suspend fun artist(id: String): ArtistView?
    suspend fun artistTracks(id: String): List<Track>
    suspend fun albums(): List<Album>
    suspend fun album(id: String): AlbumView?
    suspend fun genres(): List<Genre>
    suspend fun findGenre(id: String): GenreView?
    suspend fun genreTracks(id: String): List<Track>
    suspend fun search(query: String): SearchResult
}
