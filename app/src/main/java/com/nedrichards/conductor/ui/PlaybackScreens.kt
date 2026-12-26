// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.

@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.nedrichards.conductor.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import kotlin.math.roundToInt
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nedrichards.conductor.R
import com.nedrichards.conductor.domain.*

@Composable
internal fun PlaybackState.outputLabel(): String = when (route) {
    RouteKind.LOCAL -> stringResource(R.string.this_phone)
    RouteKind.CAST -> routeName ?: stringResource(R.string.playback)
    RouteKind.CONNECTING -> stringResource(R.string.cast_connecting, routeName.orEmpty())
    RouteKind.SUSPENDED -> stringResource(R.string.cast_reconnecting, routeName.orEmpty())
    RouteKind.NONE -> stringResource(R.string.choose_audio_output)
}

@Composable
internal fun MiniPlayer(
    state: PlaybackState,
    artwork: ArtworkSlot,
    open: () -> Unit,
    toggle: () -> Unit,
    next: () -> Unit,
) {
    val track = state.current?.track ?: state.queue.firstOrNull()?.track ?: return
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.testTag("mini-player").padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.now_playing), onClick = open).padding(start = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Art(track.artwork, artwork, Modifier.size(56.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    state.outputLabel(), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(track.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                track.artist?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, overflow = TextOverflow.Ellipsis)
                }
            }
            PlayButton(state, toggle)
            IconButton(onClick = next, enabled = state.canNext && !state.pending) {
                Icon(Icons.Filled.SkipNext, stringResource(R.string.next_song))
            }
        }
    }
}

@Composable
internal fun QueueScreen(
    state: PlaybackState,
    player: PlaybackController,
    model: ConductorModel,
    actions: MusicActions,
    playlists: PlaylistRepository,
    artwork: ArtworkSlot,
    listState: LazyListState,
) {
    val current = state.current
    val currentAt = state.queue.indexOfFirst { it.id == current?.id }
    val stopAt = if (currentAt < 0) 0 else currentAt + 1
    val upcoming = remember(state.queue, stopAt) { state.queue.drop(stopAt) }
    val order = remember(upcoming) {
        upcoming.mapIndexed { index, entry -> "queue-entry-${entry.id}" to index }.toMap()
    }
    val editable = state.queueEditable && !state.pending &&
        state.route !in listOf(RouteKind.CONNECTING, RouteKind.SUSPENDED)
    val drag = rememberListReorder(listState, order)
    val clear = stringResource(R.string.clear_upcoming_message)

    LazyColumn(Modifier.fillMaxSize().testTag("queue-contents"), state = listState) {
        item {
            OutputButton(state) { model.dialog = DialogState.Output() }
            state.issue?.let { ErrorNotice(it) }
            if (!state.queueComplete) {
                Message(stringResource(R.string.queue_partial))
            } else if (!state.queueEditable && state.route == RouteKind.CAST) {
                Message(stringResource(R.string.queue_read_only))
            }
            if (current != null) {
                Heading(stringResource(R.string.now_playing))
                TrackRow(current.track, artwork, emptyList())
                ProgressRow(state, model, player)
            }
            if (current != null || state.queue.isNotEmpty()) {
                Transport(state, player, model, actions)
                VolumeControl(state, player, model)
            } else if (state.queueComplete) {
                Message(stringResource(R.string.queue_empty), stringResource(R.string.queue_empty_message))
            }
            if (state.queue.isNotEmpty() && state.route == RouteKind.NONE) {
                Message(stringResource(R.string.queue_waiting_message))
            }
        }
        if (current != null || upcoming.isNotEmpty()) {
            item {
                Heading(stringResource(R.string.up_next))
                FlowRow(
                    Modifier.padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (current != null && upcoming.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                val expected = state.queue.map(QueueEntry::id)
                                model.dialog = DialogState.Confirm(R.string.clear_upcoming, clear, R.string.clear_upcoming) {
                                    val latest = player.snapshot()
                                    if (!state.sameOutput(latest)) throw ConductorException(Issue.ROUTE_CHANGED)
                                    if (latest.current?.id != current.id || expected != latest.queue.map(QueueEntry::id)) {
                                        throw ConductorException(Issue.QUEUE_CHANGED)
                                    }
                                    player.clearUpcoming()
                                }
                            },
                            enabled = editable && state.queueComplete,
                        ) { Text(stringResource(R.string.clear_upcoming)) }
                    }
                    if (state.queue.isNotEmpty()) {
                        TextButton(
                            enabled = state.queueComplete && state.queueEditable && !state.pending &&
                                state.queue.all { it.track.serverId != null },
                            onClick = {
                                val ids = state.queue.map { it.track.id }
                                model.dialog = DialogState.Name(R.string.save_queue, R.string.playlist_created) { name ->
                                    playlists.create(name, ids)
                                    model.playlistChanged()
                                }
                            },
                        ) { Text(stringResource(R.string.save_queue)) }
                    }
                }
            }
        }
        if (state.canResumeQueue) item {
            FilledTonalButton(
                onClick = { model.runControl { player.resumeQueue() } },
                modifier = Modifier.padding(horizontal = 16.dp),
                enabled = !state.pending,
            ) { Text(stringResource(R.string.resume_queue)) }
        }
        itemsIndexed(upcoming, key = { _, entry -> "queue-entry-${entry.id}" }) { index, entry ->
            val move: (Int) -> Unit = { destination ->
                model.run {
                    val latest = player.state.value
                    if (state.queue.map(QueueEntry::id) != latest.queue.map(QueueEntry::id) ||
                        state.current?.id != latest.current?.id
                    ) throw ConductorException(Issue.QUEUE_CHANGED)
                    player.move(entry.id, stopAt + destination)
                }
            }
            val options = buildList {
                if (editable) {
                    if (state.route == RouteKind.CAST || state.route == RouteKind.LOCAL) {
                        add(MenuAction(R.string.jump) { model.runControl {
                            if (entry.receiverId == null) actions.withCastConsent(state) { player.jump(entry.id) }
                            else player.jump(entry.id)
                        } })
                    }
                    if (index > 0) add(MenuAction(R.string.move_up) { move(index - 1) })
                    if (index < upcoming.lastIndex) add(MenuAction(R.string.move_down) { move(index + 1) })
                    if (index > 0) add(MenuAction(R.string.move_top) { move(0) })
                    if (index < upcoming.lastIndex && state.queueComplete) {
                        add(MenuAction(R.string.move_bottom) { move(upcoming.lastIndex) })
                    }
                    add(MenuAction(R.string.remove_from_queue, "remove-queue-entry") { model.runControl { player.remove(entry.id) } })
                }
            }
            val key = "queue-entry-${entry.id}"
            ListItem(
                content = { Text(entry.track.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                supportingContent = entry.track.artist?.let { { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
                leadingContent = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.queue_position, index + 1), style = MaterialTheme.typography.labelSmall)
                        Art(entry.track.artwork, artwork, Modifier.size(44.dp))
                    }
                },
                trailingContent = {
                    Row {
                        if (editable) DragHandle(editable, drag, key, order, move)
                        ActionsMenu(entry.track.title, options, "queue-entry-menu-${entry.id}")
                    }
                },
                modifier = Modifier.testTag(key)
                    .reorderPosition(drag, key, order)
                    .reorderActions(options),
            )
        }
        if (current != null && upcoming.isEmpty() && state.queueComplete) {
            item { Message(stringResource(R.string.no_up_next)) }
        }
    }
}

