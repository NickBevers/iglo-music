package com.nickbevers.iglomusic

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import com.nickbevers.iglomusic.library.LibraryConnection
import com.nickbevers.iglomusic.library.defaultNetwork
import com.nickbevers.iglomusic.offline.OfflineDownloadSettings
import com.nickbevers.iglomusic.offline.OfflineFileStore
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.offline.connectedClient
import com.nickbevers.iglomusic.offline.db.OfflineDatabase
import com.nickbevers.iglomusic.offline.download.DownloadEngine
import com.nickbevers.iglomusic.offline.requireConnected
import com.nickbevers.iglomusic.offline.playlists.PlaylistRepository
import com.nickbevers.iglomusic.offline.sync.PinSync
import com.nickbevers.iglomusic.offline.sync.PreferenceSyncStore
import com.nickbevers.iglomusic.offline.sync.SyncScheduler
import com.nickbevers.iglomusic.playback.LocalPlaybackController
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.playback.QueueStore
import com.nickbevers.iglomusic.playback.StreamingAccess
import com.nickbevers.iglomusic.settings.StreamingSettings
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class IgloMusicApplication : Application() {
    val downloadSettings by lazy { OfflineDownloadSettings(this) }
    val streamingSettings by lazy { StreamingSettings(this) }

    private val playbackScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    internal lateinit var defaultNetwork: SharedFlow<Network?>
        private set
    internal val queueStore by lazy { QueueStore(File(filesDir, "playback-queue.json"), playbackScope) }
    internal val streamingAccess by lazy {
        StreamingAccess(getSystemService(ConnectivityManager::class.java), streamingSettings, connection)
    }

    /** Collect the controller's state with the screen lifecycle to observe the local session. */
    val playbackController: PlaybackController by lazy {
        LocalPlaybackController(
            this,
            playbackScope,
            offlineRepository.downloadedTrackIds,
            streamingAccess.reachable.stateIn(playbackScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), false),
            streamingAccess::libraryTrackIds,
        )
    }

    private val database by lazy { OfflineDatabase.open(this) }
    private val files by lazy { OfflineFileStore(filesDir) }
    private val connection by lazy { LibraryConnection(this) }

    val offlineRepository by lazy {
        OfflineRepository(
            database, files, { connection.connectedClient() }, downloadSettings.scheduler,
            playlistDao = database.playlists(),
            loadPlaylistForPin = { playlistRepository.loadForPin(it) },
            onTracksMoved = { ids -> withContext(Dispatchers.Main) { queueStore.remapTracks(ids) } },
            browseScope = playbackScope,
        )
    }

    internal val syncScheduler by lazy { SyncScheduler(this) }
    internal val playlistRepository: PlaylistRepository by lazy {
        PlaylistRepository(database, database.playlists(), offlineRepository, ::syncConnection, syncScheduler::syncAfterPlaylistEdit)
    }

    private suspend fun syncConnection() = connection.requireConnected().let { connected ->
        connection.client(connected.address) to connected.status
    }

    internal val pinSync by lazy {
        PinSync(
            offlineRepository,
            connect = ::syncConnection,
            store = PreferenceSyncStore(this),
            playlists = playlistRepository,
        )
    }

    override fun onCreate() {
        super.onCreate()
        defaultNetwork = getSystemService(ConnectivityManager::class.java).defaultNetwork()
            .shareIn(playbackScope, SharingStarted.Eagerly, replay = 1)
        syncScheduler.schedulePeriodic()
        playbackScope.launch { offlineRepository.watchQueueMoves() }
    }

    internal val downloadEngine by lazy {
        DownloadEngine(database, files, offlineRepository, { connection.connectedClient(homeFirst = true) })
    }
}
