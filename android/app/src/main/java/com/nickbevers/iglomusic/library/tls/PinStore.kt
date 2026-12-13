package com.nickbevers.iglomusic.library.tls

import android.content.SharedPreferences

internal class PinStore(private val preferences: SharedPreferences) {
    private var cached: Pair<String, PinnedTls>? = null

    fun fingerprint(): String? = preferences.getString(KEY, null)

    @Synchronized
    fun tls(): PinnedTls? {
        val pin = fingerprint() ?: return null
        cached?.let { (saved, tls) -> if (saved == pin) return tls }
        return PinnedTls(pin).also { cached = pin to it }
    }

    fun stage(edit: SharedPreferences.Editor, fingerprint: String) {
        edit.putString(KEY, fingerprint)
    }

    private companion object {
        const val KEY = "tls_pin"
    }
}
