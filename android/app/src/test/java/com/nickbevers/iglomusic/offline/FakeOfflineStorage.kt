package com.nickbevers.iglomusic.offline

import com.nickbevers.iglomusic.offline.db.CoverDao
import com.nickbevers.iglomusic.offline.db.CoverEntity
import com.nickbevers.iglomusic.offline.db.DownloadDao
import com.nickbevers.iglomusic.offline.db.DownloadedTrack
import com.nickbevers.iglomusic.offline.db.DownloadEntity
import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.OfflineStorage
import com.nickbevers.iglomusic.offline.db.PinCompletion
import com.nickbevers.iglomusic.offline.db.PinDao
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.offline.db.PinProgress
import com.nickbevers.iglomusic.offline.db.PinTrackEntity
import com.nickbevers.iglomusic.offline.db.SavedSong
import com.nickbevers.iglomusic.offline.db.TrackDao
import com.nickbevers.iglomusic.offline.db.TrackEntity
import com.nickbevers.iglomusic.offline.db.TrackPinOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

internal class FakeOfflineStorage : OfflineStorage {
    private val pinRows = mutableMapOf<Pair<PinKind, String>, PinEntity>()
    private val links = mutableListOf<PinTrackEntity>()
    val trackRows = mutableMapOf<String, TrackEntity>()
    val downloadRows = mutableMapOf<String, DownloadEntity>()
    val coverRows = mutableMapOf<Pair<String, Int>, CoverEntity>()
    private val revision = MutableStateFlow(0)
    var downloadedQueries = 0
        private set
    var trackObservers = 0
        private set
    var browseTagWrites = 0
        private set

    override fun trackChanges() = flow {
        trackObservers++
        try {
            emitAll(revision.map { trackRows.toMap() }.distinctUntilChanged().map { setOf("track") })
        } finally {
            trackObservers--
        }
    }

    override fun changes() = revision.map { emptySet<String>() }

    override suspend fun <T> transaction(block: suspend () -> T): T =
        block().also { revision.update { it + 1 } }

    override fun pins(): PinDao = object : PinDao {
        override fun observePins() = revision.map { pinRows.values.toList() }
        override fun observeTrackOwners() = revision.map {
            trackOwners()
        }

        override suspend fun findTrackOwner(trackId: String) =
            trackOwners().firstOrNull { it.trackId == trackId }?.title

        private fun trackOwners() = links.filter { it.kind != PinKind.SONG }
            .sortedWith(compareBy({ it.kind }, { pinRows.getValue(it.kind to it.key).createdAt }, { it.key }))
            .map { TrackPinOwner(it.trackId, pinRows.getValue(it.kind to it.key).title) }

        override fun observeSavedSongs() = revision.map {
            pinRows.values.filter { it.kind == PinKind.SONG }
                .sortedWith(compareBy({ it.createdAt }, { it.key }))
                .map { pin ->
                    val track = linksFor(pin.kind, pin.key).singleOrNull()?.let { trackRows[it.trackId] }
                    val download = track?.let { downloadRows[it.id] }
                    SavedSong(
                        pin.key, track?.title ?: pin.title, track?.artist ?: pin.subtitle, track?.album,
                        track?.albumId, track?.durationSec, download?.state, download?.error, pin.missingSince,
                    )
                }
        }

        override suspend fun find(kind: PinKind, key: String) = pinRows[kind to key]
        override suspend fun hasPins() = pinRows.isNotEmpty()

        override fun observeGroupCompletion() = observePins().map { pins ->
            pins.filter { it.kind != PinKind.SONG }
                .sortedWith(compareBy({ it.createdAt }, { it.kind.name }, { it.key }))
                .map { pin ->
                    PinCompletion(pin, linksFor(pin.kind, pin.key).all { downloadRows[it.trackId]?.state == DownloadState.DONE })
                }
        }

        override fun observePendingPins() = revision.map {
            pinRows.values.any { pin ->
                val states = linksFor(pin.kind, pin.key).map { downloadRows[it.trackId]?.state }
                states.none { it == DownloadState.FAILED } && states.any { it != DownloadState.DONE }
            }
        }

        override suspend fun upsert(pin: PinEntity) {
            pinRows[pin.kind to pin.key] = pin
        }

        override suspend fun delete(kind: PinKind, key: String): Int {
            pinRows.remove(kind to key) ?: return 0
            clearTracks(kind, key)
            return 1
        }

        override suspend fun clearTracks(kind: PinKind, key: String) {
            links.removeAll { it.kind == kind && it.key == key }
        }

        override suspend fun forgetTracks(trackIds: List<String>) {
            links.removeAll { it.trackId in trackIds }
        }

        override suspend fun insertTracks(tracks: List<PinTrackEntity>) {
            links.addAll(tracks)
        }

        override suspend fun tracks(kind: PinKind, key: String) =
            linksFor(kind, key).map { trackRows.getValue(it.trackId) }

        override fun observeProgress(kind: PinKind, key: String) = revision.map {
            if (kind to key !in pinRows) return@map emptyList()
            linksFor(kind, key).map { link ->
                val row = downloadRows[link.trackId]
                PinProgress(link.trackId, row?.state, row?.bytes, row?.error)
            }.ifEmpty { listOf(PinProgress(null, null, null, null)) }
        }

        private fun linksFor(kind: PinKind, key: String) =
            links.filter { it.kind == kind && it.key == key }.sortedBy { it.position }
    }

