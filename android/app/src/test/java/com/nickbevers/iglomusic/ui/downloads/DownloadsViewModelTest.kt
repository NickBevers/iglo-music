package com.nickbevers.iglomusic.ui.downloads

import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.FakeLibrary
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.library.STATUS_JSON
import com.nickbevers.iglomusic.offline.FakeOfflineStorage
import com.nickbevers.iglomusic.offline.OfflineFileStore
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.offline.db.DownloadEntity
import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.offline.download.NoOpDownloadScheduler
import com.nickbevers.iglomusic.secure.FakeTokenStore
import com.nickbevers.iglomusic.ui.confirmationsheet.ConfirmationSheetState
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadsViewModelTest {
    @get:Rule val folder = TemporaryFolder()

    private val item = PinEntity(PinKind.PLAYLIST, "Road trip", "Road trip", null, 0, null)

    @Before
    fun setMain() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @After
    fun resetMain() {
        Dispatchers.resetMain()
    }

    @Test
    fun reportsSuccessfulPinAndIgnoresAnotherTapWhileItSaves() = runTest {
        val requests = AtomicInteger()
        FakeLibrary { request ->
            requests.incrementAndGet()
            val body = if (request.requestURI.path == "/api/status") STATUS_JSON
            else """{"name":"Road trip","count":0,"missing":0,"tracks":[]}"""
            request.reply(200, body)
        }.use { server ->
            val repo = repository { LibraryClient(server.address, FakeTokenStore()) }
            val model = DownloadsViewModel(repo, { false }, {})
            model.pin(item)
            model.pin(item)
            assertEquals(setOf(item.kind to item.key), model.busy.value)

            assertEquals(DownloadsViewModel.Event.PinSaved, model.events.first())
            assertEquals(3, requests.get())
            assertEquals(item.title, repo.pins.first().single().title)
            assertTrue(model.busy.value.isEmpty())
        }
    }

    @Test
    fun failedPinReportsLibraryErrorAndClearsBusyState() = runTest {
        val repo = repository { throw LibraryError.WrongToken() }
        val model = DownloadsViewModel(repo, { false }, {})
        model.pin(item)

        assertEquals(DownloadsViewModel.Event.Error(R.string.library_wrong_token), model.events.first())
        assertTrue(model.busy.value.isEmpty())
        assertTrue(repo.pins.first().isEmpty())
    }

    @Test
    fun guardedRefreshShowsTheLibraryWarning() = runTest {
        val empty = AtomicBoolean(false)
        FakeLibrary { request ->
            if (request.requestURI.path == "/api/status") {
                val status = if (empty.get()) """{"tracks":0,"albums":0,"artists":0,"genres":0,"scanning":false}"""
                else STATUS_JSON
                request.reply(200, status)
            } else {
                request.reply(200, """{"name":"Road trip","count":0,"missing":0,"tracks":[]}""")
            }
        }.use { server ->
            val repo = repository { LibraryClient(server.address, FakeTokenStore()) }
            val model = DownloadsViewModel(repo, { false }, {})
            val saved = repo.pin(item.kind, item.key, item.title)
            empty.set(true)

            model.refresh(saved)

            assertEquals(DownloadsViewModel.Event.Message(R.string.download_sync_empty), model.events.first())
            assertEquals(saved, repo.pins.first().single())
        }
    }

    @Test
    fun removingAnAlbumDownloadRequiresConfirmation() = runTest {
        val album = item.copy(kind = PinKind.ALBUM)
        checkRemovalSheet(album) { model -> model.remove(album) }
    }

    @Test
    fun removingAnUnsharedTrackDownloadRequiresConfirmation() = runTest {
        val song = item.copy(kind = PinKind.SONG, key = "song")
        checkRemovalSheet(song) { model -> model.removeSong(song, allowFileRemoval = true) }
    }

    private suspend fun TestScope.checkRemovalSheet(
        pin: PinEntity,
        remove: (DownloadsViewModel) -> Unit,
    ) {
        val storage = FakeOfflineStorage()
        storage.transaction { storage.pins().upsert(pin) }
        val repo = OfflineRepository(
            storage, OfflineFileStore(folder.root), { error("Library should not be used") }, NoOpDownloadScheduler,
        )
        val model = DownloadsViewModel(repo, { false }, {})
        val sheet = ConfirmationSheetState()
        try {
            sheet.open()
            assertTrue(sheet.visible)
            sheet.dismiss()
            sheet.confirm { remove(model) }
            runCurrent()
            assertFalse(sheet.visible)
            assertEquals(listOf(pin), repo.pins.first())

            sheet.open()
            sheet.confirm { remove(model) }
            model.busy.first { it.isEmpty() }
            assertFalse(sheet.visible)
            assertTrue(repo.pins.first().isEmpty())
        } finally {
            model.viewModelScope.cancel()
        }
    }

    @Test
    fun mobileSettingFollowsSavedValueAndIgnoresTapsWhileSaving() = runTest {
        var storedValue = false
        val pending = CompletableDeferred<Unit>()
        val model = DownloadsViewModel(
            repository { error("Library should not be used") },
            { storedValue },
            { value ->
                pending.await()
                storedValue = value
            },
        )

        assertFalse(model.downloadOnMobileData.value)
        model.setDownloadOnMobileData(true)
        model.setDownloadOnMobileData(false)
        runCurrent()
        assertTrue(model.savingMobileData.value)
        assertFalse(model.downloadOnMobileData.value)

        pending.complete(Unit)
        runCurrent()
        assertTrue(model.downloadOnMobileData.value)
        assertFalse(model.savingMobileData.value)
    }

    @Test
    fun keepsDownloadedIdsAfterTheLastScreenStopsCollecting() = runTest {
        val storage = FakeOfflineStorage()
        storage.transaction {
            storage.downloads().upsert(DownloadEntity("song", DownloadState.DONE, updatedAt = 1))
        }
        val repo = OfflineRepository(
            storage, OfflineFileStore(folder.root), { error("Library should not be used") }, NoOpDownloadScheduler,
        )
        val model = DownloadsViewModel(repo, { false }, {})
        try {
            assertEquals(setOf("song"), model.trackDownloads.filterNotNull().first().downloadedIds)
            advanceTimeBy(5_001)
            assertEquals(setOf("song"), model.trackDownloads.first()?.downloadedIds)
        } finally {
            model.viewModelScope.cancel()
        }
    }

    private fun repository(client: suspend () -> LibraryClient) =
        OfflineRepository(FakeOfflineStorage(), OfflineFileStore(folder.root), client, NoOpDownloadScheduler)
}
