package com.nickbevers.iglomusic.playback

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSourceException
import com.nickbevers.iglomusic.library.LibraryAddress
import com.nickbevers.iglomusic.library.LibraryClient
import java.io.File
import java.io.IOException
import java.net.URI
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class PlaybackSourcesTest {
    private val track = SourceTrack("track_a", "mp3")
    private val client = LibraryClient(LibraryAddress.parse("https://example.test"), { "private_token" })

    @Test
    fun phoneSourceUsesTheIndexEvenWithoutStreamingOrAnExtension() = runTest {
        val id = "local:" + "a".repeat(32)
        val uri = SourceTrack(id, "bin").uri()
        assertEquals(id, SourceTrack.fromUri(uri).id)
        assertThrows(IllegalArgumentException::class.java) { SourceTrack("local:../bad", "mp3").uri() }
        val files = MutableStateFlow(setOf(id))
        val online = MutableStateFlow(false)
        val available = playableTracks(listOf(song(id, "bin")), files, online)
        assertEquals(setOf(id), available.first())
        files.value = emptySet()
        online.value = true
        assertTrue(available.first().isEmpty())
    }

    @Test
    fun downloadWinsOverStreaming() = runTest {
        val file = File("track_a.mp3")
        val resolver = TrackSourceResolver({ id ->
            assertEquals(track.id, id)
            file
        }, { error("Downloads should play without probing the library.") })
        assertEquals(TrackSource.Download(file), resolver.resolve(track))
    }

    @Test
    fun requiresReachableLibraryWhenThereIsNoDownload() = runTest {
        val endpoint = StreamingEndpoint(client) {}
        var reachable: StreamingEndpoint? = endpoint
        val resolver = TrackSourceResolver({ null }, { reachable })
        assertSame(endpoint, (resolver.resolve(track) as TrackSource.Stream).endpoint)
        reachable = null
        val error = runCatching { resolver.resolve(track) }.exceptionOrNull() as PlaybackRefusal
        assertEquals(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, error.reason)
    }

    @Test
    fun refusesUnsupportedFilesBeforeChoosingASource() = runTest {
        val resolver = TrackSourceResolver({ error("Unsupported download") }, { error("Unsupported stream") })
        for (extension in listOf("WMA", "aiff", "aif")) {
            assertTrue(runCatching { resolver.resolve(track.copy(extension = extension)) }.exceptionOrNull() is PlaybackRefusal)
        }
    }

    @Test
    fun customUriContainsOnlyTheTrackIdentityAndFormat() {
        val uri = track.uri()
        assertEquals("iglo-track://track_a/mp3", uri.toString())
        assertFalse(uri.toString().contains("private_token"))
        assertEquals(track, SourceTrack.fromUri(uri))
        assertThrows(IllegalArgumentException::class.java) {
            SourceTrack.fromUri(URI("iglo-track://track_a/mp3?token=private_token"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SourceTrack.fromUri(URI("iglo-track://track_a/../mp3"))
        }
    }

    @Test
    fun mobileDataRequiresOptInAndANetwork() {
        assertTrue(PlaybackNetwork(wifi = true, cellular = false).allowsStreaming(mobileData = false))
        assertFalse(PlaybackNetwork(wifi = false, cellular = true).allowsStreaming(mobileData = false))
        assertTrue(PlaybackNetwork(wifi = false, cellular = true).allowsStreaming(mobileData = true))
        assertFalse(PlaybackNetwork(wifi = false, cellular = false).allowsStreaming(mobileData = true))
        assertFalse(PlaybackNetwork(wifi = true, cellular = true).allowsStreaming(mobileData = false))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun playableTracksFollowDownloadsAndReachability() = runTest {
        val downloaded = MutableStateFlow(setOf("saved", "unsupported"))
        val streaming = MutableStateFlow(false)
        val rows = listOf(song("saved", "mp3"), song("remote", "m4a"), song("unsupported", "wma"))
        val states = mutableListOf<Set<String>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            playableTracks(rows, downloaded, streaming).collect { states.add(it) }
        }
        streaming.value = true
        streaming.value = false
        downloaded.value = setOf("remote")
        assertEquals(listOf(setOf("saved"), setOf("saved", "remote"), setOf("saved"), setOf("remote")), states)
    }

    @Test
    fun concurrentOpensShareOneProbeAndANetworkChangeDropsIt() = runTest {
        var network = "wifi"
        val probes = mutableListOf<String>()
        val cache = StreamingEndpointCache({ network }, { 0L }) {
            probes.add(it)
            delay(10)
            client
        }
        val resolver = TrackSourceResolver({ null }, cache::get)
        val opens = List(25) { async { (resolver.resolve(track) as TrackSource.Stream).endpoint } }.awaitAll()
        assertTrue(opens.all { it === opens.first() })
        assertEquals(listOf("wifi"), probes)

        network = "other wifi"
        cache.networkChanged(network)
        val error = assertThrows(DataSourceException::class.java, opens.first().checkNetwork)
        assertEquals(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, error.reason)
        network = "wifi"
        cache.networkChanged(network)
        val endpoint = (resolver.resolve(track) as TrackSource.Stream).endpoint
        assertTrue(endpoint !== opens.first())
        assertEquals(listOf("wifi", "wifi"), probes)
    }

    @Test
    fun cachesForOneMinuteAndDropsTheEndpointAfterATransportFailure() = runTest {
        var now = 0L
        var probes = 0
        val cache = StreamingEndpointCache({ "wifi" }, { now }) {
            probes++
            client
        }
        val first = checkNotNull(cache.get())
        now = 59_999
        assertSame(first, cache.get())
        now = 60_000
        val refreshed = checkNotNull(cache.get())
        assertTrue(first !== refreshed)
        assertThrows(DataSourceException::class.java) { first.request { throw IOException() } }
        assertSame(refreshed, cache.get())
        assertThrows(DataSourceException::class.java) { refreshed.request { throw IOException() } }
        assertTrue(refreshed !== cache.get())
        assertEquals(3, probes)
    }

    private fun song(id: String, extension: String) = PlaybackTrack(id, id, "", "", "", 0, extension)
}
