package com.nickbevers.iglomusic.ui.downloads

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.offline.OfflineDownloadSettings
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.offline.SongRemoval
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.offline.sync.PinSync
import com.nickbevers.iglomusic.offline.sync.SyncPaused
import com.nickbevers.iglomusic.offline.sync.SyncScheduler
import com.nickbevers.iglomusic.offline.sync.SyncState
import com.nickbevers.iglomusic.offline.sync.message
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal class DownloadsViewModel(
    val repository: OfflineRepository,
    private val readMobileData: () -> Boolean,
    private val writeMobileData: suspend (Boolean) -> Unit,
    val syncStatus: StateFlow<SyncState> = MutableStateFlow(SyncState()),
    private val requestSync: suspend () -> Unit = {},
) : ViewModel() {
    constructor(
        repository: OfflineRepository,
        settings: OfflineDownloadSettings,
        sync: PinSync,
        scheduler: SyncScheduler,
    ) : this(repository, { settings.downloadOnMobileData }, settings::setDownloadOnMobileData, sync.status, scheduler::syncNow)

    private val eventsChannel = Channel<Event>(Channel.BUFFERED)
    val events = eventsChannel.receiveAsFlow()

    private val busyPins = MutableStateFlow<Set<Pair<PinKind, String>>>(emptySet())
    val busy = busyPins.asStateFlow()
    val trackDownloads = combine(
        repository.downloadedTrackIds,
        repository.songPinIds,
        repository.trackPinOwners,
        busy,
        ::TrackDownloads,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val downloadedSongCount = repository.downloadedTrackIds.map { it.size }.distinctUntilChanged()

    private val mobileData = MutableStateFlow(readMobileData())
    val downloadOnMobileData = mobileData.asStateFlow()
    private val saving = MutableStateFlow(false)
    val savingMobileData = saving.asStateFlow()

    fun pin(item: PinEntity) = changePin(item, R.string.download_start_error) {
        repository.pin(item.kind, item.key, item.title, item.subtitle)
        eventsChannel.send(Event.PinSaved)
    }

    fun refresh(item: PinEntity) = changePin(item, R.string.download_refresh_error) {
        repository.resolve(item)
    }

    fun remove(item: PinEntity) = changePin(item, R.string.download_remove_error) {
        repository.unpin(item.kind, item.key)
    }

    fun removeSong(item: PinEntity, allowFileRemoval: Boolean) = changePin(item, R.string.download_remove_error) {
        when (val result = repository.removeSong(item.key, allowFileRemoval)) {
            is SongRemoval.Kept -> eventsChannel.send(Event.Message(R.string.download_song_kept, result.owner))
            SongRemoval.NeedsConfirmation -> eventsChannel.send(Event.Message(R.string.download_song_no_longer_shared))
            SongRemoval.Removed, SongRemoval.Missing -> Unit
        }
    }

    fun syncNow() {
        viewModelScope.launch {
            try {
                requestSync()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                eventsChannel.send(Event.Error(R.string.download_sync_start_error))
            }
        }
    }

    fun setDownloadOnMobileData(allowed: Boolean) {
        if (saving.value) return
        saving.value = true
        viewModelScope.launch {
            try {
                writeMobileData(allowed)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                eventsChannel.send(Event.Error(R.string.download_setting_error))
            } finally {
                mobileData.value = readMobileData()
                saving.value = false
            }
        }
    }

    private fun changePin(item: PinEntity, @StringRes fallback: Int, action: suspend () -> Unit) {
        val key = item.kind to item.key
        if (key in busyPins.value) return
        busyPins.value += key
        viewModelScope.launch {
            try {
                action()
            } catch (error: SyncPaused) {
                eventsChannel.send(Event.Message(error.result.message()))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                eventsChannel.send(Event.Error((error as? LibraryError)?.stringRes() ?: fallback))
            } finally {
                busyPins.value -= key
            }
        }
    }

    sealed interface Event {
        data object PinSaved : Event
        data class Message(@StringRes val message: Int, val title: String? = null) : Event
        data class Error(@StringRes val message: Int) : Event
    }
}
