package com.nickbevers.iglomusic.ui.browsing

import com.nickbevers.iglomusic.offline.DownloadedLibrary
import com.nickbevers.iglomusic.library.LibraryAddress
import com.nickbevers.iglomusic.library.LibraryCatalog
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.secure.FakeTokenStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryLoadTest {
    @Test
    fun aSharedRetryRestoresEveryVisibleLoadAndKeepsItsContentDuringTheRead() = runTest {
        val fixture = Fixture(this)
        val read = CompletableDeferred<Unit>()
        val first = fixture.load()
        val second = fixture.load { read.await() }
        first.show(fixture.source)
        runCurrent()
        assertTrue(fixture.source.unreachable)
        assertNotNull(first.loaded().notice)

        second.show(fixture.source)
        assertSame(LibraryState.ReadingDownloads, second.state.value)
        runCurrent()
        assertEquals("download", second.loaded().data)
        assertEquals(1, fixture.attempts)

        fixture.reachable = true
        advanceTimeBy(29_999)
        runCurrent()
        assertEquals(1, fixture.attempts)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, fixture.attempts)
        assertFalse(fixture.source.unreachable)
        assertEquals("online", first.loaded().data)
        assertEquals("download", second.loaded().data)
        read.complete(Unit)
        runCurrent()
        assertEquals("online", second.loaded().data)
    }

    @Test
    fun switchingTabsKeepsTheOriginalRetryDeadline() = runTest {
        val fixture = Fixture(this)
        val first = fixture.load()
        val second = fixture.load()
        first.show(fixture.source)
        runCurrent()
        advanceTimeBy(20_000)
        first.hide()
        second.show(fixture.source)
        runCurrent()
        assertEquals(1, fixture.attempts)
        assertEquals("download", second.loaded().data)

        fixture.reachable = true
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(2, fixture.attempts)
        assertEquals("online", second.loaded().data)
    }

    @Test
    fun networkChangeRetriesImmediatelyAndNothingRetriesWhileHidden() = runTest {
        val fixture = Fixture(this)
        val load = fixture.load()
        load.show(fixture.source)
        runCurrent()
        assertEquals("download", load.loaded().data)
        fixture.network.value = "mobile"
        runCurrent()
        assertEquals(2, fixture.attempts)

        load.hide()
        runCurrent()
        fixture.reachable = true
        fixture.network.value = "wifi"
        advanceTimeBy(90_000)
        runCurrent()
        assertEquals(2, fixture.attempts)

        load.show(fixture.source)
        runCurrent()
        assertEquals(3, fixture.attempts)
        assertEquals("online", load.loaded().data)
    }

    @Test
    fun retryAndRefreshJoinAnExistingProbeAndRefreshWaitsForItsRead() = runTest {
        val fixture = Fixture(this)
        val read = CompletableDeferred<Unit>()
        val first = fixture.load()
        val second = fixture.load { read.await() }
        first.show(fixture.source)
        second.show(fixture.source)
        runCurrent()
        assertEquals(1, fixture.attempts)

        val connect = CompletableDeferred<Unit>()
        fixture.connectGate = connect
        fixture.reachable = true
        first.retry()
        val refresh = checkNotNull(second.refresh(fixture.source))
        fixture.network.value = "mobile"
        runCurrent()
        assertEquals(2, fixture.attempts)
        assertTrue(refresh.isActive)
        assertEquals("download", first.loaded().data)

        connect.complete(Unit)
        runCurrent()
        assertTrue(refresh.isActive)
        assertEquals("online", first.loaded().data)
        assertEquals("download", second.loaded().data)
        read.complete(Unit)
        runCurrent()
        assertTrue(refresh.isCompleted)
        assertEquals("online", second.loaded().data)
    }

    @Test
    fun aSlowFirstReadShowsDownloadsAtTheDeadlineAndThenSwitchesOnline() = runTest {
        val fixture = Fixture(this)
        val read = CompletableDeferred<Unit>()
        fixture.reachable = true
        val withDownloads = fixture.load { read.await() }
        val withoutDownloads = fixture.load(hasDownloads = false) { read.await() }
        withDownloads.show(fixture.source)
        withoutDownloads.show(fixture.source)
        advanceTimeBy(1_499)
        runCurrent()
        assertSame(LibraryState.Loading, withDownloads.state.value)
        advanceTimeBy(1)
        runCurrent()
        assertEquals("download", withDownloads.loaded().data)
        assertNull(withDownloads.loaded().notice)
        assertSame(LibraryState.Loading, withoutDownloads.state.value)

        read.complete(Unit)
        runCurrent()
        assertEquals("online", withDownloads.loaded().data)
        assertEquals("online", withoutDownloads.loaded().data)
        assertEquals(1, fixture.attempts)
    }

    @Test
    fun anEarlyDownloadPreviewGetsItsNoticeWhenTheAttemptFails() = runTest {
        val fixture = Fixture(this)
        val connect = CompletableDeferred<Unit>()
        fixture.connectGate = connect
        val load = fixture.load()
        load.show(fixture.source)
        advanceTimeBy(1_500)
        runCurrent()
        assertNull(load.loaded().notice)
        connect.complete(Unit)
        runCurrent()
        assertNotNull(load.loaded().notice)
    }

    @Test
    fun unpairedBrowsingObservesOnlyPhoneChangesAndOfflineBrowsingIncludesDownloads() = runTest {
        val fixture = Fixture(this)
        val song = fixture.download.copy(id = "local:1", title = "Alpha")
        val phone = MutableStateFlow(DownloadedLibrary.phone(emptyList()))
        val load = LibraryLoad(
            backgroundScope, flowOf(DownloadedLibrary.phone(listOf(fixture.download))),
            phone = phone, offlineDispatcher = StandardTestDispatcher(testScheduler),
        ) { tracks().joinToString { it.title } }
        load.show(null)
        runCurrent()
        assertEquals("", load.loaded().data)
        phone.value = DownloadedLibrary.phone(listOf(song))
        runCurrent()
        assertEquals("Alpha", load.loaded().data)
        assertNull(load.loaded().notice)
        assertEquals(0, fixture.attempts)
        load.show(fixture.source)
        runCurrent()
        assertEquals("Alpha, Saved", load.loaded().data)
        assertNotNull(load.loaded().notice)
        load.hide()
    }

    private fun LibraryLoad<String>.loaded() = state.value as LibraryState.Loaded

    @Test
    fun aLibraryChangeReloadsVisibleLoadsNowAndHiddenOnesWhenShown() = runTest {
        val fixture = Fixture(this)
        fixture.reachable = true
        var visibleReads = 0
        var hiddenReads = 0
        val visible = fixture.load { visibleReads++ }
        val hidden = fixture.load { hiddenReads++ }
        visible.show(fixture.source)
        hidden.show(fixture.source)
        runCurrent()
        hidden.hide()
        assertEquals("online", visible.loaded().data)
        assertEquals(1 to 1, visibleReads to hiddenReads)

        fixture.source.changed()
        runCurrent()
        assertEquals(2 to 1, visibleReads to hiddenReads)
        assertEquals("online", visible.loaded().data)

        hidden.show(fixture.source)
        runCurrent()
        assertEquals(2, hiddenReads)
        hidden.hide()
        hidden.show(fixture.source)
        runCurrent()
        assertEquals(2, hiddenReads)
    }

    private class Fixture(private val test: TestScope) {
        private val client = LibraryClient(LibraryAddress.parse("http://127.0.0.1:1"), FakeTokenStore())
        val network = MutableStateFlow<Any?>("wifi")
        var reachable = false
        var attempts = 0
        var connectGate: CompletableDeferred<Unit>? = null
        val source = LibrarySource(connect = {
            attempts++
            connectGate?.await()
            if (!reachable) throw LibraryError.Unreachable()
            client
        }, scope = test.backgroundScope)

        fun load(hasDownloads: Boolean = true, read: suspend () -> Unit = {}): LibraryLoad<String> {
            val offline = object : LibraryCatalog by client {
                override suspend fun tracks() = if (hasDownloads) listOf(download) else emptyList()
            }
            return LibraryLoad(
                test.backgroundScope,
                flowOf(offline),
                networks = network,
                offlineDispatcher = StandardTestDispatcher(test.testScheduler),
                readOffline = { "download" },
            ) {
                read()
                "online"
            }
        }

        val download = Track(
            "saved", "saved.flac", "Saved", "Artist", "Artist", "Album", "album", "artist",
            emptyList(), 1, 1, 2024, 60.0, false, 0.0, 100, added = Instant.EPOCH,
        )
    }
}
