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
class PinCompletionQueryTest {
    @Test
    fun completionUsesAllLinkedTracksAndKeepsEmptyGroupPins() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, OfflineDatabase::class.java).build()
        try {
            val pins = database.pins()
            val album = PinEntity(PinKind.ALBUM, "album", "Album", null, 0, null)
            val artist = PinEntity(PinKind.ARTIST, "artist", "Artist", null, 0, null)
            val playlist = PinEntity(PinKind.PLAYLIST, "playlist", "Playlist", null, 0, null)
            val song = PinEntity(PinKind.SONG, "first", "Song", null, 0, null)
            for (pin in listOf(album, artist, playlist, song)) pins.upsert(pin)
            database.tracks().upsert(listOf("first", "second").map { id ->
                TrackEntity(id, id, "Artist", "Album", "album", 1, 10.0, "flac", null)
            })
            pins.insertTracks(listOf(
                PinTrackEntity(album.kind, album.key, "first", 0),
                PinTrackEntity(album.kind, album.key, "second", 1),
                PinTrackEntity(artist.kind, artist.key, "first", 0),
                PinTrackEntity(song.kind, song.key, "first", 0),
            ))
            database.downloads().upsert(DownloadEntity("first", DownloadState.DONE, updatedAt = 0))

            val partial = listOf(PinCompletion(album, false), PinCompletion(artist, true), PinCompletion(playlist, true))
            assertEquals(partial, pins.observeGroupCompletion().first())
            database.downloads().upsert(DownloadEntity("second", DownloadState.FAILED, updatedAt = 1))
            assertEquals(partial, pins.observeGroupCompletion().first())
            database.downloads().upsert(DownloadEntity("second", DownloadState.DONE, updatedAt = 2))
            assertEquals(partial.map { it.copy(complete = true) }, pins.observeGroupCompletion().first())
        } finally {
            database.close()
        }
    }
}
