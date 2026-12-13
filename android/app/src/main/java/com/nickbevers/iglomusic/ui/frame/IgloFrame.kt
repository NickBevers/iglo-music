package com.nickbevers.iglomusic.ui.frame

import android.net.Network
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navigation
import com.nickbevers.iglomusic.IgloMusicApplication
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryConnection
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.offline.download.DownloadNotification
import com.nickbevers.iglomusic.playback.PlaybackMode
import com.nickbevers.iglomusic.ui.Appearance
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.connect.ConnectScreen
import com.nickbevers.iglomusic.ui.connect.ConnectViewModel
import com.nickbevers.iglomusic.ui.dialog.IgloDialog
import com.nickbevers.iglomusic.ui.downloads.DownloadsScreen
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.frame.bottomnavigation.BottomNavigation
import com.nickbevers.iglomusic.ui.frame.topbar.FrameTopBar
import com.nickbevers.iglomusic.ui.help.HelpDialog
import com.nickbevers.iglomusic.ui.home.HomeViewModel
import com.nickbevers.iglomusic.ui.home.homescreen.HomeScreen
import com.nickbevers.iglomusic.ui.library.LibraryScreen
import com.nickbevers.iglomusic.ui.library.detail.DetailKind
import com.nickbevers.iglomusic.ui.library.detail.LibraryDetailScreen
import com.nickbevers.iglomusic.ui.miniplayer.MiniPlayer
import com.nickbevers.iglomusic.ui.nowplaying.NowPlaying
import com.nickbevers.iglomusic.ui.output.OutputSheet
import com.nickbevers.iglomusic.ui.output.OutputViewModel
import com.nickbevers.iglomusic.ui.output.notice
import com.nickbevers.iglomusic.ui.playerconnect.PairingLinks
import com.nickbevers.iglomusic.ui.playerconnect.PlayerConnectScreen
import com.nickbevers.iglomusic.ui.playerconnect.PlayerConnectViewModel
import com.nickbevers.iglomusic.ui.playback.PlaybackViewModel
import com.nickbevers.iglomusic.ui.playback.QueueAddResult
import com.nickbevers.iglomusic.ui.settings.settingsdialog.SettingsDialog
import com.nickbevers.iglomusic.ui.playlists.PlaylistEvent
import com.nickbevers.iglomusic.ui.playlists.PlaylistViewModel
import com.nickbevers.iglomusic.ui.playlists.playlistdetail.PlaylistDetailScreen
import com.nickbevers.iglomusic.ui.playlists.playlistdialoghost.PlaylistDialogHost
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

object Routes {
    const val HOME = "home"
    const val LIBRARY = "library"
    const val DOWNLOADS = "downloads"
    const val CONNECT = "connect"
    const val PLAYER_CONNECT = "player_connect"
}

internal enum class Tab(val graph: String, val root: String, val label: Int, val icon: Int) {
    HOME("home_tab", Routes.HOME, R.string.home_tab, R.drawable.ic_tab_home),
    LIBRARY("library_tab", Routes.LIBRARY, R.string.library_tab, R.drawable.ic_tab_library),
    DOWNLOADS("downloads_tab", Routes.DOWNLOADS, R.string.downloads_tab, R.drawable.ic_tab_downloads),
}

private enum class FrameDialog { SETTINGS, HELP }

private const val SCAN_FROM_LIBRARY = "scan_from_library"

