// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.

@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.nedrichards.conductor.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nedrichards.conductor.R
import com.nedrichards.conductor.domain.*

@Composable
internal fun DetailScreen(
    item: MusicItem,
    library: LibraryRepository,
    playlists: PlaylistRepository,
    model: ConductorModel,
    artwork: ArtworkSlot,
    actions: MusicActions,
    openItem: (MusicItem) -> Unit,
    navigateBack: () -> Unit,
) {
    var favourite by remember(item) { mutableStateOf(item.favourite) }
    var editable by remember(item) { mutableStateOf(item.editable) }
    var permissionError by remember(item) { mutableStateOf<Issue?>(null) }
    var retry by remember(item) { mutableIntStateOf(0) }
    LaunchedEffect(item, retry) {
        if (item.kind == MusicKind.PLAYLIST) {
            permissionError = null
            try {
                editable = playlists.canEdit(item)
            } catch (error: ConductorException) {
                permissionError = error.issue
            }
        }
    }
    val current = item.copy(favourite = favourite, editable = editable)
    val editActions = mutableListOf<MenuAction>()
    if (current.kind == MusicKind.PLAYLIST && current.editable) {
        val deleteMessage = stringResource(R.string.delete_playlist_message, current.title)
        editActions += MenuAction(R.string.rename) {
            model.dialog = DialogState.Name(R.string.rename_playlist, R.string.playlist_updated, current.title) {
                playlists.rename(current.id, it)
                model.playlistChanged()
                navigateBack()
            }
        }
        editActions += MenuAction(R.string.delete_playlist) {
            model.dialog = DialogState.Confirm(R.string.delete_playlist, deleteMessage, R.string.delete_playlist) {
                playlists.delete(current.id)
                model.playlistChanged()
                navigateBack()
            }
        }
    }
    val favouriteAction = if (current.kind in setOf(MusicKind.TRACK, MusicKind.ALBUM, MusicKind.ARTIST)) {
        listOf(MenuAction(if (favourite) R.string.unfavourite else R.string.favourite) {
            model.run {
                library.setFavourite(current, !favourite)
                favourite = !favourite
                model.favouriteChanged()
            }
        })
    } else emptyList()
    val detailActions = actions.menu(current).filter {
        it.label !in setOf(R.string.play_now, R.string.shuffle_play, R.string.favourite, R.string.unfavourite)
    } + favouriteAction + editActions

    val entries = if (current.kind == MusicKind.PLAYLIST) {
        rememberPaged(listOf("playlist-entries", current.id, model.playlistRevision), cache = model.pages) { playlists.entries(current.id, it) }
    } else null
    val albums = if (current.kind == MusicKind.ARTIST) {
        rememberPaged(listOf("artist-albums", current.id, model.favouriteRevision), cache = model.pages) {
            library.browse(MusicKind.ALBUM, offset = it, parent = current)
        }
    } else null
    val tracks = if (current.kind != MusicKind.PLAYLIST && current.kind != MusicKind.TRACK) {
        rememberPaged(listOf("detail-tracks", current.id, model.favouriteRevision), cache = model.pages) { library.tracks(current, it) }
    } else null

    val listState = rememberLazyListState()
    val playlistOrder = remember(entries?.items) {
        entries?.items.orEmpty().mapIndexed { index, entry -> "playlist-$index-${entry.id}" to index }.toMap()
    }
    val reorderState = rememberListReorder(listState, playlistOrder)
    LazyColumn(
        state = listState,
        modifier = if (entries != null) Modifier.fillMaxSize().testTag("playlist-entries")
            else Modifier.fillMaxSize(),
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Art(current.artwork, artwork, Modifier.size(92.dp), large = true)
                Column(Modifier.weight(1f)) {
                    Text(current.title, style = MaterialTheme.typography.headlineSmall)
                    current.subtitle?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (current.kind == MusicKind.PLAYLIST && !current.editable) {
                        Text(stringResource(R.string.read_only), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            FlowRow(
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = { actions.select(current, SelectionAction.PLAY) }, enabled = !model.busy) {
                    Text(stringResource(R.string.play_now))
                }
                if (current.kind != MusicKind.TRACK) {
                    FilledTonalButton(onClick = { actions.select(current, SelectionAction.SHUFFLE) }, enabled = !model.busy) {
                        Text(stringResource(R.string.shuffle_play))
                    }
                }
                ActionsMenu(current.title, detailActions)
            }
        }
        permissionError?.let { issue -> item { ErrorNotice(issue) { retry++ } } }
        if (entries != null) playlistRows(current, entries, playlists, model, artwork, actions, reorderState, playlistOrder)
        if (albums != null) {
            item { Heading(stringResource(R.string.albums)) }
            mediaItems(albums.items, artwork, actions, openItem)
            item { PageEnd(albums) }
            item { Heading(stringResource(R.string.top_tracks)) }
        }
        if (tracks != null) trackRows(current, tracks, artwork, actions)
    }
}

private fun LazyListScope.trackRows(item: MusicItem, page: Paged<Track>, artwork: ArtworkSlot, actions: MusicActions) {
    val hasDiscs = item.kind == MusicKind.ALBUM && page.items.any { (it.discNumber ?: 0) > 1 }
    itemsIndexed(page.items, key = { _, track -> "track-${track.id}" }) { index, track ->
        val previous = page.items.getOrNull(index - 1)?.discNumber
        val disc = track.discNumber ?: 1
        if (hasDiscs && (index == 0 || disc != (previous ?: 1))) {
            Heading(stringResource(R.string.disc_number, disc))
        }
        TrackRow(track, artwork, actions.menu(track.musicItem(), track)) {
            actions.select(item, SelectionAction.PLAY, expectedOrder = page.items.map { it.id }, offset = index)
        }
    }
    item { PageEnd(page, auto = true) }
}

private fun LazyListScope.playlistRows(
    item: MusicItem,
    page: Paged<PlaylistEntry>,
    playlists: PlaylistRepository,
    model: ConductorModel,
    artwork: ArtworkSlot,
    actions: MusicActions,
    drag: ListReorder,
    order: Map<String, Int>,
) {
    fun rowKey(index: Int, entry: PlaylistEntry) = "playlist-$index-${entry.id}"
    val counts = page.items.groupingBy(PlaylistEntry::id).eachCount()
    if (item.editable && counts.values.any { it > 1 }) {
        item { ErrorNotice(Issue.AMBIGUOUS_PLAYLIST_ENTRY) }
    }
    itemsIndexed(page.items, key = ::rowKey) { index, entry ->
        val track = entry.track
        val editable = item.editable && counts[entry.id] == 1
        val move: (Int) -> Unit = { target ->
            model.run(R.string.playlist_updated) {
                playlists.move(item.id, entry.id, target)
                model.playlistChanged()
            }
        }
        val reorder = buildList {
            if (editable && !model.busy) {
                if (index > 0) add(MenuAction(R.string.move_up) { move(index - 1) })
                if (index < page.items.lastIndex) add(MenuAction(R.string.move_down) { move(index + 1) })
                if (index > 0) add(MenuAction(R.string.move_top) { move(0) })
                if (index < page.items.lastIndex || page.hasMore) {
                    add(MenuAction(R.string.move_bottom) {
                        model.run(R.string.playlist_updated) {
                            playlists.moveToEnd(item.id, entry.id)
                            model.playlistChanged()
                        }
                    })
                }
                add(MenuAction(R.string.remove_playlist_item) {
                    model.run(R.string.playlist_updated) {
                        playlists.remove(item.id, entry.id)
                        model.playlistChanged()
                    }
                })
            }
        }
        val key = rowKey(index, entry)
        val handle: @Composable () -> Unit = {
            if (editable) DragHandle(!model.busy, drag, key, order, move)
        }
        TrackRow(
            track, artwork, reorder + actions.menu(track.musicItem(), track),
            modifier = Modifier.testTag(key).reorderPosition(drag, key, order)
                .reorderActions(reorder),
            handle = handle,
        ) { actions.select(item, SelectionAction.PLAY, expectedOrder = page.items.map { it.id }, offset = index) }
    }
    item { PageEnd(page, auto = true) }
}

@Composable
internal fun TrackRow(
    track: Track,
    artwork: ArtworkSlot,
    actions: List<MenuAction>,
    modifier: Modifier = Modifier,
    handle: @Composable () -> Unit = {},
    open: (() -> Unit)? = null,
) {
    MediaRow(
        track.title, track.artist ?: track.album, track.artwork, artwork, open, actions, modifier,
        end = {
            if (track.durationMs > 0) Text(
                track.durationMs.clockText(), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            handle()
        },
    )
}

@Composable
internal fun Modifier.reorderActions(options: List<MenuAction>): Modifier {
    val actions = options.filter { action ->
        action.label in listOf(R.string.move_up, R.string.move_down, R.string.move_top, R.string.move_bottom)
    }.map { action ->
        CustomAccessibilityAction(stringResource(action.label)) { action.run(); true }
    }
    return if (actions.isEmpty()) this else semantics { customActions = actions }
}
