package com.nickbevers.iglomusic.ui.frame

import com.nickbevers.iglomusic.library.UploadState
import com.nickbevers.iglomusic.offline.phone.isPhoneId
import android.content.Context
import android.net.Network
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import com.nickbevers.iglomusic.ui.hiddenlayer.hiddenLayer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.nickbevers.iglomusic.library.SongSort
import androidx.navigation.navigation
import com.nickbevers.iglomusic.IgloMusicApplication
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryConnection
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.offline.download.DownloadNotification
import com.nickbevers.iglomusic.playback.PlaybackMode
import com.nickbevers.iglomusic.ui.Appearance
import com.nickbevers.iglomusic.ui.addbutton.AddButton
import com.nickbevers.iglomusic.ui.browsing.LibraryLoad
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.browsing.LibraryState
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
import com.nickbevers.iglomusic.ui.library.LibraryCategory
import com.nickbevers.iglomusic.ui.library.libraryscreen.LibraryScreen
import com.nickbevers.iglomusic.ui.library.LibraryViewModel
import com.nickbevers.iglomusic.ui.library.detail.DetailKind
import com.nickbevers.iglomusic.ui.library.detail.LibraryDetailScreen
import com.nickbevers.iglomusic.ui.library.songcontrols.SongControls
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
import com.nickbevers.iglomusic.ui.search.RecentSearchStore
import com.nickbevers.iglomusic.ui.search.SearchScreen
import com.nickbevers.iglomusic.ui.search.SearchViewModel
import com.nickbevers.iglomusic.ui.settings.settingsscreen.SettingsScreen
import com.nickbevers.iglomusic.ui.playlists.PlaylistEvent
import com.nickbevers.iglomusic.ui.playlists.PlaylistViewModel
import com.nickbevers.iglomusic.ui.playlists.playlistdetail.PlaylistDetailScreen
import com.nickbevers.iglomusic.ui.playlists.playlistdialoghost.PlaylistDialogHost
import com.nickbevers.iglomusic.ui.verticaldrag.rememberVerticalDragState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

object Routes {
    const val HOME = "home"
    const val SEARCH = "search"
    const val SEARCH_GRAPH = "search_graph"
    const val LIBRARY = "library"
    const val DOWNLOADS = "downloads"
    const val SETTINGS = "settings"
    const val CONNECT = "connect"
    const val PLAYER_CONNECT = "player_connect"
}

internal enum class Tab(val graph: String, val root: String, val label: Int, val icon: Int) {
    HOME("home_tab", Routes.HOME, R.string.home_tab, R.drawable.ic_tab_home),
    LIBRARY("library_tab", Routes.LIBRARY, R.string.library_tab, R.drawable.ic_tab_library),
    DOWNLOADS("downloads_tab", Routes.DOWNLOADS, R.string.downloads_tab, R.drawable.ic_tab_downloads),
}

