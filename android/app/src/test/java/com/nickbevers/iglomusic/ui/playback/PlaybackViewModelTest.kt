package com.nickbevers.iglomusic.ui.playback

import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.playback.PlayContext
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.playback.PlaybackRepeat
import com.nickbevers.iglomusic.playback.PlaybackState
import com.nickbevers.iglomusic.playback.PlaybackStatus
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.playback.SkippedTrack
import com.nickbevers.iglomusic.library.SongIndex
import com.nickbevers.iglomusic.library.SongSort
import com.nickbevers.iglomusic.ui.confirmationsheet.ConfirmationSheetState
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackViewModelTest {
    private val first = PlaybackTrack.from(track("a", "Alpha", "Zoë"))
    private val second = PlaybackTrack.from(track("b", "Beta", "Café"))
    private val controller = FakePlaybackController()
    private val model = PlaybackViewModel(controller)

    @Test
    fun mapsQueueTimesAndTransportStates() = runTest {
        val empty = model.ui.first()
        assertFalse(empty.hasQueue)
        assertFalse(empty.canToggle)
        assertFalse(empty.canPrevious)
        assertFalse(empty.canSeek)
        assertFalse(empty.canNext)

        controller.state.value = PlaybackState(
            status = PlaybackStatus.BUFFERING,
            queue = listOf(first, second),
            currentIndex = 0,
            positionMs = 2_500,
            shuffle = true,
        )
        val buffering = model.ui.first()
        assertTrue(buffering.hasQueue)
        assertTrue(buffering.showPause)
        assertTrue(buffering.canToggle)
        assertTrue(buffering.canPrevious)
        assertTrue(buffering.canSeek)
        assertTrue(buffering.canNext)
        assertFalse(buffering.canGoBackOnCover)
        assertTrue(buffering.shuffle)
        assertEquals(first, buffering.track)
        assertEquals(second, buffering.next)
        assertEquals(2_500L, buffering.positionMs)
        assertEquals(7_500L, buffering.remainingMs)
        assertEquals(0.25f, buffering.progress)

        controller.state.value = controller.state.value.copy(
            status = PlaybackStatus.PAUSED, currentIndex = 1, positionMs = 20_000,
        )
        val paused = model.ui.first()
        assertFalse(paused.showPause)
        assertTrue(paused.canGoBackOnCover)
        assertFalse(paused.canNext)
        assertEquals(10_000L, paused.positionMs)
        assertEquals(0L, paused.remainingMs)

        controller.state.value = controller.state.value.copy(repeat = PlaybackRepeat.ALL, positionMs = -1)
        val wrapped = model.ui.first()
        assertEquals(first, wrapped.next)
        assertEquals(0L, wrapped.positionMs)
        assertEquals(PlaybackRepeat.ALL, wrapped.repeat)

        controller.state.value = controller.state.value.copy(status = PlaybackStatus.STOPPED)
        val stopped = model.ui.first()
        assertTrue(stopped.canToggle)
        assertFalse(stopped.canSeek)
    }

    @Test
    fun clearingTheQueueRequiresConfirmation() {
        controller.state.value = PlaybackState(queue = listOf(first, second), currentIndex = 0)
        val sheet = ConfirmationSheetState()
        sheet.open()
        assertTrue(sheet.visible)
        sheet.dismiss()
        sheet.confirm(model.controller::clear)
        assertFalse(sheet.visible)
        assertTrue(model.snapshot().hasQueue)
        assertEquals(0, controller.clears)

        sheet.open()
        sheet.confirm(model.controller::clear)
        sheet.confirm(model.controller::clear)
        assertFalse(sheet.visible)
        assertFalse(model.snapshot().hasQueue)
        assertEquals(1, controller.clears)
    }

    @Test
    fun repeatCyclesAndNoticesAreConsumedOnce() {
        model.cycleRepeat(PlaybackRepeat.OFF)
        model.cycleRepeat(PlaybackRepeat.ALL)
        model.cycleRepeat(PlaybackRepeat.ONE)
        assertEquals(listOf(PlaybackRepeat.ALL, PlaybackRepeat.ONE, PlaybackRepeat.OFF), controller.repeats)

        val skip = PlaybackState(skipped = listOf(SkippedTrack(first.id, first.title)))
        assertEquals(PlaybackViewModel.Notice(skippedTitle = first.title), model.takeNotice(skip))
        assertNull(model.takeNotice(skip.copy(positionMs = 1)))
        val failed = skip.copy(error = "Playback failed.")
        assertEquals(PlaybackViewModel.Notice(error = "Playback failed."), model.takeNotice(failed))
        assertNull(model.takeNotice(failed.copy(positionMs = 2)))
        assertNull(model.takeNotice(PlaybackState()))
        assertNotNull(model.takeNotice(skip))
    }

    @Test
    fun filteredSongsPlayInVisibleSortFromTappedRow() = runTest {
        val songs = SongIndex(
            listOf(track("a", "Alpha", "Zoë"), track("c", "Elsewhere", "Ari", "Other"), track("b", "Beta", "Café")),
            Locale.ENGLISH,
        )
        val filtered = songs.filter(SongSort.ARTIST, "sessions").map(PlaybackTrack::from)
        controller.available.value = setOf(first.id, second.id)

        playbackList(filtered).row(1).play!!.invoke()

        assertEquals(FakePlaybackController.Start(listOf(second, first), 1, false), controller.starts.single())
    }

    @Test
    fun albumRowsUseTheirPositionIncludingDuplicatesAndKeepTheQueueOrder() = runTest {
        controller.available.value = setOf(first.id)
        val album = listOf(first, second, first)
        val playback = playbackList(album, currentId = first.id)

        assertEquals(R.string.local_track_stream_unavailable, playback.row(1).unavailable)
        assertNull(playback.row(1).play)
        assertFalse(playback.row(1).nowPlaying)
        assertTrue(playback.row(2).nowPlaying)
        playback.row(2).play!!.invoke()
        assertEquals(FakePlaybackController.Start(album, 2, false), controller.starts.single())
    }

    @Test
    fun headerStartsAtAPlayableRowAndPassesShuffleWithTheQueue() = runTest {
        val unsupported = second.copy(extension = "wma")
        controller.available.value = setOf(first.id)
        val album = listOf(unsupported, first)
        val playback = playbackList(album)
        assertTrue(playback.canStart)
        assertEquals(R.string.local_track_format, playback.row(0).unavailable)
        playback.start(shuffle = false)
        playback.start(shuffle = true)
        assertEquals(
            listOf(FakePlaybackController.Start(album, 1, false), FakePlaybackController.Start(album, 1, true)),
            controller.starts,
        )

        controller.available.value = emptySet()
        val unavailable = playbackList(listOf(null, first))
        assertFalse(unavailable.canStart)
        assertEquals(R.string.local_track_unavailable, unavailable.row(0).unavailable)
        unavailable.start(shuffle = true)
        assertEquals(2, controller.starts.size)
    }

    @Test
    fun queueAddsSkipUnavailableTracksAndCountMissingPlaylistEntries() {
        val first = PlaybackTrack.from(track("a", "A", "One"))
        val second = PlaybackTrack.from(track("b", "B", "Two"))
        val notices = mutableListOf<QueueAddResult>()
        val playback = PlaybackList(controller, listOf(first, null, second, first), setOf(first.id), null) { notices += it }

        playback.add(next = true, missing = 2)
        playback.add(next = false, index = 2)
        playback.add(next = false, index = 3)

        assertEquals(listOf(true to listOf(first, first), false to listOf(first)), controller.adds)
        assertEquals(listOf(
            QueueAddResult(true, 2, 4), QueueAddResult(false, 0, 1), QueueAddResult(false, 1, 0),
        ), notices)
    }

    private suspend fun playbackList(tracks: List<PlaybackTrack?>, currentId: String? = null) =
        PlaybackList(controller, tracks, controller.playableTracks(tracks.filterNotNull()).first(), currentId)

    private fun track(id: String, title: String, artist: String, album: String = "Sessions") = Track(
        id = id, path = "$id.flac", title = title, artist = artist, albumArtist = artist,
        album = album, albumId = "album", artistId = id, genres = emptyList(), number = 1,
        disc = 1, year = 2026, duration = 10.0, cover = true, bpm = 0.0,
    )
}

