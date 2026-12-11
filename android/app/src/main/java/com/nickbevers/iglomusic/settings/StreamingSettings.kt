package com.nickbevers.iglomusic.settings

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class StreamingSettings internal constructor(context: Context) {
    private val preferences = context.getSharedPreferences("streaming", Context.MODE_PRIVATE)
    private val allowed = MutableStateFlow(preferences.getBoolean(MOBILE_DATA, false))

    val streamOnMobileData = allowed.asStateFlow()

    fun setStreamOnMobileData(enabled: Boolean) {
        preferences.edit { putBoolean(MOBILE_DATA, enabled) }
        allowed.value = enabled
    }

    private companion object {
        const val MOBILE_DATA = "stream_on_mobile_data"
    }
}