private val playerAnchors = listOf(0f, 1f)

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
    LaunchedEffect(app, lifecycle, resources) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            app.uploads.messages.collectLatest { state ->
                if (state == UploadState.QUEUED) {
                    DownloadNotification.permissionForFirstPin(context)?.let { permission.launch(it) }
                } else snackbar.showSnackbar(resources.getString(state.message))
            }
        }
    }
    LaunchedEffect(app, lifecycle, resources) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            app.libraryDeletes.done.collect { title ->
                launch { snackbar.showSnackbar(resources.getString(R.string.library_delete_done, title)) }
            }
        }
    }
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
        value = if (coverAlbum.isNullOrBlank() || coverAlbum?.isPhoneId() == true) null else {
            try {
                coverSource?.client(reconnect = false)
            } catch (_: LibraryError) {
                null
            }
        }
    }
    var nowPlaying by rememberSaveable { mutableStateOf(false) }
    val player = rememberVerticalDragState(if (nowPlaying) 0f else 1f, playerAnchors)
    var playerTravel by remember { mutableIntStateOf(1) }
    val onPlayerSettled: (Float) -> Unit = { nowPlaying = it == 0f }
    fun resetPlayer() {
        player.snapTo(1f)
        nowPlaying = false
    }

    val hasQueue by remember(playbackState) { derivedStateOf { playbackState.value.hasQueue } }
    val hasPlayer = hasQueue || remote
    LaunchedEffect(hasPlayer) {
        if (!hasPlayer) resetPlayer()
    }
    val showNowPlaying = hasPlayer && (player.moving || player.settledAnchor == 0f)
    val nowPlayingFocus = remember { FocusRequester() }
    val navController = rememberNavController()
    LaunchedEffect(outputSheet.pairing) {
        if (outputSheet.pairing) {
            output.close()
            resetPlayer()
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
            resetPlayer()
            navController.navigate(Routes.PLAYER_CONNECT) { launchSingleTop = true }
        }
    }
    val destination = entry?.destination
    val currentTab = Tab.entries.firstOrNull { tab ->
        destination?.hierarchy?.any { it.route == tab.graph } == true
    }
    val settings = destination?.route == Routes.SETTINGS
    val searching = destination?.route == Routes.SEARCH
    val inSearch = destination?.hierarchy?.any { it.route == Routes.SEARCH_GRAPH } == true
    var tabHistory by rememberSaveable(
        stateSaver = listSaver<List<String>, String>(save = { it }, restore = { it }),
    ) { mutableStateOf(emptyList()) }
    var showHelp by rememberSaveable { mutableStateOf(false) }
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
        val previousDestination = navController.previousBackStackEntry?.destination
        if (previousDestination?.hierarchy?.any { it.route == Routes.SEARCH_GRAPH } == true) {
            navController.popBackStack()
            return
        }
        val previousTab = Tab.entries.firstOrNull { tab ->
            previousDestination?.hierarchy?.any { it.route == tab.graph } == true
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

    fun openDetail(kind: DetailKind, id: String, root: String = Routes.LIBRARY) {
        navController.navigate("${root}/${kind.path}/${Uri.encode(id)}")
    }

    val canReturnToTab = currentTab != null && currentTab != Tab.HOME && destination?.route == currentTab.root
    val showBack = when {
        currentTab != null -> destination?.route != currentTab.root
        destination?.route == Routes.CONNECT -> connectFromMenu && navController.previousBackStackEntry != null
        settings || destination?.route == Routes.PLAYER_CONNECT || inSearch -> true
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
        modifier = Modifier.onSizeChanged { playerTravel = it.height.coerceAtLeast(1) }
            .hiddenLayer(showNowPlaying, nowPlayingFocus)
            .then(if (searching) Modifier.imePadding() else Modifier),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { if (!showNowPlaying) SnackbarHost(snackbar) },
        topBar = {
            if (!searching) FrameTopBar(
                title = when {
                    settings -> R.string.settings_title
                    currentTab == Tab.LIBRARY -> R.string.library_tab
                    else -> R.string.app_name
                },
                onSearch = if (currentTab != null) {
                    { navController.navigate(Routes.SEARCH_GRAPH) { launchSingleTop = true } }
                } else null,
                leadingActions = {
                    val libraryEntry = entry?.takeIf { it.destination.route == Routes.LIBRARY }
                    if (libraryEntry != null) {
                        val library: LibraryViewModel = viewModel(libraryEntry, factory = LibraryViewModel.Factory)
                        val category by library.category.collectAsStateWithLifecycle()
                        when (category) {
                            LibraryCategory.SONGS -> {
                                val sort by library.songSort.collectAsStateWithLifecycle()
                                SongControls(sort, library::sortSongs)
                            }
                            LibraryCategory.PLAYLISTS -> if (coverSource != null) AddButton(
                                stringResource(R.string.playlist_new),
                                onClick = { playlists.newPlaylist() },
                                modifier = Modifier.size(48.dp),
                            )
                            else -> Unit
                        }
                    }
                },
                showBack = showBack,
                showMenu = !settings,
                onBack = ::goBack,
                onSettings = { navController.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                onHelp = { showHelp = true },
                onConnect = { openConnect(fromMenu = true) },
                onOutput = output::open,
            )
        },
        bottomBar = {
            if (currentTab != null || (inSearch && hasPlayer)) {
                Column(if (inSearch) Modifier.navigationBarsPadding() else Modifier) {
                    val state = playbackState.value
                    if (state.hasQueue || remote) {
                        // In landscape the navigation bar sits at the side. Keep the controls clear of it.
                        Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                        MiniPlayer(
                            state, playback.controller, model.covers, coverClient, app.offlineRepository,
                            remote = remote,
                            onOutput = output::open,
                            player = player,
                            travelPx = playerTravel.toFloat(),
                            onPlayerSettled = onPlayerSettled,
                            onOpen = { player.animateTo(0f, onSettled = onPlayerSettled) },
                        )
                        }
                    }
                    if (currentTab != null) BottomNavigation(currentTab) { nextTab ->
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
            enterTransition = { fadeIn(tween(frameTransitionDuration())) },
            exitTransition = { fadeOut(tween(frameTransitionDuration())) },
        ) {
            val connectFromContent = { openConnect(fromMenu = false) }
            fun NavGraphBuilder.detailPages(root: String) {
                DetailKind.entries.filter { root != Routes.DOWNLOADS || it.pinKind != null }.forEach { kind ->
                    composable("$root/${kind.path}/{id}") { detailEntry ->
                        val id = checkNotNull(detailEntry.arguments?.getString("id"))
                        val source by model.source.collectAsStateWithLifecycle()
                        val savedPin = if (root == Routes.DOWNLOADS) {
                            val pins by downloads.repository.pins.collectAsStateWithLifecycle(emptyList())
                            pins.firstOrNull { it.kind == kind.pinKind && (it.key == id || it.localPlaylistId == id) }
                        } else null
                        if (kind == DetailKind.PLAYLIST) {
                            val client by produceState<LibraryClient?>(null, source) {
                                value = try {
                                    source?.client(reconnect = false)
                                } catch (_: LibraryError) {
                                    null
                                }
                            }
                            PlaylistDetailScreen(
                                id, playlists, downloads, model.covers, client, savedPin, playback.controller, onQueueAdd,
                                onDetail = { target, key -> openDetail(target, key, root) },
                            )
                        } else LibraryDetailScreen(
                            kind = kind,
                            id = id,
                            source = source,
                            covers = model.covers,
                            onConnect = { openConnect(fromMenu = root == Routes.SEARCH) },
                            onDetail = { target, key ->
                                if (target != kind || key != id) openDetail(target, key, root)
                            },
                            downloads = downloads,
                            playbackController = playback.controller,
                            onQueueAdd = onQueueAdd,
                            onPlaylistAdd = playlists::add,
                            savedPin = savedPin,
                            onAlbumDeleted = {
                                if (navController.currentBackStackEntry === detailEntry) navController.popBackStack()
                            },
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
                detailPages(Routes.LIBRARY)
            }
            navigation(startDestination = Routes.DOWNLOADS, route = Tab.DOWNLOADS.graph) {
                composable(Routes.DOWNLOADS) {
                    val source by model.source.collectAsStateWithLifecycle()
                    val libraryReachable = rememberLibraryReachable(source, app.defaultNetwork)
                    DownloadsScreen(
                        downloads,
                        model.covers,
                        scrollToTop.getValue(Tab.DOWNLOADS),
                        libraryReachable = libraryReachable,
                        playbackController = playback.controller,
                        onQueueAdd = onQueueAdd,
                        onOpenSongAlbum = { openDetail(DetailKind.ALBUM, it, Routes.DOWNLOADS) },
                        onPlaylistAdd = playlists::add,
                    ) { item ->
                        val kind = DetailKind.entries.first { it.pinKind == item.kind }
                        openDetail(kind, item.localPlaylistId ?: item.key, Routes.DOWNLOADS)
                    }
                }
                detailPages(Routes.DOWNLOADS)
            }
            navigation(startDestination = Routes.SEARCH, route = Routes.SEARCH_GRAPH) {
                composable(Routes.SEARCH) { searchEntry ->
                    val source by model.source.collectAsStateWithLifecycle()
                    val libraryEntry = remember(searchEntry) {
                        navController.previousBackStackEntry?.takeIf { it.destination.route == Routes.LIBRARY }
                    }
                    val library = libraryEntry?.let {
                        viewModel<LibraryViewModel>(it, factory = LibraryViewModel.Factory)
                    }
                    val search = viewModel {
                        SearchViewModel(
                            createSavedStateHandle(),
                            RecentSearchStore(app.getSharedPreferences("recent_searches", Context.MODE_PRIVATE)),
                            app.offlineRepository.downloadedLibrary,
                            app.defaultNetwork,
                            library?.takeIf {
                                it.category.value == LibraryCategory.SONGS && it.songSort.value == SongSort.FOR_YOU
                            },
                            app.phoneMusic.catalog,
                        )
                    }
                    SearchScreen(
                        search, source, model.covers, downloads, playback.controller, onQueueAdd, playlists,
                        onBack = { navController.popBackStack() },
                        onConnect = { openConnect(fromMenu = true) },
                        onDetail = { kind, id -> openDetail(kind, id, Routes.SEARCH) },
                    )
                }
                detailPages(Routes.SEARCH)
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(appearance, onAppearanceChange, downloads)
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
                ConnectScreen(connectModel, onUsePhone = {
                    model.usePhone()
                    openConnectedLibrary()
                }, onScanTvCode = { away ->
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
    BackHandler(enabled = canReturnToTab && !showNowPlaying, onBack = ::goBack)

    if (showNowPlaying) {
        NowPlaying(
            playbackState.value,
            playback,
            model.covers,
            coverClient,
            app.offlineRepository,
            snackbar,
            onPlaylistAdd = playlists::add,
            focus = nowPlayingFocus,
            remote = remote,
            onOutput = output::open,
            player = player,
            travelPx = playerTravel.toFloat(),
            onPlayerSettled = onPlayerSettled,
            onCollapse = { player.animateTo(1f, onSettled = onPlayerSettled) },
            onDetail = { kind, id ->
                resetPlayer()
                if (currentTab == Tab.HOME) switchTab(Tab.HOME, Tab.LIBRARY)
                val root = when {
                    inSearch -> Routes.SEARCH
                    currentTab == Tab.HOME -> Routes.LIBRARY
                    else -> currentTab?.root ?: return@NowPlaying
                }
                if (destination?.route != "$root/${kind.path}/{id}" || entry?.arguments?.getString("id") != id) {
                    openDetail(kind, id, root)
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

    PlaylistDialogHost(playlists, downloads.repository)

    if (showHelp) HelpDialog { showHelp = false }
}

private fun AnimatedContentTransitionScope<NavBackStackEntry>.frameTransitionDuration(): Int =
    if (initialState.destination.route in fastRoutes || targetState.destination.route in fastRoutes) 160 else 700

private val fastRoutes = setOf(Routes.SEARCH, Routes.SETTINGS)

@Composable
private fun rememberLibraryReachable(source: LibrarySource?, networks: Flow<Network?>): Boolean {
    val scope = rememberCoroutineScope()
    val load = remember(source, networks, scope) { LibraryLoad(scope, networks = networks) {} }
    LifecycleResumeEffect(load) {
        load.show(source, revalidate = true)
        onPauseOrDispose { load.hide() }
    }
    val state by load.state.collectAsStateWithLifecycle()
    return (state as? LibraryState.Loaded)?.client != null
}
