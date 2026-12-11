package com.nickbevers.iglomusic.ui.downloads

import androidx.annotation.StringRes
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.db.PinKind

@get:StringRes
internal val PinKind.label: Int
    get() = when (this) {
        PinKind.ALBUM -> R.string.download_kind_album
        PinKind.ARTIST -> R.string.download_kind_artist
        PinKind.PLAYLIST -> R.string.download_kind_playlist
        PinKind.SONG -> R.string.download_kind_song
    }

internal fun waitingForWifi(
    hasPendingPins: Boolean,
    allowMobileData: Boolean,
    hasUnmeteredNetwork: Boolean,
): Boolean = hasPendingPins && !allowMobileData && !hasUnmeteredNetwork

internal fun downloadSpaceText(
    bytes: Long,
    formatSize: (Long) -> String,
    formatLabel: (String) -> String,
): String = formatLabel(formatSize(bytes))
