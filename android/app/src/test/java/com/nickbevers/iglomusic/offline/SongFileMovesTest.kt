package com.nickbevers.iglomusic.offline

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SongFileMovesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun recoveryRestoresTheOldNameWhenTheDatabaseDidNotCommit() = runBlocking {
        val files = OfflineFileStore(folder.root)
        val old = files.song("old", "flac").apply {
            parentFile?.mkdirs()
            writeText("audio")
        }
        SongFileMoves(files).move(listOf(SongFileMove("old", "new", "flac")))

        SongFileMoves(files).recover(oldTrackExists = { true }) { error("Move was not committed.") }

        assertEquals("audio", old.readText())
        assertFalse(files.song("new", "flac").exists())
    }

    @Test
    fun recoveryPublishesTheMoveWhenTheDatabaseCommitted() = runBlocking {
        val files = OfflineFileStore(folder.root)
        val old = files.song("old", "flac").apply {
            parentFile?.mkdirs()
            writeText("audio")
        }
        SongFileMoves(files).move(listOf(SongFileMove("old", "new", "flac")))
        var published = emptyMap<String, String>()

        SongFileMoves(files).recover(oldTrackExists = { false }) { published = it }

        assertEquals(mapOf("old" to "new"), published)
        assertFalse(old.exists())
        assertEquals("audio", files.song("new", "flac").readText())
        SongFileMoves(files).recover(oldTrackExists = { false }) { error("Move was already published.") }
    }
}
