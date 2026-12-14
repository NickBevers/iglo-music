package com.nickbevers.iglomusic.ui.downloads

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
import com.nickbevers.iglomusic.offline.db.PinTrackEntity
import com.nickbevers.iglomusic.offline.db.TrackEntity
import com.nickbevers.iglomusic.offline.download.NoOpDownloadScheduler
import com.nickbevers.iglomusic.secure.FakeTokenStore
import com.nickbevers.iglomusic.ui.ViewModelTestScope
import com.nickbevers.iglomusic.ui.runViewModelTest
import com.nickbevers.iglomusic.ui.confirmationsheet.ConfirmationSheetState
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadsViewModelTest {
    @get:Rule val folder = TemporaryFolder()

    private val item = PinEntity(PinKind.PLAYLIST, "Road trip", "Road trip", null, 0, null)

    @Test
    fun reportsSuccessfulPinAndIgnoresAnotherTapWhileItSaves() = runViewModelTest {
        val requests = AtomicInteger()
        FakeLibrary { request ->
            requests.incrementAndGet()
            val body = if (request.requestURI.path == "/api/status") STATUS_JSON
            else """{"name":"Road trip","count":0,"missing":0,"tracks":[]}"""
            request.reply(200, body)
        }.use { server ->
            val repo = repository { LibraryClient(server.address, FakeTokenStore()) }
            val model = DownloadsViewModel(repo, { false }, {}).track()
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
    fun failedPinReportsLibraryErrorAndClearsBusyState() = runViewModelTest {
        val repo = repository { throw LibraryError.WrongToken() }
        val model = DownloadsViewModel(repo, { false }, {}).track()
        model.pin(item)

        assertEquals(DownloadsViewModel.Event.Error(R.string.library_wrong_token), model.events.first())
        assertTrue(model.busy.value.isEmpty())
        assertTrue(repo.pins.first().isEmpty())
    }

    @Test
    fun guardedRefreshShowsTheLibraryWarning() = runViewModelTest {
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
            val model = DownloadsViewModel(repo, { false }, {}).track()
            val saved = repo.pin(item.kind, item.key, item.title)
            empty.set(true)

            model.refresh(saved)

            assertEquals(DownloadsViewModel.Event.Message(R.string.download_sync_empty), model.events.first())
            assertEquals(saved, repo.pins.first().single())
        }
    }

    @Test
    fun removingAnAlbumDownloadRequiresConfirmation() = runViewModelTest {
        val album = item.copy(kind = PinKind.ALBUM)
        checkRemovalSheet(album) { model -> model.remove(album) }
    }

    @Test
    fun removingAnUnsharedTrackDownloadRequiresConfirmation() = runViewModelTest {
        val song = item.copy(kind = PinKind.SONG, key = "song")
        checkRemovalSheet(song) { model -> model.removeSong(song, allowFileRemoval = true) }
    }

    private suspend fun ViewModelTestScope.checkRemovalSheet(
        pin: PinEntity,
        remove: (DownloadsViewModel) -> Unit,
    ) {
        val storage = FakeOfflineStorage()
        storage.transaction { storage.pins().upsert(pin) }
        val repo = OfflineRepository(
            storage, OfflineFileStore(folder.root), { error("Library should not be used") }, NoOpDownloadScheduler,
        )
        val model = DownloadsViewModel(repo, { false }, {}).track()
        val sheet = ConfirmationSheetState()
        sheet.open()
        assertTrue(sheet.visible)
        sheet.dismiss()
        sheet.confirm { remove(model) }
        testScope.runCurrent()
        assertFalse(sheet.visible)
        assertEquals(listOf(pin), repo.pins.first())

        sheet.open()
        sheet.confirm { remove(model) }
        model.busy.first { it.isEmpty() }
        assertFalse(sheet.visible)
        assertTrue(repo.pins.first().isEmpty())
    }

    @Test
    fun mobileSettingFollowsSavedValueAndIgnoresTapsWhileSaving() = runViewModelTest {
        var storedValue = false
        val pending = CompletableDeferred<Unit>()
        val model = DownloadsViewModel(
            repository { error("Library should not be used") },
            { storedValue },
            { value ->
                pending.await()
                storedValue = value
            },
        ).track()

        assertFalse(model.downloadOnMobileData.value)
        model.setDownloadOnMobileData(true)
        model.setDownloadOnMobileData(false)
        testScope.runCurrent()
        assertTrue(model.savingMobileData.value)
        assertFalse(model.downloadOnMobileData.value)

        pending.complete(Unit)
        testScope.runCurrent()
        assertTrue(model.downloadOnMobileData.value)
        assertFalse(model.savingMobileData.value)
    }

    @Test
    fun keepsDownloadedIdsAfterTheLastScreenStopsCollecting() = runViewModelTest {
        val storage = FakeOfflineStorage()
        storage.transaction {
            storage.downloads().upsert(DownloadEntity("song", DownloadState.DONE, updatedAt = 1))
        }
        val repo = OfflineRepository(
            storage, OfflineFileStore(folder.root), { error("Library should not be used") }, NoOpDownloadScheduler,
        )
        val model = DownloadsViewModel(repo, { false }, {}).track()
        assertEquals(setOf("song"), model.trackDownloads.filterNotNull().first().downloadedIds)
        testScope.advanceTimeBy(5_001)
        assertEquals(setOf("song"), model.trackDownloads.first()?.downloadedIds)
    }

    @Test
    fun countsEachCompletedSongOnceAcrossDownloadGroups() = runViewModelTest {
        val storage = FakeOfflineStorage()
        val album = PinEntity(PinKind.ALBUM, "album", "Album", null, 0, null)
        val song = PinEntity(PinKind.SONG, "shared", "Shared", null, 0, null)
        val artist = PinEntity(PinKind.ARTIST, "artist", "Artist", null, 0, null)
        val pending = DownloadEntity("pending", DownloadState.QUEUED, updatedAt = 1)
        storage.transaction {
            listOf(album, song, artist, item).forEach { storage.pins().upsert(it) }
            storage.tracks().upsert(
                listOf("album track", song.key, pending.trackId).map { id ->
                    TrackEntity(id, id, artist.title, album.title, album.key, 1, 5.0, "flac", 1)
                },
            )
            storage.pins().insertTracks(
                listOf(
                    PinTrackEntity(album.kind, album.key, "album track", 0),
                    PinTrackEntity(album.kind, album.key, song.key, 1),
                    PinTrackEntity(song.kind, song.key, song.key, 0),
                    PinTrackEntity(artist.kind, artist.key, song.key, 0),
                    PinTrackEntity(item.kind, item.key, song.key, 0),
                    PinTrackEntity(item.kind, item.key, pending.trackId, 1),
                ),
            )
            storage.downloads().upsert(DownloadEntity("album track", DownloadState.DONE, updatedAt = 1))
            storage.downloads().upsert(DownloadEntity(song.key, DownloadState.DONE, updatedAt = 1))
            storage.downloads().upsert(pending)
        }
        val repo = OfflineRepository(
            storage, OfflineFileStore(folder.root), { error("Library should not be used") }, NoOpDownloadScheduler,
        )
        val model = DownloadsViewModel(repo, { false }, {}).track()

        assertEquals(1, repo.savedSongs.first().count { it.state == DownloadState.DONE })
        assertEquals(2, model.downloadedSongCount.first())
        storage.transaction { storage.downloads().update(pending.copy(state = DownloadState.DONE)) }
        assertEquals(3, model.downloadedSongCount.first())
    }

    private fun repository(client: suspend () -> LibraryClient) =
        OfflineRepository(FakeOfflineStorage(), OfflineFileStore(folder.root), client, NoOpDownloadScheduler)
}
