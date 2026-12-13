package com.nickbevers.iglomusic.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.json.JSONObject
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class QueueSnapshotTest {
    @get:Rule val folder = TemporaryFolder()

    private val first = QueueEntry(4, PlaybackTrack("a", "Song", "Artist", "Album", "album", 99_000, "flac"))
    private val duplicate = first.copy(slot = 2)
    private val saved = QueueSnapshot(listOf(first, duplicate), listOf(2, 4), 0, 19_000, true, PlaybackRepeat.ONE)

    @Test
    fun atomicFileRoundTripRestoresPausedWithMetadataAndBothOrders() {
        val file = folder.root.resolve("queue.json")
        val disk = QueueFile(file)
        assertEquals(QueueSnapshot.empty, disk.read())
        val withArtist = saved.copy(entries = listOf(first.copy(track = first.track.copy(artistId = "artist")), duplicate))
        disk.write(withArtist)
        val restored = QueueFile(file).read()
        assertEquals(withArtist, restored)
        assertEquals(setOf("queue.json", "queue-position.json"), folder.root.list()?.toSet())

        val player = FakePlayer()
        restored.restorePaused(player::pause, player::setQueue, { player.repeat = it })
        assertFalse(player.playing)
        assertEquals(withArtist.entries, player.queue)
        assertEquals(0, player.index)
        assertEquals(19_000L, player.positionMs)
        assertEquals(PlaybackRepeat.ONE, player.repeat)

        val order = QueueOrder()
        order.restore(restored.shuffle, restored.original, restored.entries.map(QueueEntry::slot))
        assertEquals(listOf(2, 4), order.setShuffle(listOf(4, 2), 0, false))

        disk.write(QueueSnapshot.empty)
        assertEquals(QueueSnapshot.empty, disk.read())
        assertEquals(setOf("queue.json", "queue-position.json"), folder.root.list()?.toSet())
    }

    @Test
    fun contextAndTheCurrentPlaySurviveAStoreRestart() = runBlocking {
        val file = folder.root.resolve("queue.json")
        val withContext = saved.copy(
            context = PlayContext(PlayContextKind.PLAYLIST, "mix"),
            playKey = PlayKey("event", 500L, PlayOutput.PI),
        )
        QueueFile(file).write(withContext)
        val scope = CoroutineScope(SupervisorJob())
        try {
            assertEquals(withContext, QueueStore(file, scope).load())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun movedIdsAreWrittenToTheSavedQueueWithoutChangingItsOrderOrPosition() = runBlocking {
        val file = folder.root.resolve("queue.json")
        QueueFile(file).write(saved)
        val scope = CoroutineScope(SupervisorJob())
        try {
            val store = QueueStore(file, scope)
            var published = emptyMap<String, String>()
            store.onTracksRemapped = { published = it }
            val mapping = mapOf("a" to "new")

            store.remapTracks(mapping)

            val expected = saved.copy(entries = saved.entries.map {
                it.copy(track = it.track.copy(id = "new"))
            })
            assertEquals(expected, QueueFile(file).read())
            assertEquals(expected, store.load())
            assertEquals(mapping, published)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun checkpointsWriteOnlyChangesAndThrottlePlayingPositions() {
        val checkpoint = QueueCheckpoint(saved)
        assertNull(checkpoint.update(saved, playing = false, forcePosition = false, now = 0))

        val advanced = saved.copy(positionMs = 22_000)
        assertNull(checkpoint.update(advanced, playing = true, forcePosition = false, now = 9_999))
        val edited = advanced.copy(repeat = PlaybackRepeat.ALL)
        assertEquals(edited.copy(positionMs = 19_000), checkpoint.update(edited, true, false, 9_999))
        assertEquals(edited, checkpoint.update(edited, true, false, 10_000))
        assertNull(checkpoint.update(edited, true, false, 10_001))

        val paused = edited.copy(positionMs = 22_500)
        assertEquals(paused, checkpoint.update(paused, false, true, 10_500))
        val changedTrack = paused.copy(index = 1, positionMs = 0)
        assertEquals(changedTrack, checkpoint.update(changedTrack, true, false, 11_000))
        val stopped = changedTrack.copy(positionMs = 500)
        assertEquals(stopped, checkpoint.update(stopped, false, true, 11_500))
        assertEquals(QueueSnapshot.empty, checkpoint.update(QueueSnapshot.empty, false, false, 11_600))
        assertNull(checkpoint.update(QueueSnapshot.empty, false, true, 11_601))
    }

    @Test
    fun positionAndRepeatCheckpointsOnlyRewriteTheSmallFile() {
        val file = folder.root.resolve("queue.json")
        val position = folder.root.resolve("queue-position.json")
        val disk = QueueFile(file)
        disk.write(saved)
        val oldTime = FileTime.fromMillis(10_000)
        Files.setLastModifiedTime(file.toPath(), oldTime)
        val updated = saved.copy(index = 1, positionMs = 42_000, repeat = PlaybackRepeat.ALL)
        disk.write(updated)
        assertEquals(oldTime, Files.getLastModifiedTime(file.toPath()))
        assertEquals(updated, QueueFile(file).read())

        Files.setLastModifiedTime(position.toPath(), oldTime)
        disk.write(updated)
        assertEquals(oldTime, Files.getLastModifiedTime(position.toPath()))
    }

    @Test
    fun missingOrOlderPositionFallsBackToTheFirstTrack() {
        val file = folder.root.resolve("queue.json")
        val position = folder.root.resolve("queue-position.json")
        val disk = QueueFile(file)
        disk.write(saved)
        val oldPosition = position.readText()
        position.delete()
        assertEquals(saved.contents.withPosition(null), QueueFile(file).read())

        val changed = saved.copy(entries = listOf(duplicate), original = listOf(2))
        disk.write(changed)
        position.writeText(oldPosition)
        assertEquals(changed.contents.withPosition(null), QueueFile(file).read())
        file.delete()
        assertEquals(QueueSnapshot.empty, QueueFile(file).read())
    }

    @Test
    fun unknownVersionsAreIgnoredAndLoggedForBothFiles() {
        val file = folder.root.resolve("queue.json")
        val position = folder.root.resolve("queue-position.json")
        val logs = mutableListOf<String>()
        val disk = QueueFile(file) { logs.add(it) }
        disk.write(saved)
        assertEquals(QUEUE_FILE_VERSION, JSONObject(file.readText()).getInt("version"))
        assertEquals(QUEUE_FILE_VERSION, JSONObject(position.readText()).getInt("version"))

        position.writeText(JSONObject(position.readText()).put("version", 72).toString())
        assertEquals(saved.contents.withPosition(null), disk.read())
        assertTrue(logs.single().contains("queue-position.json"))

        file.writeText(JSONObject(file.readText()).put("version", 72).toString())
        assertEquals(QueueSnapshot.empty, disk.read())
        assertTrue(logs.any { it.contains("queue.json") })
    }

    @Test
    fun restoresTheOriginalSingleFileAndMigratesOnChange() {
        val file = folder.root.resolve("queue.json")
        file.writeText(JSONObject(saved.contents.encode("unused")).apply {
            remove("version")
            remove("revision")
            remove("context")
            put("index", saved.index)
            put("positionMs", saved.positionMs)
            put("repeat", saved.repeat.name)
        }.toString())
        val disk = QueueFile(file)
        assertEquals(saved, disk.read())
        assertNull(disk.read().context)
        val advanced = saved.copy(positionMs = 20_000)
        disk.write(advanced)
        assertEquals(advanced, QueueFile(file).read())
        assertEquals(QUEUE_FILE_VERSION, JSONObject(file.readText()).getInt("version"))
    }

    private class FakePlayer {
        var playing = true
        var queue = emptyList<QueueEntry>()
        var index = -1
        var positionMs = 0L
        var repeat = PlaybackRepeat.OFF

        fun pause() { playing = false }

        fun setQueue(entries: List<QueueEntry>, index: Int, positionMs: Long) {
            check(!playing)
            queue = entries
            this.index = index
            this.positionMs = positionMs
        }
    }
}
