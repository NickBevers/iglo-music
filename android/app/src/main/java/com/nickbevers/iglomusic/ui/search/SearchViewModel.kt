package com.nickbevers.iglomusic.ui.search

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.library.LibraryCatalog
import com.nickbevers.iglomusic.library.model.SearchResult
import com.nickbevers.iglomusic.ui.browsing.LibraryLoad
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.browsing.LibraryState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

internal const val SEARCH_QUERY_LIMIT = 200

internal data class SearchMatches(val query: String, val result: SearchResult)

internal class SearchViewModel(
    private val savedState: SavedStateHandle,
    private val store: RecentSearchStore,
    offline: Flow<LibraryCatalog>,
    networks: Flow<Any?>,
) : ViewModel() {
    private val load = LibraryLoad(
        viewModelScope, offline, offlineWithoutSource = true,
        keepPreviousResults = true, cacheUnreachable = true,
    ) { SearchMatches(it, search(it)) }
    val results = load.state

    val query = savedState.getStateFlow("query", "")
    val expanded = savedState.getStateFlow<SearchGroup?>("expanded", null)
    val expandedQuery = savedState.getStateFlow<String?>("expandedQuery", null)
    val firstOpen = savedState.getStateFlow("firstOpen", true)
    private val recent = MutableStateFlow(store.read())
    val recents = recent.asStateFlow()

    private var source: LibrarySource? = null
    private var connectedToNetwork = true
    private var visible = false
    private var networkChanged = false

    init {
        viewModelScope.launch {
            results.collect { state ->
                if (state is LibraryState.Loaded && expandedQuery.value?.let { it != state.data.query } == true) {
                    collapseGroup()
                }
            }
        }
        viewModelScope.launch {
            var observedNetwork = false
            networks.distinctUntilChanged().collect { network ->
                val available = network != null
                val changed = observedNetwork || connectedToNetwork != available
                observedNetwork = true
                connectedToNetwork = available
                if (changed) {
                    networkChanged = true
                    if (visible) search()
                }
            }
        }
    }

    fun show(source: LibrarySource?) {
        this.source = source
        visible = true
        search()
    }

    fun hide() {
        visible = false
        load.hide()
    }

    fun updateQuery(value: String) {
        val previous = query.value.trim()
        savedState["query"] = value.take(SEARCH_QUERY_LIMIT)
        if (query.value.isBlank()) collapseGroup()
        if (visible && previous != query.value.trim()) search()
    }

    fun expandGroup(group: SearchGroup) {
        val matches = (results.value as? LibraryState.Loaded)?.data ?: return
        savedState["expandedQuery"] = matches.query
        savedState["expanded"] = group
    }

    fun collapseGroup() {
        savedState["expanded"] = null
        savedState["expandedQuery"] = null
    }

    fun opened() {
        savedState["firstOpen"] = false
    }

    fun saveQuery() {
        recent.value = store.add(query.value)
    }

    fun clearRecents() {
        store.clear()
        recent.value = emptyList()
    }

    fun retry() = load.retry()

    private fun search() {
        val text = query.value.trim()
        if (text.isEmpty()) {
            load.reset()
            return
        }
        val activeSource = source.takeIf { connectedToNetwork }
        val reconnect = networkChanged && activeSource != null
        load.show(activeSource, text, debounceMs = 250, reconnect = reconnect)
        if (reconnect) networkChanged = false
    }
}
