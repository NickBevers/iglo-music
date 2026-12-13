package com.nickbevers.iglomusic.ui.search

import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONException

internal class RecentSearchStore(private val preferences: SharedPreferences) {
    fun read(): List<String> {
        val saved = preferences.getString(KEY, null) ?: return emptyList()
        return try {
            val entries = JSONArray(saved)
            List(minOf(entries.length(), LIMIT)) { entries.getString(it) }
        } catch (_: JSONException) {
            emptyList()
        }
    }

    fun add(value: String): List<String> {
        val query = value.take(SEARCH_QUERY_LIMIT)
        val normalized = query.normalizedSearch()
        val current = read()
        if (normalized.isBlank()) return current
        val updated = (listOf(query) + current.filterNot { it.normalizedSearch() == normalized }).take(LIMIT)
        if (updated != current) preferences.edit { putString(KEY, JSONArray(updated).toString()) }
        return updated
    }

    fun clear() {
        if (preferences.contains(KEY)) preferences.edit { remove(KEY) }
    }

    private companion object {
        const val KEY = "queries"
        const val LIMIT = 10
    }
}
