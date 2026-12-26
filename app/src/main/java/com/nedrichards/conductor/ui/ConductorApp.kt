// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.nedrichards.conductor.ui

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.nedrichards.conductor.R
import com.nedrichards.conductor.domain.*

private enum class Destination(val path: String, val title: Int, val icon: ImageVector) {
    SEARCH("search", R.string.search, Icons.Filled.Search),
    LIBRARY("library", R.string.library, Icons.Filled.LibraryMusic),
    PLAYLISTS("playlists", R.string.playlists, Icons.AutoMirrored.Filled.PlaylistPlay),
    QUEUE("queue", R.string.queue, Icons.AutoMirrored.Filled.QueueMusic),
}

@Composable
fun ConductorApp(
    accountRepository: AccountRepository,
    libraryRepository: LibraryRepository,
    playlistRepository: PlaylistRepository,
    settingsRepository: SettingsRepository,
    playbackController: PlaybackController,
    castButton: @Composable () -> Unit,
    artwork: @Composable (ArtworkRef, Modifier) -> Unit,
    versionName: String,
    lanPermissionRequired: Boolean = false,
    requestLanPermission: () -> Unit = {},
) {
    val accountState by accountRepository.state.collectAsStateWithLifecycle()
    val preferences by settingsRepository.preferences.collectAsStateWithLifecycle()
    var chooseInitialLibrary by remember { mutableStateOf(false) }
    ConductorTheme(preferences) {
        Surface(Modifier.fillMaxSize()) {
            when (val signedIn = accountState) {
                AccountState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                AccountState.SignedOut, AccountState.Expired -> Onboarding(
                    accountRepository, signedIn == AccountState.Expired,
                    lanPermissionRequired, requestLanPermission, { chooseInitialLibrary = true },
                )
                is AccountState.SignedIn -> key(signedIn.account.serverId, signedIn.account.userId) {
                    SignedInApp(
                        signedIn.account, preferences, accountRepository, libraryRepository, playlistRepository,
                        settingsRepository, playbackController, castButton, artwork, versionName,
                        lanPermissionRequired, requestLanPermission, chooseInitialLibrary,
                        { chooseInitialLibrary = false },
                    )
                }
            }
        }
    }
}

