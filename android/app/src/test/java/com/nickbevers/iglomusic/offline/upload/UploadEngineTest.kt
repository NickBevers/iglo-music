package com.nickbevers.iglomusic.offline.upload

import androidx.work.NetworkType
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.library.UploadResult
import com.nickbevers.iglomusic.library.UploadState
import com.nickbevers.iglomusic.offline.db.DownloadProgress
import com.nickbevers.iglomusic.offline.download.transferNetwork
import com.nickbevers.iglomusic.offline.phone.PhoneSong
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class UploadEngineTest {
    @Test
    fun recordsUploadsAndDuplicatesWithTheirLibraryIds() = runTest {
        val dao = Songs()
        val messages = mutableListOf<UploadState>()
        val progress = mutableListOf<DownloadProgress>()
        val engine = UploadEngine(dao, {
            assertEquals(UploadState.UPLOADING, dao.rows[it.id]?.uploadState)
            UploadResult(if (it.id == "one") UploadState.DONE else UploadState.DUPLICATE, "saved-${it.id}")
        }, { messages.add(it) })
        assertEquals(UploadEngine.Outcome.FINISHED, engine.run { progress.add(it) })
        assertEquals(listOf(DownloadProgress(0, 2), DownloadProgress(1, 2)), progress)
        assertEquals(listOf(UploadState.DONE, UploadState.DUPLICATE), messages)
        assertEquals(messages, dao.rows.values.map { it.uploadState })
        assertEquals(listOf("saved-one", "saved-two"), dao.rows.values.map { it.libraryId })
        assertEquals(0, dao.pending())
    }

    @Test
    fun retriesOnlyNetworkFailuresAndContinuesAfterRejection() = runTest {
        val dao = Songs()
        val offline = UploadEngine(dao, { throw LibraryError.Unreachable() }, { error("Premature result") })
        assertEquals(UploadEngine.Outcome.RETRY, offline.run {})
        assertEquals(UploadState.QUEUED, dao.rows["one"]?.uploadState)
        val online = UploadEngine(dao, {
            if (it.id == "one") throw LibraryError.WrongToken()
            UploadResult(UploadState.SERVER)
        }, {})
        assertEquals(UploadEngine.Outcome.FINISHED, online.run {})
        assertEquals(listOf(UploadState.WRONG_TOKEN, UploadState.SERVER), dao.rows.values.map { it.uploadState })
    }

    @Test
    fun mobileDataOffRequiresUnmeteredTransfers() {
        assertEquals(NetworkType.UNMETERED, transferNetwork(false))
        assertEquals(NetworkType.CONNECTED, transferNetwork(true))
    }

    private class Songs : UploadDao {
        val rows = listOf("one", "two").associateWith {
            PhoneSong(it, "tree", it, "uri", "a.mp3", 1, 2, it, "", "", "", "", "", 0, 0, 0, "", 0.0, 0,
                "pin", UploadState.QUEUED)
        }.toMutableMap()

        override fun observe(pin: String): Flow<List<UploadRow>> = error("Unused")
        override suspend fun queue(ids: List<String>, pin: String): Int = error("Unused")
        override suspend fun pending() = rows.values.count { it.uploadState == UploadState.QUEUED }
        override suspend fun next() = rows.values.firstOrNull { it.uploadState == UploadState.QUEUED }
        override suspend fun record(
            id: String, pin: String, name: String, size: Long?, modified: Long?, state: UploadState, libraryId: String?,
        ): Int {
            rows[id] = rows.getValue(id).copy(uploadState = state, libraryId = libraryId)
            return 1
        }
    }
}