    override fun tracks(): TrackDao = object : TrackDao {
        override suspend fun downloaded(): List<DownloadedTrack> {
            downloadedQueries++
            return trackRows.values.mapNotNull { track ->
                downloadRows[track.id]?.takeIf { it.state == DownloadState.DONE }
                    ?.let { DownloadedTrack(track, it.updatedAt) }
            }
        }
        override suspend fun find(id: String) = trackRows[id]

        override suspend fun idsMissingMoveTags() =
            trackRows.values.filter { it.albumArtist == null || it.disc == null }.map { it.id }.sorted()

        override suspend fun fillMoveTags(id: String, albumArtist: String, disc: Int) {
            val row = trackRows[id] ?: return
            if (row.albumArtist == null || row.disc == null) {
                trackRows[id] = row.copy(albumArtist = albumArtist, disc = disc)
            }
        }

        override suspend fun idsMissingBrowseTags() =
            trackRows.values.filter { it.genre == null || it.year == null }.map { it.id }.sorted()

        override suspend fun saveBrowseTags(id: String, genre: String, year: Int) {
            val row = trackRows[id] ?: return
            if (row.genre != genre || row.year != year) {
                trackRows[id] = row.copy(genre = genre, year = year)
                browseTagWrites++
            }
        }

        override suspend fun upsert(tracks: List<TrackEntity>) {
            trackRows.putAll(tracks.associateBy { it.id })
        }

        override suspend fun awaitingDownload() = trackRows.values.filter { track ->
            val state = downloadRows[track.id]?.state
            state in setOf(DownloadState.QUEUED, DownloadState.RUNNING, DownloadState.FAILED) &&
                track.albumArtist != null && track.disc != null && links.any { it.trackId == track.id }
        }

        override suspend fun unused() = trackRows.values.filter { track ->
            links.none { it.trackId == track.id }
        }

        override suspend fun deleteUnused() {
            unused().forEach {
                trackRows.remove(it.id)
                downloadRows.remove(it.id)
            }
        }
    }

    override fun downloads(): DownloadDao = object : DownloadDao {
        override fun observeDoneTrackIds() = revision.map {
            downloadRows.values.filter { it.state == DownloadState.DONE }.map { it.trackId }
        }


        override suspend fun find(trackId: String) = downloadRows[trackId]
        override suspend fun nextQueued() = downloadRows.values.firstOrNull { it.state == DownloadState.QUEUED }

        override suspend fun requeueRunning() {
            downloadRows.replaceAll { _, row ->
                if (row.state == DownloadState.RUNNING) row.copy(state = DownloadState.QUEUED) else row
            }
        }

        override suspend fun failPending(reason: String, timestamp: Long) {
            downloadRows.replaceAll { _, row ->
                if (row.state == DownloadState.QUEUED || row.state == DownloadState.RUNNING) {
                    row.copy(state = DownloadState.FAILED, error = reason, updatedAt = timestamp)
                } else row
            }
        }

        override suspend fun pendingCount() = downloadRows.values.count {
            it.state == DownloadState.QUEUED || it.state == DownloadState.RUNNING
        }

        override suspend fun upsert(download: DownloadEntity) {
            downloadRows[download.trackId] = download
        }

        override suspend fun update(download: DownloadEntity): Int {
            if (download.trackId !in downloadRows) return 0
            upsert(download)
            return 1
        }
    }

    override fun covers(): CoverDao = object : CoverDao {
        override suspend fun nextQueued() = coverRows.values.firstOrNull { it.state == DownloadState.QUEUED }

        override suspend fun find(albumId: String, size: Int) = coverRows[albumId to size]

        override suspend fun requeueRunning() {
            coverRows.replaceAll { _, row ->
                if (row.state == DownloadState.RUNNING) row.copy(state = DownloadState.QUEUED) else row
            }
        }

        override suspend fun failPending() {
            coverRows.replaceAll { _, row ->
                if (row.state == DownloadState.QUEUED || row.state == DownloadState.RUNNING) {
                    row.copy(state = DownloadState.FAILED)
                } else row
            }
        }

        override suspend fun retryFailed(albumId: String) {
            coverRows.replaceAll { _, row ->
                if (row.albumId == albumId && row.state == DownloadState.FAILED) {
                    row.copy(state = DownloadState.QUEUED)
                } else row
            }
        }

        override suspend fun insertMissing(covers: List<CoverEntity>) {
            covers.forEach { coverRows.putIfAbsent(it.albumId to it.size, it) }
        }

        override suspend fun update(cover: CoverEntity): Int {
            val key = cover.albumId to cover.size
            if (key !in coverRows) return 0
            coverRows[key] = cover
            return 1
        }

        override suspend fun unused() = coverRows.values.filter { cover ->
            trackRows.values.none { it.albumId == cover.albumId }
        }

        override suspend fun deleteUnused() {
            unused().forEach { coverRows.remove(it.albumId to it.size) }
        }
    }
}
