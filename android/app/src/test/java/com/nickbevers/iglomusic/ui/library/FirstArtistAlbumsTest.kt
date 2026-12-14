package com.nickbevers.iglomusic.ui.library

import com.nickbevers.iglomusic.library.model.Album
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FirstArtistAlbumsTest {
    @Test
    fun firstAlbumMatchesNewestYearThenCatalogOrder() {
        val albums = listOf(
            album("first", "artist", 2024, cover = null),
            album("older", "artist", 2020),
            album("same-year", "artist", 2024),
            album("second-artist", "other", 2018),
        )

        val firstAlbums = firstAlbumsByArtist(albums)

        assertEquals(albums[0], firstAlbums["artist"])
        assertEquals(albums[3], firstAlbums["other"])
        assertNull(firstAlbums["missing"])
    }

    private fun album(id: String, artistId: String, year: Int, cover: String? = "track") =
        Album(id, id, artistId, artistId, year, emptyList(), 1, 180.0, cover)
}
