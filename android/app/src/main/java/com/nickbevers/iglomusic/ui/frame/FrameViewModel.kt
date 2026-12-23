package com.nickbevers.iglomusic.ui.frame

import com.nickbevers.iglomusic.IgloMusicApplication
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.library.LibraryConnection
import com.nickbevers.iglomusic.secure.KeystoreTokenStore
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class FrameViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = application.getSharedPreferences("phone_music", 0)

    fun usePhone() {
        preferences.edit().putBoolean("use_phone", true).apply()
    }

    val tokenStore = KeystoreTokenStore(application)
    val connection = LibraryConnection(application, tokenStore)
    val covers = CoverLoader(application)

    private val librarySource = MutableStateFlow<LibrarySource?>(null)
    val source = librarySource.asStateFlow()
    private val connectionNotice = MutableStateFlow<LibraryConnection.Result.Connected?>(null)
    val notice = connectionNotice.asStateFlow()

    private val startingRoute = MutableStateFlow<String?>(null)
    val startRoute = startingRoute.asStateFlow()

    init {
        viewModelScope.launch {
            val hasHome = withContext(Dispatchers.IO) { connection.addresses().home != null }
            if (hasHome) librarySource.value = LibrarySource(connection, viewModelScope)
            startingRoute.value = when {
                hasHome -> Tab.HOME.graph
                preferences.getBoolean("use_phone", false) -> Tab.LIBRARY.graph
                else -> Routes.CONNECT
            }
        }
        viewModelScope.launch {
            (application as IgloMusicApplication).libraryDeletes.changes.drop(1).collect { librarySource.value?.changed() }
        }
    }

    fun connected(result: LibraryConnection.Result.Connected) {
        getApplication<IgloMusicApplication>().syncScheduler.schedulePeriodic()
        librarySource.value = LibrarySource(connection, viewModelScope)
        connectionNotice.value = result
    }

    fun libraryPaired() {
        getApplication<IgloMusicApplication>().syncScheduler.schedulePeriodic()
        librarySource.value = LibrarySource(connection, viewModelScope)
        dismissNotice()
    }

    fun tokenRemoved() {
        librarySource.value = librarySource.value?.let { LibrarySource(connection, viewModelScope) }
        dismissNotice()
    }

    fun dismissNotice() {
        connectionNotice.value = null
    }
}
