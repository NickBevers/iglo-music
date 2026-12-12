package com.nickbevers.iglomusic.ui.downloads

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.offline.db.OfflineDatabase
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.playback.PlaybackTrack
import kotlinx.coroutines.flow.map

@Composable
internal fun rememberPinnedTracks(pin: PinEntity?): List<PlaybackTrack> {
    if (pin == null) return emptyList()
    val context = LocalContext.current
    val pinnedTracks = remember(context, pin.kind, pin.key) {
        val database = OfflineDatabase.open(context)
        database.invalidationTracker.createFlow("pin_track", "track").map {
            database.pins().tracks(pin.kind, pin.key).map(PlaybackTrack::from)
        }
    }
    val tracks by pinnedTracks.collectAsStateWithLifecycle(emptyList())
    return tracks
}