@Composable
internal fun IgloFrame(
    appearance: Appearance,
    pairingLinks: PairingLinks,
    onAppearanceChange: (Appearance) -> Unit,
) {
    val model: FrameViewModel = viewModel()
    val startRoute by model.startRoute.collectAsStateWithLifecycle()
    val route = startRoute ?: return
    val context = LocalContext.current
    val resources = LocalResources.current
    val app = context.applicationContext as IgloMusicApplication
    val downloads = viewModel {
        DownloadsViewModel(app.offlineRepository, app.downloadSettings, app.pinSync, app.syncScheduler)
    }
    val playlists = viewModel { PlaylistViewModel(app.playlistRepository, app.syncScheduler::syncNow) }
    val playback = viewModel { PlaybackViewModel(app.playbackController) }
    val output = viewModel { OutputViewModel(app.playbackRouter, app.playerConnection, app.handoff, app.remotePlayback) }
    val outputSheet by output.sheet.collectAsStateWithLifecycle()
    val mode by output.mode.collectAsStateWithLifecycle()
    val remote = mode == PlaybackMode.REMOTE
    val playbackState = playback.ui.collectAsStateWithLifecycle(remember(playback) { playback.snapshot() })
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val onQueueAdd = remember(scope, snackbar, resources) {
        { result: QueueAddResult ->
            scope.launch { snackbar.showSnackbar(result.message(resources)) }
            Unit
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(downloads, lifecycle, context, resources) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            downloads.events.collect { event ->
                when (event) {
                    DownloadsViewModel.Event.PinSaved ->
                        DownloadNotification.permissionForFirstPin(context)?.let { permission.launch(it) }
                    is DownloadsViewModel.Event.Message ->
                        launch {
                            val message = event.title?.let { resources.getString(event.message, it) }
                                ?: resources.getString(event.message)
                            snackbar.showSnackbar(message)
                        }
                    is DownloadsViewModel.Event.Error ->
                        launch { snackbar.showSnackbar(resources.getString(event.message)) }
                }
            }
        }
    }
    LaunchedEffect(playback, lifecycle, resources) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch {
                playback.controller.queueErrors.collect { message ->
                    launch { snackbar.showSnackbar(message) }
                }
            }
            playback.controller.state.collect { state ->
                val message = playback.takeNotice(state) ?: return@collect
                launch {
                    snackbar.showSnackbar(
                        message.error ?: resources.getString(R.string.local_track_skipped, message.skippedTitle),
                    )
                }
            }
        }
    }
    val coverSource by model.source.collectAsStateWithLifecycle()
    val coverAlbum by remember(playbackState) { derivedStateOf { playbackState.value.track?.albumId } }
    val coverClient by produceState<LibraryClient?>(null, coverSource, coverAlbum) {
        value = if (coverAlbum.isNullOrBlank()) null else {
            try {
                coverSource?.client(reconnect = false)
            } catch (_: LibraryError) {
                null
            }
        }
    }
    var nowPlaying by rememberSaveable { mutableStateOf(false) }
    val hasQueue by remember(playbackState) { derivedStateOf { playbackState.value.hasQueue } }
    val hasPlayer = hasQueue || remote
    LaunchedEffect(hasPlayer) {
        if (!hasPlayer) nowPlaying = false
    }
    val showNowPlaying = nowPlaying && hasPlayer
    val navController = rememberNavController()
    LaunchedEffect(outputSheet.pairing) {
        if (outputSheet.pairing) {
            output.close()
            nowPlaying = false
            navController.navigate(Routes.PLAYER_CONNECT) { launchSingleTop = true }
        }
    }
    LaunchedEffect(output, resources) {
        output.notices.collect { snackbar.showSnackbar(it.notice(resources)) }
    }
    val scrollToTop = remember {
        Tab.entries.associateWith { MutableSharedFlow<Unit>(extraBufferCapacity = 1) }
    }
    val initialRoute = rememberSaveable { route }
    val notice by model.notice.collectAsStateWithLifecycle()
    val entry by navController.currentBackStackEntryAsState()
    val pendingPairLink by pairingLinks.pendingDelivery.collectAsStateWithLifecycle()
    LaunchedEffect(pendingPairLink, entry) {
        if (pendingPairLink != 0L && entry != null && entry?.destination?.route != Routes.PLAYER_CONNECT) {
            output.close()
            nowPlaying = false
            navController.navigate(Routes.PLAYER_CONNECT) { launchSingleTop = true }
        }
    }
    val destination = entry?.destination
    val currentTab = Tab.entries.firstOrNull { tab ->
        destination?.hierarchy?.any { it.route == tab.graph } == true
    }
    var tabHistory by rememberSaveable(
        stateSaver = listSaver<List<String>, String>(save = { it }, restore = { it }),
    ) { mutableStateOf(emptyList()) }
    var dialog by rememberSaveable { mutableStateOf<FrameDialog?>(null) }
    var connectFromMenu by rememberSaveable { mutableStateOf(false) }

    fun openTab(previousGraph: String, nextGraph: String) {
        navController.navigate(nextGraph) {
            popUpTo(previousGraph) {
                inclusive = true
                saveState = true
            }
            restoreState = true
        }
    }

    fun switchTab(previousTab: Tab, nextTab: Tab) {
        openTab(previousTab.graph, nextTab.graph)
        // Home is always the last stop before leaving the app.
        tabHistory = when {
            nextTab == Tab.HOME -> emptyList()
            previousTab == Tab.HOME -> tabHistory
            else -> (tabHistory - previousTab.graph - nextTab.graph) + previousTab.graph
        }
    }

    fun openConnect(fromMenu: Boolean) {
        connectFromMenu = fromMenu
        navController.navigate(Routes.CONNECT) { launchSingleTop = true }
    }

    fun openConnectedLibrary() {
        val previousTab = Tab.entries.firstOrNull { tab ->
            navController.previousBackStackEntry?.destination?.hierarchy?.any { it.route == tab.graph } == true
        }
        when (previousTab) {
            null -> navController.navigate(Tab.LIBRARY.graph) {
                popUpTo(Routes.CONNECT) { inclusive = true }
            }
            Tab.LIBRARY -> navController.popBackStack(Routes.LIBRARY, inclusive = false)
            else -> {
                navController.popBackStack()
                switchTab(previousTab, Tab.LIBRARY)
                navController.popBackStack(Routes.LIBRARY, inclusive = false)
            }
        }
    }

    fun openDetail(kind: DetailKind, id: String, tab: Tab = Tab.LIBRARY) {
        navController.navigate("${tab.root}/${kind.path}/${Uri.encode(id)}")
    }

    val canReturnToTab = currentTab != null && currentTab != Tab.HOME && destination?.route == currentTab.root
    val showBack = when {
        currentTab != null -> destination?.route != currentTab.root
        destination?.route == Routes.CONNECT -> connectFromMenu && navController.previousBackStackEntry != null
        destination?.route == Routes.PLAYER_CONNECT -> true
        else -> false
    }

    fun goBack() {
        if (canReturnToTab) {
            openTab(checkNotNull(currentTab).graph, tabHistory.lastOrNull() ?: Tab.HOME.graph)
            tabHistory = tabHistory.dropLast(1)
        } else {
            navController.popBackStack()
        }
    }

    LaunchedEffect(playlists, resources, navController) {
        playlists.events.collect { event ->
            when (event) {
                is PlaylistEvent.Message -> launch {
                    val text = event.name?.let { resources.getString(event.text, it) } ?: resources.getString(event.text)
                    snackbar.showSnackbar(text)
                }
                is PlaylistEvent.Deleted -> {
                    val current = navController.currentBackStackEntry
                    if (current?.destination?.route?.endsWith("/playlist/{id}") == true &&
                        current.arguments?.getString("id") == event.id
                    ) {
                        navController.popBackStack()
                    }
                }
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { if (!showNowPlaying) SnackbarHost(snackbar) },
        topBar = {
            FrameTopBar(
                showBack = showBack,
                onBack = ::goBack,
                onSettings = { dialog = FrameDialog.SETTINGS },
                onHelp = { dialog = FrameDialog.HELP },
                onConnect = { openConnect(fromMenu = true) },
                onOutput = output::open,
            )
        },
        bottomBar = {
            if (currentTab != null) {
                Column {
                    val state = playbackState.value
                    if (state.hasQueue || remote) {
                        MiniPlayer(
                            state, playback.controller, model.covers, coverClient, app.offlineRepository,
                            remote = remote, onOutput = output::open, onOpen = { nowPlaying = true },
                        )
                    }
                    BottomNavigation(currentTab) { nextTab ->
                        if (nextTab != currentTab) {
                            switchTab(currentTab, nextTab)
                        } else if (navController.currentDestination?.route == currentTab.root) {
                            scrollToTop.getValue(currentTab).tryEmit(Unit)
                        } else {
                            navController.popBackStack(currentTab.root, inclusive = false)
                        }
                    }
                }
            }
        },
    ) { padding: PaddingValues ->
        NavHost(
            navController = navController,
            startDestination = initialRoute,
            modifier = Modifier.padding(padding).consumeWindowInsets(padding),
        ) {
            val connectFromContent = { openConnect(fromMenu = false) }
            fun NavGraphBuilder.detailPages(tab: Tab) {
                DetailKind.entries.filter { tab == Tab.LIBRARY || it.pinKind != null }.forEach { kind ->
                    composable("${tab.root}/${kind.path}/{id}") { detailEntry ->
                        val id = checkNotNull(detailEntry.arguments?.getString("id"))
                        val source by model.source.collectAsStateWithLifecycle()
                        val savedPin = if (tab == Tab.DOWNLOADS) {
                            val pins by downloads.repository.pins.collectAsStateWithLifecycle(emptyList())
                            pins.firstOrNull { it.kind == kind.pinKind && (it.key == id || it.localPlaylistId == id) }
                        } else null
                        if (kind == DetailKind.PLAYLIST) {
                            PlaylistDetailScreen(id, playlists, downloads, savedPin, playback.controller, onQueueAdd)
                        } else LibraryDetailScreen(
                            kind = kind,
                            id = id,
                            source = source,
                            covers = model.covers,
                            onConnect = connectFromContent,
                            onAlbum = { openDetail(DetailKind.ALBUM, it, tab) },
                            downloads = downloads,
                            playbackController = playback.controller,
                            onQueueAdd = onQueueAdd,
                            onPlaylistAdd = playlists::add,
                            savedPin = savedPin,
                        )
                    }
                }
            }
            navigation(startDestination = Routes.HOME, route = Tab.HOME.graph) {
                composable(Routes.HOME) {
                    val source by model.source.collectAsStateWithLifecycle()
                    HomeScreen(
                        source,
                        model.covers,
                        connectFromContent,
                        scrollToTop.getValue(Tab.HOME),
                        downloads = downloads,
                        controller = playback.controller,
                        onQueueAdd = onQueueAdd,
                        onPlaylistAdd = playlists::add,
                        onOpen = { kind, id ->
                            switchTab(Tab.HOME, Tab.LIBRARY)
                            openDetail(kind, id)
                        },
                        model = viewModel { HomeViewModel(app) },
                        visible = destination?.route == Routes.HOME,
                    )
                }
            }
            navigation(startDestination = Routes.LIBRARY, route = Tab.LIBRARY.graph) {
                composable(Routes.LIBRARY) {
                    val source by model.source.collectAsStateWithLifecycle()
                    LibraryScreen(
                        source, model.covers, connectFromContent, scrollToTop.getValue(Tab.LIBRARY), downloads,
                        playback.controller, onQueueAdd, playlists,
                    ) { kind, id -> openDetail(kind, id) }
                }
                detailPages(Tab.LIBRARY)
            }
            navigation(startDestination = Routes.DOWNLOADS, route = Tab.DOWNLOADS.graph) {
                composable(Routes.DOWNLOADS) {
                    val source by model.source.collectAsStateWithLifecycle()
                    val libraryReachable = rememberLibraryReachable(source, app.defaultNetwork)
                    DownloadsScreen(
                        downloads,
                        scrollToTop.getValue(Tab.DOWNLOADS),
                        libraryReachable = libraryReachable,
                        playbackController = playback.controller,
                        onQueueAdd = onQueueAdd,
                        onOpenSongAlbum = { openDetail(DetailKind.ALBUM, it, Tab.DOWNLOADS) },
                        onPlaylistAdd = playlists::add,
                    ) { item ->
                        val kind = DetailKind.entries.first { it.pinKind == item.kind }
                        openDetail(kind, item.localPlaylistId ?: item.key, Tab.DOWNLOADS)
                    }
                }
                detailPages(Tab.DOWNLOADS)
            }
            composable(Routes.PLAYER_CONNECT) { playerEntry ->
                val scanFromLibrary = playerEntry.savedStateHandle.contains(SCAN_FROM_LIBRARY)
                val draftAway = playerEntry.savedStateHandle.get<String>(SCAN_FROM_LIBRARY)
                val playerModel = viewModel {
                    PlayerConnectViewModel(app.playerConnection, model.connection, draftAway)
                }
                PlayerConnectScreen(playerModel, pairingLinks, scanOnOpen = scanFromLibrary) { librarySaved ->
                    navController.popBackStack()
                    if (librarySaved) {
                        model.libraryPaired()
                        if (navController.currentDestination?.route == Routes.CONNECT) openConnectedLibrary()
                    }
                    output.paired()
                }
            }
            composable(Routes.CONNECT) {
                val connectModel = viewModel {
                    ConnectViewModel(model.connection, model.tokenStore, model::tokenRemoved)
                }
                ConnectScreen(connectModel, onScanTvCode = { away ->
                    navController.navigate(Routes.PLAYER_CONNECT)
                    navController.currentBackStackEntry?.savedStateHandle?.set(SCAN_FROM_LIBRARY, away)
                }) { result ->
                    model.connected(result)
                    openConnectedLibrary()
                }
            }
        }
    }

    // The host handles Back inside a tab. At the root, restore the previous tab.
    BackHandler(enabled = canReturnToTab, onBack = ::goBack)

    if (showNowPlaying) {
        NowPlaying(
            playbackState.value,
            playback,
            model.covers,
            coverClient,
            app.offlineRepository,
            snackbar,
            onPlaylistAdd = playlists::add,
            remote = remote,
            onOutput = output::open,
            onCollapse = { nowPlaying = false },
            onOpenAlbum = { id ->
                nowPlaying = false
                val tab = currentTab ?: return@NowPlaying
                if (tab == Tab.HOME) switchTab(Tab.HOME, Tab.LIBRARY)
                val target = if (tab == Tab.HOME) Tab.LIBRARY else tab
                if (destination?.route != "${target.root}/album/{id}" || entry?.arguments?.getString("id") != id) {
                    openDetail(DetailKind.ALBUM, id, target)
                }
            },
        )
    }

    if (outputSheet.open) OutputSheet(output, outputSheet)

    notice?.let { result ->
        IgloDialog(R.string.library_connection_success, model::dismissNotice) {
            val location = when (result.location) {
                LibraryConnection.Location.HOME -> R.string.library_home_answered
                LibraryConnection.Location.AWAY -> R.string.library_away_answered
            }
            Text(stringResource(location, result.address.url))
            if (!result.address.isEncrypted) {
                Text(stringResource(R.string.library_cleartext_notice))
            }
        }
    }

    PlaylistDialogHost(playlists)

    when (dialog) {
        FrameDialog.SETTINGS -> SettingsDialog(appearance, onAppearanceChange, downloads) { dialog = null }
        FrameDialog.HELP -> HelpDialog { dialog = null }
        null -> Unit
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@Composable
private fun rememberLibraryReachable(source: LibrarySource?, networks: Flow<Network?>): Boolean {
    if (source == null) return false
    val reachability = remember(source, networks) {
        networks.transformLatest { network ->
            emit(false)
            if (network != null) {
                val reachable = try {
                    source.client(reconnect = true)
                    true
                } catch (_: LibraryError) {
                    false
                }
                emit(reachable)
            }
        }
    }
    val reachable by reachability.collectAsStateWithLifecycle(false)
    return reachable
}
