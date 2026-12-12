package com.nickbevers.iglomusic.offline.download

import com.nickbevers.iglomusic.library.FakeLibrary
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.STATUS_JSON
import com.nickbevers.iglomusic.offline.FakeOfflineStorage
import com.nickbevers.iglomusic.offline.OfflineFileStore
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.offline.db.DownloadProgress
import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.secure.FakeTokenStore
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadEngineTest {
    @get:Rule val folder = TemporaryFolder()

    private val storage = FakeOfflineStorage()
    private val files by lazy { OfflineFileStore(folder.root) }
    private val requests = LinkedBlockingQueue<Request>()
    private val part get() = files.partialSong("one", "flac")
    private val final get() = files.song("one", "flac")
    private val content = "full song".toByteArray()

    @Test
    fun downloadsSongThenBothCovers() = exercise(
        serve = { request -> request.song(200, content) },
    ) { _, engine ->
        val progress = mutableListOf<DownloadProgress>()
        assertEquals(DownloadEngine.Outcome.FINISHED, engine.run { progress += it })
        assertDone(content, MODIFIED)
        assertEquals(DownloadProgress(0, 1), progress.first())
        assertEquals(DownloadProgress(1, 1), progress.last())
        assertEquals(
            listOf("/api/tracks/one/file", "/api/albums/album/cover?size=320", "/api/albums/album/cover?size=600"),
            requests.map { it.path },
        )
        assertTrue(requests.all { it.authorization == "Bearer test-token" })
        assertNull(requests.first().range)
        for (size in listOf(320, 600)) {
            assertEquals(DownloadState.DONE, storage.coverRows.getValue("album" to size).state)
            assertArrayEquals(COVER, files.cover("album", size).readBytes())
        }
    }

    @Test
    fun downloadsEvenWhenForegroundStartIsDenied() = exercise(
        serve = { it.song(200, content) },
    ) { _, engine ->
        var attempts = 0
        assertEquals(DownloadEngine.Outcome.FINISHED, engine.run {
            attempts++
            throw IllegalStateException("Foreground service start denied.")
        })
        assertEquals(1, attempts)
        assertDone(content, MODIFIED)
        assertTrue(storage.coverRows.values.all { it.state == DownloadState.DONE })
    }

    @Test
    fun collectsFilesLeftAfterTheirRowsWereRemoved() = exercise(
        serve = { it.song(200, content) },
    ) { repo, engine ->
        val orphanFiles = listOf(
            files.song("removed", "flac").save(),
            files.partialSong("removed", "flac").save(),
            files.cover("removed", 320).save(),
        )
        repo.unpin(PinKind.ALBUM, "album")

        assertEquals(DownloadEngine.Outcome.FINISHED, engine.run())
        assertTrue(orphanFiles.none(File::exists))
        assertEquals(0L, files.spaceUsed())
        assertTrue(requests.isEmpty())
    }

    @Test
    fun collectsOldExtensionsAndFilesThatDoNotMatchTheirDownloadState() = exercise(
        tracks = listOf("one", "two"),
        serve = { it.reply(502, "<html>Error</html>", "text/html") },
    ) { _, engine ->
        val oldFiles = listOf(
            files.song("one", "mp3").save(),
            files.partialSong("one", "mp3").save(),
            final.save(),
            files.partialSong("two", "flac").save(),
            files.cover("album", 320).resolveSibling("album-320.jpg.part").save(),
        )
        val saved = files.song("two", "flac").save()
        val cover = files.cover("album", 320).save()
        storage.downloads().update(storage.downloadRows.getValue("two").copy(state = DownloadState.DONE))
        savePartial(content.copyOf(4))

        assertEquals(DownloadEngine.Outcome.RETRY, engine.run())
        assertTrue(oldFiles.none(File::exists))
        assertArrayEquals(content.copyOf(4), part.readBytes())
        assertTrue(saved.exists())
        assertTrue(cover.exists())
        assertResumeRequest()
    }

    @Test
    fun progressCountsOnlySongsInThisRun() = exercise(
        tracks = listOf("old", "one", "two"),
        serve = { it.song(200, content) },
    ) { _, engine ->
        files.song("old", "flac").save()
        storage.downloads().update(storage.downloadRows.getValue("old").copy(state = DownloadState.DONE))
        val progress = mutableListOf<DownloadProgress>()

        assertEquals(DownloadEngine.Outcome.FINISHED, engine.run { progress += it })
        assertEquals(
            listOf(DownloadProgress(0, 2), DownloadProgress(1, 2), DownloadProgress(2, 2), DownloadProgress(2, 2)),
            progress,
        )
        assertEquals(listOf("/api/tracks/one/file", "/api/tracks/two/file"), requests.map { it.path }.take(2))
    }

    @Test
    fun temporaryProxyErrorRequeuesTheSongAndKeepsOtherDownloadsPending() {
        val attempts = AtomicInteger()
        exercise(tracks = listOf("one", "two"), serve = {
            if (attempts.getAndIncrement() == 0) it.reply(502, "<html>Error</html>", "text/html")
            else it.song(200, content)
        }) { _, engine ->
            savePartial(content.copyOf(4))

            assertEquals(DownloadEngine.Outcome.RETRY, engine.run())
            assertTrue(storage.downloadRows.values.all { it.state == DownloadState.QUEUED && it.error == null })
            assertTrue(storage.coverRows.values.all { it.state == DownloadState.QUEUED })
            assertArrayEquals(content.copyOf(4), part.readBytes())

            assertEquals(DownloadEngine.Outcome.FINISHED, engine.run())
            assertDone(content, MODIFIED)
            assertTrue(storage.downloadRows.values.all { it.state == DownloadState.DONE })
            assertTrue(storage.coverRows.values.all { it.state == DownloadState.DONE })
        }
    }

    @Test
    fun rejectsAnHtmlPageWithASuccessStatus() = exercise(
        serve = { it.reply(200, "<html>Sign in</html>", "text/html") },
    ) { _, engine ->
        assertEquals(DownloadEngine.Outcome.FINISHED, engine.run())
        assertEquals(DownloadState.FAILED, storage.downloadRows.getValue("one").state)
        assertFalse(final.exists())
    }

    @Test
    fun recoversInterruptedRowAndResumesWithRangeAndLastModified() = exercise(
        serve = { request ->
            request.responseHeaders["Content-Range"] = "bytes 4-8/9"
            request.song(206, content.copyOfRange(4, content.size))
        },
    ) { _, engine ->
        savePartial(content.copyOf(4), state = DownloadState.RUNNING)
        assertEquals(DownloadEngine.Outcome.FINISHED, engine.run())
        assertDone(content, MODIFIED)
        assertResumeRequest()
    }

    @Test
    fun changedFileReplacesPartial() {
        val replacement = "replacement".toByteArray()
        exercise(serve = { it.song(200, replacement, modified = CHANGED) }) { _, engine ->
            savePartial(content.copyOf(4))
            assertEquals(DownloadEngine.Outcome.FINISHED, engine.run())
            assertDone(replacement, CHANGED)
            assertResumeRequest()
        }
    }

    @Test
    fun unsatisfiedRangeRestartsWithoutRange() = exercise(
        serve = { request ->
            if (request.header("range") != null) {
                request.responseHeaders["Content-Range"] = "bytes */9"
                request.reply(416, "Range not satisfiable", "text/plain")
            } else {
                request.song(200, content)
            }
        },
    ) { _, engine ->
        savePartial(content.copyOf(4))
        assertEquals(DownloadEngine.Outcome.FINISHED, engine.run())
        assertDone(content, MODIFIED)
        assertResumeRequest()
        val restart = requests.elementAt(1)
        assertEquals("/api/tracks/one/file", restart.path)
        assertNull(restart.range)
        assertNull(restart.validator)
    }

    @Test
    fun shortBodyKeepsPartialAndQueuesRetry() = exercise(
        serve = { it.song(200, content.copyOf(4), length = content.size) },
    ) { _, engine ->
        assertEquals(DownloadEngine.Outcome.RETRY, engine.run())
        val row = storage.downloadRows.getValue("one")
        assertEquals(DownloadState.QUEUED, row.state)
        assertEquals(4L, row.bytes)
        assertEquals(content.size.toLong(), row.total)
        assertEquals(MODIFIED, row.validator)
        assertArrayEquals(content.copyOf(4), part.readBytes())
        assertFalse(final.exists())
        assertEquals(1, requests.size)
    }

    @Test
    fun unauthorizedFailsPendingSongsAndCoversAndStops() = exercise(
        tracks = listOf("one", "two"),
        serve = { it.reply(401, """{"error":"Unauthorized"}""") },
    ) { _, engine ->
        savePartial(content.copyOf(4))
        assertEquals(DownloadEngine.Outcome.FINISHED, engine.run())
        assertEquals(2, storage.downloadRows.size)
        assertTrue(storage.downloadRows.values.all {
            it.state == DownloadState.FAILED && it.error == "The library token was rejected."
        })
        assertTrue(storage.coverRows.values.all { it.state == DownloadState.FAILED })
        assertEquals(1, requests.size)
        assertFalse(final.exists())
        assertArrayEquals(content.copyOf(4), part.readBytes())
    }

    @Test
    fun canceledRunKeepsPartialAndRequeues() = exercise(
        serve = { request ->
            request.responseHeaders["Content-Range"] = "bytes 4-8/9"
            request.song(206, content.copyOfRange(4, content.size))
        },
    ) { _, engine ->
        savePartial(content.copyOf(4))
        coroutineScope {
            val claimed = CompletableDeferred<Unit>()
            val running = async {
                engine.run {
                    claimed.complete(Unit)
                    awaitCancellation()
                }
            }
            withTimeout(3_000) { claimed.await() }
            running.cancelAndJoin()
        }
        assertEquals(DownloadState.QUEUED, storage.downloadRows.getValue("one").state)
        assertArrayEquals(content.copyOf(4), part.readBytes())
        assertEquals(DownloadEngine.Outcome.FINISHED, engine.run())
        assertDone(content, MODIFIED)
        assertResumeRequest()
    }

    @Test
    fun unpinDuringDownloadRemovesTheOpenPartialAndPreventsPublication() {
        val allowBody = CountDownLatch(1)
        exercise(serve = { request ->
            request.responseHeaders["Last-Modified"] = MODIFIED
            request.reply(200, content, AUDIO, beforeBody = { allowBody.await(8, TimeUnit.SECONDS) })
        }) { repo, engine ->
            coroutineScope {
                val run = async { engine.run() }
                try {
                    withTimeout(3_000) {
                        while (!part.exists()) delay(10)
                    }
                    repo.unpin(PinKind.ALBUM, "album")
                    assertFalse(part.exists())
                } finally {
                    allowBody.countDown()
                }
                assertEquals(DownloadEngine.Outcome.FINISHED, run.await())
            }
            assertFalse(final.exists())
            assertFalse(part.exists())
            assertTrue(storage.downloadRows.isEmpty())
            assertTrue(storage.coverRows.isEmpty())
        }
    }

    private fun exercise(
        tracks: List<String> = listOf("one"),
        serve: (FakeLibrary.Exchange) -> Unit,
        test: suspend (OfflineRepository, DownloadEngine) -> Unit,
    ) {
        FakeLibrary { request ->
            val uri = request.requestURI
            if (uri.path == "/api/status") {
                request.reply(200, STATUS_JSON)
            } else if (uri.path == "/api/albums/album") {
                request.reply(200, album(tracks))
            } else {
                requests += Request(
                    uri.toString(),
                    request.header("range"),
                    request.header("if-range"),
                    request.header("authorization"),
                )
                if (uri.path.endsWith("/cover")) request.reply(200, COVER, "image/jpeg") else serve(request)
            }
        }.use { library ->
            val client = LibraryClient(library.address, FakeTokenStore("test-token"))
            val repo = OfflineRepository(storage, files, { client }, NoOpDownloadScheduler)
            val engine = DownloadEngine(storage, files, repo, { client })
            runBlocking {
                repo.pin(PinKind.ALBUM, "album", "Album")
                test(repo, engine)
            }
        }
    }

    private fun File.save(): File = apply {
        parentFile?.mkdirs()
        writeBytes(content)
    }

    private suspend fun savePartial(bytes: ByteArray, state: DownloadState = DownloadState.QUEUED) {
        part.parentFile?.mkdirs()
        part.writeBytes(bytes)
        val row = storage.downloadRows.getValue("one")
        storage.downloads().update(row.copy(state = state, validator = MODIFIED, bytes = bytes.size.toLong()))
    }

    private fun assertDone(expected: ByteArray, validator: String) {
        assertArrayEquals(expected, final.readBytes())
        assertFalse(part.exists())
        val row = storage.downloadRows.getValue("one")
        assertEquals(DownloadState.DONE, row.state)
        assertEquals(expected.size.toLong(), row.bytes)
        assertEquals(expected.size.toLong(), row.total)
        assertEquals(validator, row.validator)
    }

    private fun assertResumeRequest() {
        val request = requests.first()
        assertEquals("/api/tracks/one/file", request.path)
        assertEquals("bytes=4-", request.range)
        assertEquals(MODIFIED, request.validator)
    }

    private fun FakeLibrary.Exchange.song(code: Int, bytes: ByteArray, modified: String = MODIFIED, length: Int = bytes.size) {
        responseHeaders["Last-Modified"] = modified
        reply(code, bytes, AUDIO, contentLength = length)
    }

    private fun album(ids: List<String>): String = JSONObject()
        .put("id", "album").put("name", "Album").put("artist", "Artist").put("artistId", "artist")
        .put("tracks", ids.size).put("duration", 12.5 * ids.size)
        .put("trackList", JSONArray(ids.map { id ->
            JSONObject().put("id", id).put("path", "$id.flac").put("title", id).put("artist", "Artist")
                .put("albumArtist", "Artist").put("album", "Album").put("albumId", "album")
                .put("artistId", "artist").put("duration", 12.5).put("number", 1)
        })).toString()

    private data class Request(val path: String, val range: String?, val validator: String?, val authorization: String?)

    private companion object {
        const val MODIFIED = "Mon, 01 Jun 2026 10:00:00 GMT"
        const val CHANGED = "Tue, 02 Jun 2026 10:00:00 GMT"
        const val AUDIO = "audio/flac"
        val COVER = byteArrayOf(1, 2, 3)
    }
}