@Composable
private fun SignedInApp(
    account: Account,
    preferences: Preferences,
    accounts: AccountRepository,
    library: LibraryRepository,
    playlists: PlaylistRepository,
    settings: SettingsRepository,
    playback: PlaybackController,
    castButton: @Composable () -> Unit,
    artwork: ArtworkSlot,
    versionName: String,
    lanPermissionRequired: Boolean,
    requestLanPermission: () -> Unit,
    chooseInitialLibrary: Boolean,
    initialLibraryChosen: () -> Unit,
) {
    val model: ConductorModel = viewModel(key = "music:${account.serverId}:${account.userId}")
    val playbackSnapshot = playback.state.collectAsStateWithLifecycle()
    val state by remember(playbackSnapshot) {
        derivedStateOf(structuralEqualityPolicy()) { playbackSnapshot.value.copy(positionMs = 0) }
    }
    val snackbar = remember { SnackbarHostState() }
    val replaceMessage = stringResource(R.string.replace_queue_message)
    val consent = stringResource(R.string.cast_consent_help)
    val actions = remember(model, library, playlists, playback, replaceMessage, accounts, consent) {
        MusicActions(model, library, playlists, playback, replaceMessage, accounts, consent)
    }

    val feedbackLabel = model.mutationIssue?.label() ?: model.feedback
    val feedbackText = if (feedbackLabel != null) stringResource(feedbackLabel) else null
    LaunchedEffect(feedbackLabel, feedbackText) {
        if (feedbackText != null) {
            snackbar.showSnackbar(feedbackText)
            model.feedback = null
            model.mutationIssue = null
        }
    }
    val castConnectionFailed = state.issue == Issue.CAST_CONNECTION_FAILED && model.dialog !is DialogState.Output
    val castConnectionMessage = stringResource(R.string.issue_cast_connection)
    LaunchedEffect(castConnectionFailed, castConnectionMessage) {
        if (castConnectionFailed) snackbar.showSnackbar(castConnectionMessage)
    }

    val queueList = rememberLazyListState()
    val queueHeaderOffscreen by remember(queueList) {
        derivedStateOf { queueList.firstVisibleItemIndex > 0 }
    }
    val nav = rememberNavController()
    val currentEntry by nav.currentBackStackEntryAsState()
    val route = currentEntry?.destination?.route
    var librarySearchOpen by rememberSaveable { mutableStateOf(false) }
    var librarySearchFocusRequested by remember { mutableStateOf(false) }
    val currentTab = Destination.entries.firstOrNull { it.path == route }
    val openItem: (MusicItem) -> Unit = { item -> nav.navigate(item.destination()) }
    val navigateTab: (Destination) -> Unit = { destination ->
        nav.navigate(destination.path) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    val title = when (route) {
        "settings" -> stringResource(R.string.settings)
        "now" -> stringResource(R.string.now_playing)
        "about" -> stringResource(R.string.notices)
        "favourites" -> stringResource(R.string.favourites)
        DetailRoute -> Uri.decode(currentEntry?.arguments?.getString("item")?.substringBefore('~').orEmpty())
        else -> stringResource(currentTab?.title ?: R.string.search)
    }

    BoxWithConstraints {
        val rail = maxWidth >= 600.dp
        val showNav = currentTab != null
        val density = LocalDensity.current
        val imeInsets = WindowInsets.ime
        val keyboardVisible by remember(density, imeInsets) {
            derivedStateOf { imeInsets.getBottom(density) > 0 }
        }
        Row(Modifier.fillMaxSize()) {
            if (rail && showNav) {
                NavigationRail(modifier = Modifier.padding(horizontal = 8.dp)) {
                    Spacer(Modifier.weight(1f))
                    Destination.entries.forEach { item ->
                        NavigationRailItem(
                            selected = item == currentTab,
                            onClick = { navigateTab(item) },
                            icon = { Icon(item.icon, null) },
                            label = { Text(stringResource(item.title)) },
                            modifier = Modifier.testTag("destination-${item.path}"),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }
            }
            Scaffold(
                modifier = Modifier.weight(1f),
                topBar = {
                    TopAppBar(
                        title = {
                            val showOutput = route !in listOf("settings", "about", "now", Destination.QUEUE.path)
                            val outputAction = if (showOutput) Modifier.testTag("current-output")
                                .heightIn(min = 48.dp)
                                .clickable(onClickLabel = stringResource(R.string.choose_audio_output)) {
                                    model.dialog = DialogState.Output()
                                } else Modifier
                            Column(outputAction, verticalArrangement = Arrangement.Center) {
                                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (showOutput) {
                                    Text(
                                        state.outputLabel(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        },
                        navigationIcon = {
                            if (currentTab == null && nav.previousBackStackEntry != null) {
                                IconButton(onClick = { nav.navigateUp() }) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                                }
                            }
                        },
                        actions = {
                            if (currentTab == Destination.SEARCH || currentTab == Destination.PLAYLISTS) {
                                IconButton(onClick = model::refreshCatalogue, enabled = !model.busy) {
                                    Icon(Icons.Filled.Refresh, stringResource(R.string.refresh_catalogue))
                                }
                            }
                            if (currentTab == Destination.LIBRARY) {
                                IconButton(onClick = {
                                    librarySearchOpen = !librarySearchOpen
                                    librarySearchFocusRequested = librarySearchOpen
                                }) {
                                    if (librarySearchOpen) Icon(Icons.Filled.Close, stringResource(R.string.close_library_search))
                                    else Icon(Icons.Filled.Search, stringResource(R.string.search_library))
                                }
                            }
                            if (route !in listOf("settings", "about") && state.castAvailable) castButton()
                            if (route !in listOf("settings", "about")) {
                                IconButton(onClick = { nav.navigate("settings") { launchSingleTop = true } }) {
                                    Icon(Icons.Filled.Settings, stringResource(R.string.settings))
                                }
                            }
                        },
                    )
                },
                bottomBar = {
                    val showMiniPlayer = route != "now" && (route != Destination.QUEUE.path || queueHeaderOffscreen) &&
                        (state.current != null || state.queue.isNotEmpty())
                    if (!keyboardVisible && (showMiniPlayer || showNav && !rail)) {
                        Column {
                            if (showMiniPlayer) {
                                MiniPlayer(
                                    state, artwork, { nav.navigate("now") { launchSingleTop = true } },
                                    actions::toggle, { model.runControl { playback.next() } },
                                )
                            }
                            if (showNav && !rail) {
                                NavigationBar {
                                    Destination.entries.forEach { item ->
                                        NavigationBarItem(
                                            selected = item == currentTab,
                                            onClick = { navigateTab(item) },
                                            icon = { Icon(item.icon, null) },
                                            label = { Text(stringResource(item.title), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                            modifier = Modifier.testTag("destination-${item.path}"),
                                        )
                                    }
                                }
                            } else {
                                Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                            }
                        }
                    }
                },
                snackbarHost = { SnackbarHost(snackbar) },
            ) { insets ->
                Column(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding()) {
                    if (model.busy || state.pending) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        val message = when (state.operation) {
                            QueueOperation.PREPARING -> R.string.preparing_speaker
                            QueueOperation.WAITING -> R.string.waiting_speaker
                            QueueOperation.ADDING -> R.string.adding_songs
                            QueueOperation.RECONCILING -> R.string.checking_queue
                            null -> if (model.loadingSelection && !state.pending) R.string.loading_songs else null
                        }
                        var showLabel by remember { mutableStateOf(false) }
                        LaunchedEffect(Unit) {
                            kotlinx.coroutines.delay(400)
                            showLabel = true
                        }
                        if (showLabel && message != null) Text(
                            stringResource(message), Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    if (lanPermissionRequired && route != "settings") {
                        PermissionNotice(requestLanPermission)
                    }
                    NavHost(nav, Destination.SEARCH.path, modifier = Modifier.fillMaxSize()) {
                        composable(Destination.SEARCH.path) {
                            SearchScreen(
                                account.libraryId, library, settings, preferences, model, artwork, actions, openItem,
                                { navigateTab(Destination.PLAYLISTS) }, { nav.navigate("favourites") },
                            )
                        }
                        composable(Destination.LIBRARY.path) {
                            LibraryScreen(
                                account.libraryId, library, model, artwork, actions, openItem,
                                { nav.navigate("favourites") },
                                searchOpen = librarySearchOpen,
                                searchFocusRequested = librarySearchFocusRequested,
                                onSearchFocusHandled = { librarySearchFocusRequested = false },
                            )
                        }
                        composable(Destination.PLAYLISTS.path) { PlaylistsScreen(playlists, model, artwork, actions, openItem) }
                        composable(Destination.QUEUE.path) { QueueScreen(state, playback, model, actions, playlists, artwork, queueList) }
                        composable("now") {
                            NowPlayingScreen(state, playback, model, actions, artwork) { navigateTab(Destination.QUEUE) }
                        }
                        composable("settings") {
                            SettingsScreen(
                                account, preferences, state, accounts, settings, model, versionName,
                                lanPermissionRequired, requestLanPermission,
                                { nav.navigate("about") },
                            )
                        }
                        composable("about") { NoticesScreen(versionName) }
                        composable("favourites") {
                            FavouritesScreen(library, account.libraryId, model, artwork, actions, openItem)
                        }
                        composable(DetailRoute) { entry ->
                            val item = entry.arguments?.getString("item")?.parseItem()
                            if (item != null) {
                                DetailScreen(
                                    item, library, playlists, model, artwork, actions, openItem,
                                    navigateBack = { nav.navigateUp() },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    MusicDialogs(model, state, playback, playlists, actions, castButton, preferences.lastRouteName)
    if (chooseInitialLibrary && account.libraries.size > 1) {
        LibraryPicker(account, initialLibraryChosen) { id ->
            initialLibraryChosen()
            model.run { accounts.selectLibrary(id) }
        }
    } else if (chooseInitialLibrary) {
        LaunchedEffect(account.libraries.size) { initialLibraryChosen() }
    }
}

private const val DetailRoute = "detail/{item}"

private fun MusicItem.destination(): String {
    val fields = listOf(
        title, id, kind.name, subtitle.orEmpty(), artwork?.itemId.orEmpty(), artwork?.tag.orEmpty(),
        favourite.toString(), count?.toString().orEmpty(), editable.toString(), serverId.orEmpty(),
    )
    return "detail/" + Uri.encode(fields.joinToString("~") { Uri.encode(it).replace("~", "%7E") })
}

private fun String.parseItem(): MusicItem? {
    val fields = split('~').map(Uri::decode)
    if (fields.size != 10) return null
    val kind = MusicKind.entries.firstOrNull { it.name == fields[2] } ?: return null
    val art = fields[4].takeIf(String::isNotEmpty)?.let { ArtworkRef(it, fields[5].takeIf(String::isNotEmpty)) }
    return MusicItem(
        id = fields[1], title = fields[0], kind = kind, subtitle = fields[3].takeIf(String::isNotEmpty), artwork = art,
        favourite = fields[6].toBoolean(), count = fields[7].toIntOrNull(), editable = fields[8].toBoolean(),
        serverId = fields[9].takeIf(String::isNotEmpty),
    )
}