@Composable
internal fun NowPlayingScreen(
    state: PlaybackState,
    player: PlaybackController,
    model: ConductorModel,
    actions: MusicActions,
    artwork: ArtworkSlot,
    openQueue: () -> Unit,
) {
    val track = state.current?.track ?: state.queue.firstOrNull()?.track
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        item { OutputButton(state) { model.dialog = DialogState.Output() } }
        state.issue?.let { item { ErrorNotice(it) } }
        if (track != null) {
            item {
                Art(track.artwork, artwork, Modifier.widthIn(max = 400.dp).fillMaxWidth().aspectRatio(1f), large = true)
            }
            item {
                Column(
                    Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(track.title, style = MaterialTheme.typography.headlineMedium)
                    track.artist?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
                    track.album?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            item { ProgressRow(state, model, player) }
            item { Transport(state, player, model, actions) }
            item { VolumeControl(state, player, model) }
        } else {
            item { Message(stringResource(R.string.queue_empty), stringResource(R.string.queue_empty_message)) }
        }
        item { TextButton(onClick = openQueue) { Text(stringResource(R.string.queue)) } }
    }
}

@Composable
private fun OutputButton(state: PlaybackState, onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        label = { Text(state.outputLabel()) },
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

@Composable
private fun PlayButton(state: PlaybackState, onClick: () -> Unit, prominent: Boolean = false) {
    val playing = state.status == PlayStatus.PLAYING || state.status == PlayStatus.BUFFERING
    val label = stringResource(if (playing) R.string.pause else R.string.play)
    val icon = if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow
    val enabled = !state.pending && (state.canPlay || state.route == RouteKind.NONE && state.queue.isNotEmpty())
    if (prominent) {
        FilledIconButton(onClick, modifier = Modifier.size(60.dp), enabled = enabled) { Icon(icon, label) }
    } else IconButton(onClick, enabled = enabled) { Icon(icon, label) }
}

@Composable
private fun Transport(
    state: PlaybackState,
    player: PlaybackController,
    model: ConductorModel,
    actions: MusicActions,
) {
    val controlsAvailable = !state.pending && state.route in listOf(RouteKind.LOCAL, RouteKind.CAST)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconToggleButton(
            checked = state.shuffle,
            onCheckedChange = { model.runControl { player.setShuffle(it) } },
            enabled = controlsAvailable && state.current != null && state.queueEditable && state.queueComplete,
        ) {
            Icon(Icons.Filled.Shuffle, stringResource(if (state.shuffle) R.string.shuffle_on else R.string.shuffle_off),
                tint = if (state.shuffle) MaterialTheme.colorScheme.primary else LocalContentColor.current)
        }
        IconButton(onClick = { model.runControl { player.previous() } }, enabled = controlsAvailable && state.canPrevious) {
            Icon(Icons.Filled.SkipPrevious, stringResource(R.string.previous_song))
        }
        PlayButton(state, actions::toggle, prominent = true)
        IconButton(onClick = { model.runControl { player.next() } }, enabled = controlsAvailable && state.canNext) {
            Icon(Icons.Filled.SkipNext, stringResource(R.string.next_song))
        }
        val repeatLabel = when (state.repeat) {
            RepeatMode.OFF -> R.string.repeat_off
            RepeatMode.ALL -> R.string.repeat_on
            RepeatMode.ONE -> R.string.repeat_one
        }
        IconButton(
            onClick = {
                val next = RepeatMode.entries[(state.repeat.ordinal + 1) % RepeatMode.entries.size]
                model.runControl { player.setRepeat(next) }
            },
            enabled = controlsAvailable && state.current != null && state.queueEditable,
        ) {
            Icon(
                if (state.repeat == RepeatMode.ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                stringResource(repeatLabel),
                tint = if (state.repeat != RepeatMode.OFF) MaterialTheme.colorScheme.primary else LocalContentColor.current,
            )
        }
    }
}

@Composable
private fun ProgressRow(state: PlaybackState, model: ConductorModel, player: PlaybackController) {
    val maximum = state.durationMs.coerceAtLeast(1L)
    var preview by remember(state.routeEpoch, state.current?.id, state.current?.receiverId, maximum) { mutableStateOf<Float?>(null) }
    val live by player.state.collectAsStateWithLifecycle()
    val marker = preview ?: live.positionMs.toFloat().coerceIn(0f, maximum.toFloat())
    val description = stringResource(R.string.seek)
    val elapsed = marker.toLong().clockText()
    val time = stringResource(R.string.seek_position, elapsed, state.durationMs.clockText())
    Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = 16.dp)) {
        val slider = remember(state.routeEpoch, state.current?.id, state.current?.receiverId, maximum) {
            SliderState(marker, 0, 0f..maximum.toFloat())
        }
        slider.value = marker
        Slider(
            state = slider,
            onValueChange = { preview = it },
            onValueChangeFinished = {
                val position = preview?.toLong()
                preview = null
                if (position != null) model.runControl { player.seek(position) }
            },
            enabled = state.canSeek && state.durationMs > 0 && !state.pending,
            modifier = Modifier.semantics {
                contentDescription = description
                if (state.durationMs > 0) stateDescription = time
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(elapsed, style = MaterialTheme.typography.labelMedium)
            if (state.durationMs > 0) Text(state.durationMs.clockText(), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun VolumeControl(state: PlaybackState, player: PlaybackController, model: ConductorModel) {
    val volume = state.volume ?: return
    var preview by remember(state.routeEpoch, state.route) { mutableStateOf<Float?>(null) }
    val volumeDescription = stringResource(R.string.volume)
    val level = preview ?: volume.coerceIn(0f, 1f)
    val percentage = stringResource(R.string.volume_percentage, (level * 100).roundToInt())
    Row(
        Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val muted = state.muted
        if (muted != null) {
            IconToggleButton(
                checked = muted,
                onCheckedChange = { model.runControl { player.setMuted(it) } },
                enabled = !state.pending,
            ) {
                Icon(if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    stringResource(if (muted) R.string.unmute else R.string.mute))
            }
        } else {
            Icon(Icons.AutoMirrored.Filled.VolumeUp, null, Modifier.padding(end = 12.dp))
        }
        val slider = remember(state.routeEpoch) { SliderState(level) }
        slider.value = level
        Slider(
            state = slider,
            onValueChange = { preview = it },
            onValueChangeFinished = {
                val desired = preview
                preview = null
                if (desired != null) model.runControl { player.setVolume(desired) }
            },
            enabled = !state.pending,
            modifier = Modifier.weight(1f).semantics {
                contentDescription = volumeDescription
                stateDescription = percentage
            },
        )
        Text(percentage, style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(start = 8.dp).widthIn(min = 40.dp))
    }
}
