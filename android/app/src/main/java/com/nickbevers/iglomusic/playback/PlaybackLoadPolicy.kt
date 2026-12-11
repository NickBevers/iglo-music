package com.nickbevers.iglomusic.playback

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceException
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo

@UnstableApi
internal class PlaybackRefusal(
    message: String,
    reason: Int = PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
) : DataSourceException(message, reason)

@UnstableApi
internal class PlaybackLoadPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long =
        if (loadErrorInfo.exception is PlaybackRefusal) C.TIME_UNSET
        else super.getRetryDelayMsFor(loadErrorInfo)
}
