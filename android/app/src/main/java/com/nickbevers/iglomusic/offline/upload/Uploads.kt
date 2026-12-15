package com.nickbevers.iglomusic.offline.upload

import android.content.ContentResolver
import android.net.Uri
import com.nickbevers.iglomusic.library.LibraryConnection
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.library.UploadState
import com.nickbevers.iglomusic.offline.download.WorkManagerDownloadScheduler
import com.nickbevers.iglomusic.offline.requireConnected
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal class Uploads(
    private val dao: UploadDao,
    private val connection: LibraryConnection,
    private val scheduler: WorkManagerDownloadScheduler,
    private val scope: CoroutineScope,
    resolver: ContentResolver,
) {
    val messages = MutableSharedFlow<UploadState>(extraBufferCapacity = 8)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val rows = connection.uploadPins().distinctUntilChanged().flatMapLatest { pin ->
        if (pin == null) flowOf(emptyMap()) else dao.observe(pin).map { rows -> rows.associateBy { it.id } }
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyMap())

    val libraryIds = rows.map { songs ->
        buildMap { songs.values.forEach { song -> song.libraryId?.let { put(song.id, it) } } }
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyMap())

    val engine = UploadEngine(dao, { song ->
        val pin = song.uploadPin ?: throw LibraryError.TrustRequired()
        if (connection.uploadPin() != pin) throw LibraryError.TrustRequired()
        val address = connection.resolveUpload(pin).requireConnected().address
        connection.uploadClient(address, pin).upload(song.name, song.size) {
            resolver.openInputStream(Uri.parse(song.uri))
        }
    }, { messages.tryEmit(it) })

    fun paired() = connection.uploadPin() != null

    fun enqueue(ids: List<String>) {
        val pin = connection.uploadPin() ?: return
        scope.launch {
            ids.chunked(500).forEach { dao.queue(it, pin) }
            scheduler.enqueueUploads()
            messages.tryEmit(UploadState.QUEUED)
        }
    }
}
