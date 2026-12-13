package com.nickbevers.iglomusic.offline.db

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaylistArtworkQueryTest {
    @Test
    fun artworkTracksSkipUnavailableSongsAndKeepThePlaylistOrder() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, OfflineDatabase::class.java).build()
        try {
            val playlists = database.playlists()
            playlists.upsert(PlaylistEntity("mix", "share", "Mix", null, false, false, false, null, 0))

            val first = PlaylistEntryEntity(
                "mix", 0, "first", "Song", "Artist", "Album", "album", 90.0, "flac",
                unavailable = false, number = 1, albumArtist = null, disc = null,
            )
            playlists.insertEntries(listOf(
                first.copy(position = 2, trackId = "last"),
                first.copy(position = 1, trackId = "unavailable", unavailable = true),
                first.copy(position = 0, trackId = "remote-copy", remote = true),
                first,
            ))

            assertEquals("first,last", playlists.observePreviews().first().single().artworkTrackIds)
        } finally {
            database.close()
        }
    }
}
