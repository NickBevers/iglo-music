package com.nickbevers.iglomusic.ui.downloads

import com.nickbevers.iglomusic.offline.db.PinKind

internal data class TrackDownloads(
    val downloadedIds: Set<String>,
    val songPinIds: Set<String>,
    val owners: Map<String, String>,
    val busy: Set<Pair<PinKind, String>>,
)
