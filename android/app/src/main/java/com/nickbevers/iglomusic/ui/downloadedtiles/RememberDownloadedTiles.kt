package com.nickbevers.iglomusic.ui.downloadedtiles

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.offline.SongKeys
import com.nickbevers.iglomusic.offline.db.PinKind
import kotlinx.coroutines.flow.flowOf

/**
 * The tiles that show the download check on one screen. See [downloadedTiles].
 *
 * The songs on the phone are only read when the screen lists albums or artists with their
 * song counts, and the catalog is not the downloaded one.
 */
@Composable
internal fun rememberDownloadedTiles(
    repository: OfflineRepository,
    downloadedIds: Set<String>,
    completePins: Set<Pair<PinKind, String>>,
    offlineCatalog: Boolean,
    albumSizes: Map<String, Int> = emptyMap(),
    artistSizes: Map<String, Int> = emptyMap(),
): Set<Pair<PinKind, String>> {
    val needsSongs = !offlineCatalog && (albumSizes.isNotEmpty() || artistSizes.isNotEmpty())
    val songFlow = remember(repository, needsSongs) {
        if (needsSongs) repository.downloadedSongs else flowOf(emptyList())
    }
    val songs by songFlow.collectAsStateWithLifecycle(emptyList<SongKeys>())
    val playlistTracks by repository.playlistTracks.collectAsStateWithLifecycle(emptyList())
    return remember(songs, albumSizes, artistSizes, playlistTracks, downloadedIds, completePins, offlineCatalog) {
        downloadedTiles(songs, albumSizes, artistSizes, playlistTracks, downloadedIds, completePins, offlineCatalog)
    }
}
