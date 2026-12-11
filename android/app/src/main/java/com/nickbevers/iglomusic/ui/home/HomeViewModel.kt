package com.nickbevers.iglomusic.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.library.model.Album
import com.nickbevers.iglomusic.ui.browsing.LibraryLoad

internal class HomeViewModel : ViewModel() {
    val albums = LibraryLoad<List<Album>>(viewModelScope) { albums() }
}
