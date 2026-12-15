package com.nickbevers.iglomusic.ui.search

import com.nickbevers.iglomusic.offline.phone.withPhone
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.library.LibraryCatalog
import com.nickbevers.iglomusic.library.SongIndex
import com.nickbevers.iglomusic.library.SongSort
import com.nickbevers.iglomusic.library.model.SearchResult
import com.nickbevers.iglomusic.ui.browsing.LibraryLoad
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.browsing.LibraryState
import com.nickbevers.iglomusic.ui.library.LibraryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val SEARCH_QUERY_LIMIT = 200

internal data class SearchMatches(val query: String, val result: SearchResult)

internal class SearchViewModel(
    private val savedState: SavedStateHandle,
    private val store: RecentSearchStore,
    offline: Flow<LibraryCatalog>,
    networks: Flow<Any?>,
    private val forYouLibrary: LibraryViewModel? = null,
    phone: StateFlow<LibraryCatalog>? = null,
) : ViewModel() {
    private val load = LibraryLoad(
        viewModelScope, offline, phone = phone, offlineWithoutSource = true,
        keepPreviousResults = true, networks = networks,
    ) { SearchMatches(it, search(it)) }
    val results = if (forYouLibrary == null) load.state else {
        val catalogs = if (phone == null) offline else combine(offline, phone) { a, b -> a.withPhone(b) }
        val downloadedOrder = combine(catalogs, forYouLibrary.forYouRanking) { catalog, ranking ->
            ranking?.let {
                withContext(Dispatchers.Default) { SongIndex(catalog.tracks()).withForYou(it) }
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
        combine(load.state, forYouLibrary.forYouIndex, downloadedOrder) { state, library, downloads ->
            if (state !is LibraryState.Loaded) return@combine state
            val matches = state.data
            val online = (library as? LibraryState.Loaded)?.takeUnless { it.offline }?.data
            val index = if (state.offline) downloads else online
            if (index == null) {
                if (state.offline || library == LibraryState.Loading) LibraryState.Loading else state
            } else withContext(Dispatchers.Default) {
                val limit = if (state.offline) Int.MAX_VALUE else SERVER_SEARCH_LIMIT
                val tracks = index.filter(SongSort.FOR_YOU, matches.query, limit)
                state.copy(data = matches.copy(result = matches.result.copy(tracks = tracks)))
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, LibraryState.Loading)
    }

    val query = savedState.getStateFlow("query", "")
    val expanded = savedState.getStateFlow<SearchGroup?>("expanded", null)
    val expandedQuery = savedState.getStateFlow<String?>("expandedQuery", null)
    val firstOpen = savedState.getStateFlow("firstOpen", true)
    private val recent = MutableStateFlow(store.read())
    val recents = recent.asStateFlow()

    private var source: LibrarySource? = null
    private var visible = false

    init {
        viewModelScope.launch {
            results.collect { state ->
                if (state is LibraryState.Loaded && expandedQuery.value?.let { it != state.data.query } == true) {
                    collapseGroup()
                }
            }
        }
    }

    fun show(source: LibrarySource?) {
        this.source = source
        visible = true
        forYouLibrary?.searchForYou(true, source)
        search()
    }

    fun hide() {
        visible = false
        forYouLibrary?.searchForYou(false)
        load.hide()
    }

    fun updateQuery(value: String) {
        val previous = query.value.trim()
        savedState["query"] = value.take(SEARCH_QUERY_LIMIT)
        if (query.value.isBlank()) {
            collapseGroup()
        }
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
        load.show(source, text, debounceMs = 250)
    }
}

private const val SERVER_SEARCH_LIMIT = 50