private class FakePlaybackController : PlaybackController {
    data class Start(val tracks: List<PlaybackTrack>, val index: Int, val shuffle: Boolean)

    override val state = MutableStateFlow(PlaybackState())
    val available = MutableStateFlow(emptySet<String>())
    override val unavailableQueueIds = MutableStateFlow(emptySet<String>())
    val adds = mutableListOf<Pair<Boolean, List<PlaybackTrack>>>()
    val starts = mutableListOf<Start>()
    val repeats = mutableListOf<PlaybackRepeat>()
    var clears = 0
        private set

    override fun playableTracks(tracks: List<PlaybackTrack>) = available.map { ids ->
        tracks.map { it.id }.filter { it in ids }.toSet()
    }

    override fun play(
        tracks: List<PlaybackTrack>, startIndex: Int, shuffle: Boolean, startPositionMs: Long?, context: PlayContext?,
    ) {
        starts += Start(tracks, startIndex, shuffle)
    }

    override fun addToQueue(tracks: List<PlaybackTrack>, next: Boolean, onAdded: () -> Unit) {
        adds += next to tracks
        onAdded()
    }

    override fun removeAt(index: Int) = Unit
    override fun move(from: Int, to: Int) = Unit
    override fun clear() {
        clears++
        state.value = PlaybackState()
    }
    override fun stop() = Unit
    override fun jumpTo(index: Int) = Unit
    override fun playPause() = Unit
    override fun next() = Unit
    override fun previous() = Unit
    override fun previousTrack() = Unit
    override fun seekTo(positionMs: Long) = Unit
    override fun setShuffle(enabled: Boolean) = Unit

    override fun setRepeat(repeat: PlaybackRepeat) {
        repeats += repeat
    }
}
