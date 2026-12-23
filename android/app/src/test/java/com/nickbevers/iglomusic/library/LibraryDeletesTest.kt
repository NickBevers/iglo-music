package com.nickbevers.iglomusic.library

import com.nickbevers.iglomusic.library.tls.LIBRARY_PIN
import com.nickbevers.iglomusic.library.tls.PinnedTls
import com.nickbevers.iglomusic.library.tls.TestTlsLibrary
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryDeletesTest {
    private val forgotten = mutableListOf<Pair<List<String>, String?>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Test
    fun phoneSongsAndLibrariesThatCantWriteOfferNoDelete() = runBlocking {
        var canWrite = true
        val deletes = deletes({ canWrite }) { error("Connected to delete a phone song") }
        assertTrue(deletes.available("song"))
        assertFalse(deletes.available("local:phone"))
        assertFalse(deletes.available(""))
        canWrite = false
        assertFalse(deletes.available("song"))

        canWrite = true
        assertEquals(LibraryDeleteResult.NO_TOKEN, deletes.deleteTrack("local:phone", "Phone song"))
        assertTrue(forgotten.isEmpty())
        assertEquals(0, deletes.changes.value)
        scope.cancel()
    }

    @Test
    fun aDeletedAlbumRemovesItsPhoneCopiesAndRefreshesTheLibrary() = respond(204) { deletes, paths ->
        val done = scope.async(start = CoroutineStart.UNDISPATCHED) { deletes.done.first() }

        assertEquals(LibraryDeleteResult.DONE, deletes.deleteAlbum("album1", "Album", listOf("a", "b")))

        assertEquals(listOf("/api/albums/album1?count=2"), paths)
        assertEquals(listOf(listOf("a", "b") to "album1"), forgotten)
        assertEquals(1, deletes.changes.value)
        assertEquals("Album", done.await())
    }

    @Test
    fun aDeletedSongRemovesOnlyItsOwnCopy() = respond(204) { deletes, paths ->
        assertEquals(LibraryDeleteResult.DONE, deletes.deleteTrack("a", "Song"))
        assertEquals(listOf("/api/tracks/a"), paths)
        assertEquals(listOf(listOf("a") to null), forgotten)
    }

    @Test
    fun aFailedDeleteKeepsThePhoneCopy() {
        for (code in listOf(409, 500)) {
            forgotten.clear()
            respond(code) { deletes, _ ->
                assertTrue(deletes.deleteTrack("a", "Song") != LibraryDeleteResult.DONE)
                assertTrue(forgotten.isEmpty())
                // The library may have changed anyway, so the views load it again.
                assertEquals(1, deletes.changes.value)
            }
        }
        forgotten.clear()
        respond(403) { deletes, _ ->
            assertEquals(LibraryDeleteResult.NO_TOKEN, deletes.deleteTrack("a", "Song"))
            assertTrue(forgotten.isEmpty())
            assertEquals(0, deletes.changes.value)
        }
    }

    @Test
    fun aSongTheLibraryNoLongerHasLosesItsPhoneCopy() = respond(404) { deletes, _ ->
        val done = scope.async(start = CoroutineStart.UNDISPATCHED) { withTimeoutOrNull(200) { deletes.done.first() } }
        assertEquals(LibraryDeleteResult.MISSING, deletes.deleteAlbum("album1", "Album", listOf("a")))
        assertEquals(listOf(listOf("a") to "album1"), forgotten)
        assertEquals(1, deletes.changes.value)
        assertNull(done.await())
    }

    @Test
    fun aSecondConfirmationJoinsTheRunningDeleteAndSendsNoSecondRequest() = runBlocking {
        val requests = AtomicInteger()
        val answer = CountDownLatch(1)
        TestTlsLibrary { request ->
            requests.incrementAndGet()
            answer.await(5, TimeUnit.SECONDS)
            request.reply(204, "")
        }.use { server ->
            val client = LibraryClient(server.address, { "test_bearer" }, { PinnedTls(LIBRARY_PIN) })
            val deletes = deletes { client }
            val first = scope.async { deletes.deleteTrack("a", "Song") }
            withTimeout(5_000) { deletes.inFlight.first { LibraryDeletes.trackKey("a") in it } }
            val second = scope.async { deletes.deleteTrack("a", "Song") }
            val joined = scope.async { deletes.join(LibraryDeletes.trackKey("a")) }
            answer.countDown()
            assertEquals(LibraryDeleteResult.DONE, first.await())
            assertEquals(LibraryDeleteResult.DONE, second.await())
            assertEquals(LibraryDeleteResult.DONE, joined.await())
            assertEquals(1, requests.get())
            assertEquals(1, forgotten.size)
            assertTrue(deletes.inFlight.value.isEmpty())
            assertNull(deletes.join(LibraryDeletes.trackKey("a")))
        }
        scope.cancel()
    }

    @Test
    fun anUnreachableLibraryThrowsAndChangesNothing() = runBlocking {
        val deletes = deletes { throw LibraryError.Unreachable() }
        val failure = runCatching { deletes.deleteTrack("a", "Song") }.exceptionOrNull()
        assertTrue(failure is LibraryError.Unreachable)
        assertTrue(forgotten.isEmpty())
        assertEquals(0, deletes.changes.value)
        scope.cancel()
    }

    @Test
    fun aPhoneCopyThatCantBeRemovedStillCountsAsDeleted() = runBlocking {
        val warnings = AtomicInteger()
        TestTlsLibrary { it.reply(204, "") }.use { server ->
            val client = LibraryClient(server.address, { "test_bearer" }, { PinnedTls(LIBRARY_PIN) })
            val deletes = LibraryDeletes(
                { true }, { client }, { _, _ -> error("Disk full") }, scope, warn = { warnings.incrementAndGet() },
            )
            assertEquals(LibraryDeleteResult.DONE, deletes.deleteTrack("a", "Song"))
            assertEquals(1, warnings.get())
            assertEquals(1, deletes.changes.value)
        }
        scope.cancel()
    }

    private fun deletes(canWrite: () -> Boolean = { true }, connect: suspend () -> LibraryClient) =
        LibraryDeletes(canWrite, connect, { ids, album -> forgotten += ids.toList() to album }, scope)

    private fun respond(code: Int, block: suspend (LibraryDeletes, List<String>) -> Unit) = runBlocking {
        val paths = mutableListOf<String>()
        TestTlsLibrary { request ->
            val query = request.requestURI.rawQuery?.let { "?$it" }.orEmpty()
            synchronized(paths) { paths += request.requestURI.rawPath + query }
            request.reply(code, if (code == 204) "" else """{"error":"No"}""")
        }.use { server ->
            val client = LibraryClient(server.address, { "test_bearer" }, { PinnedTls(LIBRARY_PIN) })
            block(deletes { client }, paths)
        }
    }
}
