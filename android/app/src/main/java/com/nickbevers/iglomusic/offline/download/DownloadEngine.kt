package com.nickbevers.iglomusic.offline.download

import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.offline.FileStore
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.offline.coverPartial
import com.nickbevers.iglomusic.offline.db.CoverEntity
import com.nickbevers.iglomusic.offline.db.DownloadEntity
import com.nickbevers.iglomusic.offline.db.DownloadProgress
import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.OfflineStorage
import com.nickbevers.iglomusic.offline.db.TrackEntity
import com.nickbevers.iglomusic.offline.isRegularFile
import com.nickbevers.iglomusic.offline.moveFileAtomically
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class DownloadEngine(
    private val storage: OfflineStorage,
    private val files: FileStore,
    private val repo: OfflineRepository,
    private val connect: suspend () -> LibraryClient,
    private val now: () -> Long = System::currentTimeMillis,
) {
    enum class Outcome { FINISHED, RETRY }

    private val runs = Mutex()
    private val downloads = storage.downloads()
    private val covers = storage.covers()

    suspend fun run(onProgress: suspend (DownloadProgress) -> Unit = {}): Outcome = runs.withLock {
        repo.withStorageLock {
            resetRunning()
            repo.removeOrphanFiles()
        }
        var done = 0
        var showProgress = true
        suspend fun report(progress: DownloadProgress) {
            if (!showProgress) return
            try {
                onProgress(progress)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: IllegalStateException) {
                // Android can deny foreground service starts from the background.
                showProgress = false
            }
        }

        var client: LibraryClient? = null
        suspend fun library(): LibraryClient = client ?: connect().also { client = it }
        try {
            while (true) {
                val song = claimSong()
                if (song != null) {
                    try {
                        val pending = repo.withStorageLock { downloads.pendingCount() }
                        report(DownloadProgress(done, done + pending))
                        if (downloadSong(library(), song)) done++
                    } catch (error: LibraryError.Server) {
                        if (error.retryable) {
                            if (repo.withStorageLock { runningSong(song) != null }) throw error
                        } else finishSong(song, DownloadState.FAILED, error.message)
                    } catch (error: DownloadFileError) {
                        finishSong(song, DownloadState.FAILED, error.message)
                    } catch (error: LibraryError) {
                        if (repo.withStorageLock { runningSong(song) != null }) throw error
                    } finally {
                        finishSong(song, DownloadState.QUEUED)
                    }
                    continue
                }

                val cover = claimCover() ?: break
                try {
                    report(DownloadProgress(done, done))
                    val image = library().cover(cover.albumId, cover.size)
                    publishCover(cover, image)
                } catch (error: LibraryError.Server) {
                    if (error.retryable) throw error
                    finishCover(cover, DownloadState.FAILED)
                } catch (_: DownloadFileError) {
                    finishCover(cover, DownloadState.FAILED)
                } finally {
                    finishCover(cover, DownloadState.QUEUED)
                }
            }
            Outcome.FINISHED
        } catch (cancellation: CancellationException) {
            withContext(NonCancellable) { repo.withStorageLock { resetRunning() } }
            throw cancellation
        } catch (error: LibraryError) {
            if (error is LibraryError.Unreachable || error is LibraryError.ResponseRead ||
                (error is LibraryError.Server && error.retryable)
            ) return@withLock Outcome.RETRY
            repo.withStorageLock {
                storage.transaction {
                    downloads.failPending(error.message.orEmpty(), now())
                    covers.failPending()
                }
            }
            Outcome.FINISHED
        }
    }

    private suspend fun resetRunning() = storage.transaction {
        downloads.requeueRunning()
        covers.requeueRunning()
    }

    private data class Song(val row: DownloadEntity, val track: TrackEntity, val partial: File)

    private suspend fun claimSong(): Song? = repo.withDownloadClaimsLock {
        repo.withStorageLock {
            val row = downloads.nextQueued() ?: return@withStorageLock null
            val track = checkNotNull(storage.tracks().find(row.trackId))
            val partial = files.partialSong(track.id, track.extension)
            val running = row.copy(state = DownloadState.RUNNING, updatedAt = now())
            downloads.update(running)
            Song(running, track, partial)
        }
    }

    private suspend fun downloadSong(client: LibraryClient, song: Song): Boolean {
        val transfer = client.downloadSong(
            song.track.id,
            song.partial.savedLength(),
            song.row.validator,
            open = { response ->
                repo.withStorageLock {
                    val current = runningSong(song) ?: return@withStorageLock null
                    // Clear old bytes before recording a new validator.
                    if (response.offset == 0L) fileOperation { Files.deleteIfExists(song.partial.toPath()) }
                    else if (song.partial.savedLength() != response.offset) throw LibraryError.Unreachable()
                    downloads.update(
                        current.copy(
                            bytes = response.offset,
                            total = response.total,
                            validator = response.validator,
                            updatedAt = now(),
                        ),
                    )
                    fileOperation {
                        Files.createDirectories(song.partial.toPath().parent)
                        FileOutputStream(song.partial, response.offset > 0)
                    }
                }
            },
            progress = { bytes ->
                repo.withStorageLock {
                    val current = runningSong(song) ?: return@withStorageLock false
                    downloads.update(current.copy(bytes = bytes, updatedAt = now())) > 0
                }
            },
        ) ?: return false

        return repo.withStorageLock {
            val current = runningSong(song) ?: return@withStorageLock false
            withContext(NonCancellable) {
                if (!song.partial.isRegularFile() || song.partial.length() != transfer.total) {
                    throw LibraryError.Unreachable()
                }
                move(song.partial, files.song(song.track.id, song.track.extension))
                downloads.update(
                    current.copy(state = DownloadState.DONE, bytes = transfer.total, updatedAt = now()),
                ) > 0
            }
        }
    }

    // A pin can reuse a finished file and complete this row while the response is open.
    private suspend fun runningSong(song: Song): DownloadEntity? =
        downloads.find(song.track.id)?.takeIf { it.state == DownloadState.RUNNING }

    private suspend fun finishSong(song: Song, state: DownloadState, error: String? = null) =
        withContext(NonCancellable) {
            repo.withStorageLock {
                val current = runningSong(song) ?: return@withStorageLock
                downloads.update(
                    current.copy(state = state, bytes = song.partial.savedLength(), error = error, updatedAt = now()),
                )
            }
        }

    private suspend fun claimCover(): CoverEntity? = repo.withStorageLock {
        val row = covers.nextQueued() ?: return@withStorageLock null
        row.copy(state = DownloadState.RUNNING).also { covers.update(it) }
    }

    private suspend fun publishCover(cover: CoverEntity, image: ByteArray?) = repo.withStorageLock {
        if (covers.find(cover.albumId, cover.size)?.state != DownloadState.RUNNING) return@withStorageLock
        withContext(NonCancellable) {
            val target = files.cover(cover.albumId, cover.size)
            val partial = target.coverPartial()
            fileOperation {
                try {
                    if (image != null) {
                        Files.createDirectories(target.toPath().parent)
                        FileOutputStream(partial).use { output ->
                            output.write(image)
                            output.fd.sync()
                        }
                        move(partial, target)
                    }
                } finally {
                    Files.deleteIfExists(partial.toPath())
                }
            }
            covers.update(cover.copy(state = DownloadState.DONE))
        }
    }

    private suspend fun finishCover(cover: CoverEntity, state: DownloadState) = withContext(NonCancellable) {
        repo.withStorageLock {
            if (covers.find(cover.albumId, cover.size)?.state == DownloadState.RUNNING) {
                covers.update(cover.copy(state = state))
            }
        }
    }

    private fun File.savedLength(): Long = if (isRegularFile()) length() else 0L

    private fun move(partial: File, target: File) = fileOperation {
        moveFileAtomically(partial, target)
    }
}
