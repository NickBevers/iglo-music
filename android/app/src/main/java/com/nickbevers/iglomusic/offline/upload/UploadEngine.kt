package com.nickbevers.iglomusic.offline.upload

import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.library.UploadResult
import com.nickbevers.iglomusic.library.UploadState
import com.nickbevers.iglomusic.offline.db.DownloadProgress
import com.nickbevers.iglomusic.offline.phone.PhoneSong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal class UploadEngine(
    private val dao: UploadDao,
    private val upload: suspend (PhoneSong) -> UploadResult,
    private val notify: (UploadState) -> Unit,
) {
    enum class Outcome { FINISHED, RETRY }

    suspend fun run(progress: suspend (DownloadProgress) -> Unit): Outcome {
        val total = dao.pending()
        repeat(total) { index ->
            val song = dao.next() ?: return Outcome.FINISHED
            progress(DownloadProgress(index, total))
            suspend fun record(state: UploadState, id: String? = null) = dao.record(
                song.id, checkNotNull(song.uploadPin), song.name, song.size, song.modified, state, id,
            ) != 0
            if (!record(UploadState.UPLOADING)) return@repeat
            val result = try {
                upload(song)
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable) { record(UploadState.QUEUED) }
                throw cancelled
            } catch (error: LibraryError) {
                when (error) {
                    is LibraryError.Unreachable, is LibraryError.ResponseRead -> {
                        record(UploadState.QUEUED)
                        return Outcome.RETRY
                    }
                    is LibraryError.WrongToken, is LibraryError.KeyChanged, is LibraryError.TrustRequired ->
                        UploadResult(UploadState.WRONG_TOKEN)
                    is LibraryError.Server -> UploadResult(UploadState.SERVER)
                    is LibraryError.NotALibrary -> UploadResult(UploadState.INVALID_RESPONSE)
                }
            }
            if (record(result.state, result.trackId)) notify(result.state)
        }
        return Outcome.FINISHED
    }
}
