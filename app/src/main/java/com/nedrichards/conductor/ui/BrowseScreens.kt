// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.

@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.nedrichards.conductor.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.annotation.StringRes
import com.nedrichards.conductor.R
import com.nedrichards.conductor.domain.*

private val SearchKinds = listOf(MusicKind.TRACK, MusicKind.ALBUM, MusicKind.ARTIST, MusicKind.PLAYLIST)
private val LibraryKinds = listOf(MusicKind.ALBUM, MusicKind.ARTIST, MusicKind.TRACK, MusicKind.GENRE)

@Composable
internal fun SearchScreen(
    libraryId: String?,
    library: LibraryRepository,
    settings: SettingsRepository,
    preferences: Preferences,
    model: ConductorModel,
    artwork: ArtworkSlot,
    actions: MusicActions,
    openItem: (MusicItem) -> Unit,
    openPlaylists: () -> Unit,
    openFavourites: () -> Unit,
) {
    var input by rememberSaveable { mutableStateOf("") }
    val query = input.trim()
    val focus = LocalFocusManager.current
    val commit: () -> Unit = {
        if (query.isNotBlank()) model.recordSearch(settings, query)
        focus.clearFocus()
    }
    Column(Modifier.fillMaxSize()) {
        CatalogueSearchField(
            input = input,
            onValueChange = { input = it },
            label = R.string.search,
            hint = R.string.search_hint,
            tag = "search-query",
            onSearch = commit,
        )
        if (query.isBlank()) {
            val recent = rememberPaged(listOf("recent", libraryId, model.favouriteRevision)) { offset -> library.recent(offset) }
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    FlowRow(
                        Modifier.padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AssistChip(openPlaylists, { Text(stringResource(R.string.playlists)) })
                        AssistChip(openFavourites, { Text(stringResource(R.string.favourites)) })
                    }
                }
                if (preferences.recentSearches.isNotEmpty()) {
                    item { Heading(stringResource(R.string.recent_searches)) }
                    items(preferences.recentSearches, key = { "query-$it" }) { recentQuery ->
                        ListItem(
                            headlineContent = { Text(recentQuery) },
                            modifier = Modifier.clickable { input = recentQuery },
                        )
                    }
                    item {
                        TextButton(onClick = { model.run(R.string.cleared_history) { settings.clearSearches() } },
                            modifier = Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.clear_history)) }
                    }
                }
                item { Heading(stringResource(R.string.recent_plays)) }
                mediaItems(recent.items, artwork, actions, openItem)
                item { PageEnd(recent) }
            }
        } else {
            val pages = SearchKinds.map { kind ->
                kind to rememberPaged(
                    listOf("search", query, kind, libraryId, model.favouriteRevision, model.playlistRevision),
                    delayMs = 320, cache = model.pages,
                ) { offset -> library.search(query, kind, offset = offset) }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                val noMatches = pages.all { (_, page) -> !page.busy && page.error == null && page.items.isEmpty() && !page.hasMore }
                if (noMatches) item { Message(stringResource(R.string.no_results, query)) }
                pages.forEach { (kind, page) ->
                    if (page.items.isNotEmpty() || page.error != null || page.hasMore && !page.busy) {
                        item(key = "kind-${kind.name}") { Heading(stringResource(kind.label())) }
                        mediaItems(page.items, artwork, actions, {
                            commit()
                            openItem(it)
                        })
                        item { PageEnd(page, showEmpty = false) }
                    }
                }
                if (pages.any { (_, page) -> page.busy && page.items.isEmpty() }) item { Loading() }
            }
        }
    }
}

@Composable
internal fun LibraryScreen(
    libraryId: String?,
    library: LibraryRepository,
    model: ConductorModel,
    artwork: ArtworkSlot,
    actions: MusicActions,
    openItem: (MusicItem) -> Unit,
    openFavourites: () -> Unit,
    searchOpen: Boolean,
    searchFocusRequested: Boolean,
    onSearchFocusHandled: () -> Unit,
) {
    var kind by rememberSaveable { mutableStateOf(MusicKind.ALBUM) }
    var sort by rememberSaveable { mutableStateOf(MusicSort.NAME) }
    var input by rememberSaveable(searchOpen, libraryId) { mutableStateOf("") }
    val query = input.trim().takeIf { searchOpen && it.isNotEmpty() }
    val indexed = !searchOpen &&
        (kind == MusicKind.ALBUM || kind == MusicKind.ARTIST) && sort != MusicSort.RECENTLY_ADDED
    val browseGrid = key(kind, sort, libraryId) { rememberLazyGridState() }
    val browseList = key(kind, sort, libraryId) { rememberLazyListState() }
    Column(Modifier.fillMaxSize()) {
        if (searchOpen) {
            val focus = LocalFocusManager.current
            CatalogueSearchField(
                input = input,
                onValueChange = { input = it },
                label = R.string.search_this_list,
                tag = "library-search-query",
                focusRequested = searchFocusRequested,
                onFocusHandled = onSearchFocusHandled,
                onSearch = { focus.clearFocus() },
            )
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LibraryKinds.forEach {
                FilterChip(it == kind, { kind = it }, { Text(stringResource(it.label())) })
            }
            Box {
                var sortOpen by remember { mutableStateOf(false) }
                val sortLabel = stringResource(when (sort) {
                    MusicSort.NAME -> R.string.library_sort_ascending
                    MusicSort.NAME_DESCENDING -> R.string.library_sort_descending
                    MusicSort.RECENTLY_ADDED -> R.string.sort_recent
                })
                val sortDescription = stringResource(R.string.library_sort_description, sortLabel)
                AssistChip(
                    onClick = { sortOpen = true },
                    label = { Text(sortLabel) },
                    modifier = Modifier.semantics { contentDescription = sortDescription },
                    trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null) },
                )
                DropdownMenu(sortOpen, { sortOpen = false }) {
                    MusicSort.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(stringResource(option.label())) },
                            trailingIcon = if (option == sort) {
                                { Icon(Icons.Filled.Check, stringResource(R.string.library_sort_selected)) }
                            } else null,
                            onClick = {
                                sort = option
                                sortOpen = false
                            },
                        )
                    }
                }
            }
            AssistChip(openFavourites, { Text(stringResource(R.string.favourites)) })
        }
        if (indexed) {
            key(kind, sort, libraryId, model.favouriteRevision) {
                IndexedLibrary(
                    albums = kind == MusicKind.ALBUM,
                    descending = sort == MusicSort.NAME_DESCENDING,
                    state = browseGrid,
                    fetch = { offset, limit -> library.browse(kind, offset, limit, sort = sort) },
                ) { item ->
                    if (kind == MusicKind.ALBUM) LibraryAlbum(item, artwork, actions, openItem)
                    else MediaRow(item.title, item.subtitle, item.artwork, artwork, { openItem(item) }, actions.menu(item))
                }
            }
        } else key(kind, sort, query, libraryId) {
            val page = rememberPaged(
                listOf("browse", kind, sort, query, libraryId, model.favouriteRevision),
                delayMs = if (query == null) 0 else 320,
                cache = model.pages,
            ) { offset -> library.browse(kind, offset = offset, sort = sort, searchTerm = query) }
            if (kind == MusicKind.ALBUM && !searchOpen) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(146.dp),
                    state = browseGrid,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(page.items, key = { it.id }) { album ->
                        LibraryAlbum(album, artwork, actions, openItem)
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) { LibraryPageEnd(page, query) }
                }
            } else LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = if (searchOpen) rememberLazyListState() else browseList,
            ) {
                mediaItems(page.items, artwork, actions, openItem)
                item { LibraryPageEnd(page, query) }
            }
        }
    }
}

