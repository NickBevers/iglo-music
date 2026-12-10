package com.nickbevers.iglomusic.ui

import android.content.res.Configuration
import com.nickbevers.iglomusic.R

enum class Appearance(val label: Int, val shortLabel: Int) {
    SYSTEM(R.string.theme_system, R.string.theme_system_short),
    LIGHT(R.string.theme_light, R.string.theme_light_short),
    DARK(R.string.theme_dark, R.string.theme_dark_short);

    fun style(configuration: Configuration): NativeStyle = NativeStyle(
        when (this) {
            SYSTEM -> configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            LIGHT -> false
            DARK -> true
        }
    )
}
