package com.nickbevers.iglomusic

import android.app.Application
import com.nickbevers.iglomusic.library.LibraryConnection
import com.nickbevers.iglomusic.offline.OfflineDownloadSettings
import com.nickbevers.iglomusic.offline.OfflineFileStore
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.offline.connectedClient
import com.nickbevers.iglomusic.offline.db.OfflineDatabase
import com.nickbevers.iglomusic.offline.download.DownloadEngine

class IgloMusicApplication : Application() {
    val downloadSettings by lazy { OfflineDownloadSettings(this) }

    private val database by lazy { OfflineDatabase.open(this) }
    private val files by lazy { OfflineFileStore(filesDir) }
    private val connection by lazy { LibraryConnection(this) }

    val offlineRepository by lazy {
        OfflineRepository(database, files, connection, downloadSettings.scheduler)
    }

    internal val downloadEngine by lazy {
        DownloadEngine(database, files, offlineRepository, { connection.connectedClient(homeFirst = true) })
    }
}
