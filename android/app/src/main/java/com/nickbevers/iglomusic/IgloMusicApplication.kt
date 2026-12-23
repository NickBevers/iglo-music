package com.nickbevers.iglomusic

import com.nickbevers.iglomusic.offline.upload.Uploads
import com.nickbevers.iglomusic.offline.phone.PhoneMusic
import com.nickbevers.iglomusic.offline.phone.isPhoneId
import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import com.nickbevers.iglomusic.connection.PlayerConnection
import com.nickbevers.iglomusic.library.LibraryConnection
import com.nickbevers.iglomusic.library.LibraryDeletes
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.library.defaultNetwork
import com.nickbevers.iglomusic.offline.OfflineDownloadSettings
import com.nickbevers.iglomusic.offline.OfflineFileStore
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.offline.connectedClient
import com.nickbevers.iglomusic.offline.db.OfflineDatabase
import com.nickbevers.iglomusic.offline.history.ListeningHistory
import com.nickbevers.iglomusic.offline.download.DownloadEngine
import com.nickbevers.iglomusic.offline.requireConnected
import com.nickbevers.iglomusic.offline.playlists.PlaylistRepository
import com.nickbevers.iglomusic.offline.sync.PinSync
import com.nickbevers.iglomusic.offline.sync.PreferenceSyncStore
import com.nickbevers.iglomusic.offline.sync.SyncScheduler
import com.nickbevers.iglomusic.playback.Handoff
import com.nickbevers.iglomusic.playback.LocalPlaybackController
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.playback.PlaybackMode
import com.nickbevers.iglomusic.playback.PlaybackRouter
import com.nickbevers.iglomusic.playback.QueueStore
import com.nickbevers.iglomusic.playback.StreamingAccess
import com.nickbevers.iglomusic.playback.remote.PiQueueContext
import com.nickbevers.iglomusic.playback.remote.RemotePlaybackController
import com.nickbevers.iglomusic.settings.StreamingSettings
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

open class IgloMusicApplication : Application() {
    val downloadSettings by lazy { OfflineDownloadSettings(this) }
    val streamingSettings by lazy { StreamingSettings(this) }

    private val playbackScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    internal lateinit var defaultNetwork: SharedFlow<Network?>
        private set
    internal val queueStore by lazy { QueueStore(File(filesDir, "playback-queue.json"), playbackScope) }
    internal val streamingAccess by lazy {
        StreamingAccess(getSystemService(ConnectivityManager::class.java), streamingSettings, connection)
    }

    internal val playerConnection by lazy { PlayerConnection(this) }

    private val localPlayback by lazy {
        LocalPlaybackController(
            this,
            playbackScope,
            kotlinx.coroutines.flow.combine(offlineRepository.downloadedTrackIds, phoneMusic.catalog) { downloads, phone ->
                downloads + phone.tracks().map { it.id }
            },
            streamingAccess.reachable.shareIn(playbackScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), 1),
            streamingAccess::libraryTrackIds,
        )
    }

    internal val remotePlayback by lazy {
        RemotePlaybackController(
            playbackScope, playerConnection, getSystemService(ConnectivityManager::class.java), streamingAccess,
            listeningHistory, PiQueueContext(getSharedPreferences("pi_queue_context", MODE_PRIVATE)),
            phoneMessage = { getString(R.string.phone_pi) }, phoneIds = uploads.libraryIds,
        )
    }

    internal val playbackRouter by lazy {
        val preferences = getSharedPreferences("playback_mode", MODE_PRIVATE)
        val mode = if (preferences.getBoolean("remote", false)) PlaybackMode.REMOTE else PlaybackMode.LOCAL
        PlaybackRouter(playbackScope, localPlayback, remotePlayback, mode) {
            withContext(Dispatchers.IO) {
                if (!preferences.edit().putBoolean("remote", it == PlaybackMode.REMOTE).commit()) {
                    throw IOException("Could not save playback mode.")
                }
            }
        }
    }

    val playbackController: PlaybackController get() = playbackRouter

    internal val handoff by lazy {
        Handoff(localPlayback, remotePlayback::withHandoff, streamingAccess::libraryTrackIds,
            { uploads.libraryIds.value }, playbackRouter::select)
    }

    internal open val offlineDatabaseName: String? get() = "offline.db"
    private val database by lazy { OfflineDatabase.open(this) }
    internal val uploads by lazy {
        Uploads(database.uploads(), connection, downloadSettings.scheduler, playbackScope, contentResolver)
    }
    internal val phoneMusic by lazy { PhoneMusic(this, database.phone(), playbackScope) }
    internal val historyChanges by lazy { database.invalidationTracker.createFlow("play_event") }
    internal val listeningHistory by lazy {
        val preferences = getSharedPreferences("listening_history", MODE_PRIVATE)
        ListeningHistory(
            database.playEvents(), { database.transaction(it) }, playbackScope, System::currentTimeMillis,
            lastPruned = { preferences.getLong("pruned_at", -1).takeIf { it >= 0 } },
            markPruned = { preferences.edit().putLong("pruned_at", it).apply() },
            lastCleared = { preferences.getLong("cleared_at", -1).takeIf { it >= 0 } },
            markCleared = { preferences.edit().putLong("cleared_at", it).apply() },
            reclaimSpace = database::reclaimHistorySpace,
            hasTrack = { if (it.isPhoneId()) database.phone().find(it) != null else database.tracks().find(it) != null },
        )
    }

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

    internal val libraryDeletes by lazy {
        LibraryDeletes(
            connection::canWrite,
            connect = {
                val pin = connection.uploadPin() ?: throw LibraryError.TrustRequired()
                connection.uploadClient(connection.resolveUpload(pin).requireConnected().address, pin)
            },
            forgetPhoneCopies = offlineRepository::forgetDeletedSongs,
            scope = playbackScope,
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
        phoneMusic.scan()
        if (connection.addresses().home != null) syncScheduler.schedulePeriodic()
        playbackScope.launch {
            listeningHistory
            offlineRepository.watchQueueMoves()
        }
    }

    internal val downloadEngine by lazy {
        DownloadEngine(database, files, offlineRepository, { connection.connectedClient(homeFirst = true) })
    }
}
