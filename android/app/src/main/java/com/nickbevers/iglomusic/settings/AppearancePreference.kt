package com.nickbevers.iglomusic.settings

import android.content.Context
import androidx.core.content.edit
import com.nickbevers.iglomusic.ui.Appearance

class AppearancePreference(context: Context) {
    private val preferences = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)

    fun read(): Appearance {
        val theme = preferences.getString("theme", null)
        return Appearance.entries.firstOrNull { it.name == theme } ?: Appearance.SYSTEM
    }

    fun write(appearance: Appearance) {
        preferences.edit { putString("theme", appearance.name) }
    }
}
