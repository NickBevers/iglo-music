package com.nickbevers.iglomusic.ui.downloads

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.offline.OfflineDownloadSettings
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

internal class DownloadsViewModel(
    val repository: OfflineRepository,
    private val readMobileData: () -> Boolean,
    private val writeMobileData: suspend (Boolean) -> Unit,
) : ViewModel() {
    constructor(repository: OfflineRepository, settings: OfflineDownloadSettings) : this(
        repository,
        { settings.downloadOnMobileData },
        settings::setDownloadOnMobileData,
    )

    private val eventsChannel = Channel<Event>(Channel.BUFFERED)
    val events = eventsChannel.receiveAsFlow()

    private val busyPins = MutableStateFlow<Set<Pair<PinKind, String>>>(emptySet())
    val busy = busyPins.asStateFlow()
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
        data class Error(@StringRes val message: Int) : Event
    }
}