@Composable
private fun CatalogueSearchField(
    input: String,
    onValueChange: (String) -> Unit,
    @StringRes label: Int,
    tag: String,
    @StringRes hint: Int? = null,
    focusRequested: Boolean = false,
    onFocusHandled: () -> Unit = {},
    onSearch: () -> Unit,
) {
    val requester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(focusRequested) {
        if (focusRequested) {
            requester.requestFocus()
            keyboard?.show()
            onFocusHandled()
        }
    }
    OutlinedTextField(
        value = input,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            .focusRequester(requester).testTag(tag),
        label = { Text(stringResource(label)) },
        placeholder = hint?.let { { Text(stringResource(it), maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        leadingIcon = { Icon(Icons.Filled.Search, null) },
        trailingIcon = {
            if (input.isNotEmpty()) IconButton(onClick = { onValueChange("") }) {
                Icon(Icons.Filled.Clear, stringResource(R.string.clear_search))
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
    )
}

@Composable
private fun LibraryPageEnd(page: Paged<MusicItem>, query: String?) {
    if (query != null && !page.busy && page.error == null && page.items.isEmpty() && !page.hasMore) {
        Message(stringResource(R.string.no_results, query))
    } else {
        PageEnd(page, auto = true)
    }
}

@Composable
private fun LibraryAlbum(album: MusicItem, artwork: ArtworkSlot, actions: MusicActions, openItem: (MusicItem) -> Unit) {
    Column(Modifier.clickable { openItem(album) }) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            Art(album.artwork, artwork, Modifier.matchParentSize(), large = true)
            Surface(
                modifier = Modifier.align(Alignment.TopEnd).padding(2.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                ActionsMenu(album.title, actions.menu(album))
            }
        }
        Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            Text(album.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall)
            album.subtitle?.let {
                Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun MusicSort.label(): Int = when (this) {
    MusicSort.NAME -> R.string.sort_a_z
    MusicSort.NAME_DESCENDING -> R.string.sort_z_a
    MusicSort.RECENTLY_ADDED -> R.string.sort_recent
}

@Composable
internal fun FavouritesScreen(
    library: LibraryRepository,
    libraryId: String?,
    model: ConductorModel,
    artwork: ArtworkSlot,
    actions: MusicActions,
    openItem: (MusicItem) -> Unit,
) {
    val page = rememberPaged(listOf("favourites", libraryId, model.favouriteRevision), cache = model.pages) { offset -> library.favourites(offset) }
    LazyColumn(Modifier.fillMaxSize()) {
        mediaItems(page.items, artwork, actions, openItem)
        item { PageEnd(page, auto = true) }
    }
}

@Composable
internal fun PlaylistsScreen(
    playlists: PlaylistRepository,
    model: ConductorModel,
    artwork: ArtworkSlot,
    actions: MusicActions,
    openItem: (MusicItem) -> Unit,
) {
    val page = rememberPaged(listOf("playlists", model.playlistRevision), cache = model.pages) { offset -> playlists.playlists(offset) }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            FilledTonalButton(
                onClick = {
                    model.dialog = DialogState.Name(R.string.create_playlist, R.string.playlist_created) { name ->
                        playlists.create(name)
                        model.playlistChanged()
                    }
                },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            ) { Text(stringResource(R.string.create_playlist)) }
        }
        mediaItems(page.items, artwork, actions, openItem)
        item { PageEnd(page, auto = true) }
    }
}

internal fun LazyListScope.mediaItems(
    media: List<MusicItem>,
    artwork: ArtworkSlot,
    actions: MusicActions,
    openItem: (MusicItem) -> Unit,
) {
    items(media, key = { "${it.kind}-${it.id}" }) { item ->
        MediaRow(item.title, item.subtitle, item.artwork, artwork, { openItem(item) }, actions.menu(item))
    }
}
