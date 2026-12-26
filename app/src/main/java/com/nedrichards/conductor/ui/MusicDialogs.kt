// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.

package com.nedrichards.conductor.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.nedrichards.conductor.R
import com.nedrichards.conductor.domain.*

@Composable
internal fun MusicDialogs(
    model: ConductorModel,
    state: PlaybackState,
    player: PlaybackController,
    playlists: PlaylistRepository,
    actions: MusicActions,
    castButton: @Composable () -> Unit,
    lastRouteName: String?,
) {
    fun dismiss() { model.dialog = null }
    when (val dialog = model.dialog) {
        is DialogState.Confirm -> AlertDialog(
            onDismissRequest = ::dismiss,
            title = { Text(stringResource(dialog.title)) },
            text = { Text(dialog.message) },
            confirmButton = {
                TextButton(onClick = {
                    dismiss()
                    model.run(work = dialog.run)
                }, enabled = !model.busy) { Text(stringResource(dialog.button)) }
            },
            dismissButton = { TextButton(onClick = ::dismiss) { Text(stringResource(R.string.cancel)) } },
        )
        is DialogState.Name -> key(dialog) {
            var name by remember { mutableStateOf(dialog.initial) }
            AlertDialog(
                onDismissRequest = ::dismiss,
                title = { Text(stringResource(dialog.title)) },
                text = {
                    OutlinedTextField(
                        value = name, onValueChange = { name = it },
                        label = { Text(stringResource(R.string.playlist_name)) },
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        singleLine = true,
                    )
                },
                confirmButton = {
                    TextButton(
                        enabled = !model.busy && name.isNotBlank(),
                        onClick = {
                            val value = name.trim()
                            dismiss()
                            model.run(dialog.success) { dialog.run(value) }
                        },
                    ) { Text(stringResource(R.string.save)) }
                },
                dismissButton = { TextButton(onClick = ::dismiss) { Text(stringResource(R.string.cancel)) } },
            )
        }
        is DialogState.AddToPlaylist -> {
            val page = rememberPaged(dialog) { playlists.playlists(it) }
            val ids = remember(dialog) { dialog.tracks.map(Track::id) }
            val denied = remember(dialog) { mutableStateMapOf<String, Boolean>() }
            var checking by remember(dialog) { mutableStateOf<String?>(null) }
            AlertDialog(
                onDismissRequest = ::dismiss,
                title = { Text(stringResource(R.string.add_to_playlist)) },
                text = {
                    LazyColumn(Modifier.heightIn(max = 340.dp)) {
                        items(page.items, key = MusicItem::id) { playlist ->
                            ListItem(
                                headlineContent = { Text(playlist.title) },
                                supportingContent = if (playlist.id in denied) {
                                    { Text(stringResource(R.string.read_only)) }
                                } else null,
                                trailingContent = if (checking == playlist.id) {
                                    { CircularProgressIndicator(Modifier.size(24.dp)) }
                                } else null,
                                modifier = Modifier.clickable(enabled = !model.busy && playlist.id !in denied) {
                                    model.run {
                                        checking = playlist.id
                                        val allowed = try {
                                            playlists.canEdit(playlist)
                                        } catch (error: ConductorException) {
                                            if (model.dialog === dialog) dismiss()
                                            throw error
                                        } finally {
                                            checking = null
                                        }
                                        if (model.dialog !== dialog) return@run
                                        if (!allowed) {
                                            denied[playlist.id] = true
                                            return@run
                                        }
                                        dismiss()
                                        try {
                                            playlists.add(playlist.id, ids)
                                            model.feedback = R.string.playlist_added
                                        } finally {
                                            model.playlistChanged()
                                        }
                                    }
                                },
                            )
                        }
                        if (!page.busy && page.error == null && page.items.isEmpty()) {
                            item {
                                Text(
                                    stringResource(R.string.no_editable_playlists),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                )
                            }
                        }
                        item { PageEnd(page, showEmpty = false) }
                    }
                },
                confirmButton = {
                    TextButton(enabled = !model.busy, onClick = {
                        model.dialog = DialogState.Name(R.string.create_and_add, R.string.playlist_created) { name ->
                            playlists.create(name, ids)
                            model.playlistChanged()
                        }
                    }) { Text(stringResource(R.string.create_and_add)) }
                },
                dismissButton = { TextButton(onClick = ::dismiss) { Text(stringResource(R.string.cancel)) } },
            )
        }
        is DialogState.Output -> {
            val choosingForPlay = dialog.selection != null || dialog.draft != null
            val stopMessage = stringResource(R.string.stop_cast_message, state.outputLabel())
            val outputBusy = state.pending || model.busy
            AlertDialog(
                modifier = Modifier.testTag("choose-output"),
                onDismissRequest = ::dismiss,
                title = { Text(stringResource(R.string.choose_audio_output)) },
                text = {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (state.route != RouteKind.NONE) Text(state.outputLabel(), style = MaterialTheme.typography.titleSmall)
                        if (state.issue == Issue.CAST_CONNECTION_FAILED) ErrorNotice(Issue.CAST_CONNECTION_FAILED)
                        if (state.route == RouteKind.CONNECTING || state.route == RouteKind.SUSPENDED) {
                            TextButton(onClick = {
                                dismiss()
                                model.runControl { player.disconnectCast(stop = false) }
                            }) { Text(stringResource(R.string.detach)) }
                        }
                        if (state.castAvailable) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.select_speaker), modifier = Modifier.weight(1f))
                                castButton()
                            }
                            if (state.route == RouteKind.NONE && !lastRouteName.isNullOrBlank()) {
                                Text(stringResource(R.string.last_output, lastRouteName), style = MaterialTheme.typography.bodySmall)
                            }
                        } else Text(stringResource(R.string.device_unavailable))
                        if (choosingForPlay && state.route == RouteKind.CAST) {
                            Button(enabled = !outputBusy, onClick = {
                                dismiss()
                                model.run {
                                    val checked = player.snapshot()
                                    if (!state.sameOutput(checked)) throw ConductorException(Issue.ROUTE_CHANGED)
                                    when {
                                        dialog.selection != null -> actions.playOrConfirm(dialog.selection, checked)
                                        checked.queue.map(QueueEntry::track) == dialog.draft?.tracks &&
                                            checked.current == null -> actions.toggleOn(checked)
                                        dialog.draft != null -> actions.playOrConfirm(dialog.draft, checked)
                                    }
                                }
                            }) { Text(stringResource(R.string.play_on, state.outputLabel())) }
                        }
                        if (state.canTransferToCast && !choosingForPlay) {
                            FilledTonalButton(enabled = !outputBusy, onClick = {
                                dismiss()
                                model.run { actions.withCastConsent(state) { player.transferToCast() } }
                            }) { Text(stringResource(R.string.continue_on_speaker)) }
                        }
                        if (state.route != RouteKind.LOCAL || choosingForPlay) {
                            FilledTonalButton(
                                enabled = !outputBusy && state.route != RouteKind.CONNECTING,
                                onClick = {
                                    dismiss()
                                    model.run {
                                        if (player.snapshot().route != RouteKind.LOCAL) player.selectPhone()
                                        val checked = player.snapshot()
                                        if (checked.route != RouteKind.LOCAL) throw ConductorException(Issue.ROUTE_CHANGED)
                                        when {
                                            dialog.selection != null -> actions.playOrConfirm(dialog.selection, checked)
                                            dialog.draft != null && checked.queue.map(QueueEntry::track) == dialog.draft.tracks &&
                                                checked.current == null -> actions.toggleOn(checked)
                                            dialog.draft != null -> actions.playOrConfirm(dialog.draft, checked)
                                        }
                                    }
                                },
                            ) { Text(stringResource(R.string.this_phone)) }
                            if (state.route == RouteKind.CAST) {
                                Text(
                                    stringResource(R.string.this_phone_detaches_cast),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (state.route == RouteKind.CAST && !choosingForPlay) {
                            if (state.current != null && state.queueComplete && state.queueEditable) {
                                TextButton(enabled = !outputBusy, onClick = {
                                    dismiss()
                                    model.run { player.selectPhone(transfer = true) }
                                }) { Text(stringResource(R.string.continue_on_phone)) }
                            }
                            TextButton(enabled = !outputBusy, onClick = {
                                dismiss()
                                model.run { player.disconnectCast(stop = false) }
                            }) { Text(stringResource(R.string.detach)) }
                            TextButton(enabled = !outputBusy, onClick = {
                                model.dialog = DialogState.Confirm(R.string.stop_cast, stopMessage, R.string.stop_cast) {
                                    if (!state.sameOutput(player.snapshot())) {
                                        throw ConductorException(Issue.ROUTE_CHANGED)
                                    }
                                    player.disconnectCast(stop = true)
                                }
                            }) { Text(stringResource(R.string.stop_cast)) }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = ::dismiss) { Text(stringResource(R.string.done)) } },
            )
        }
        null -> Unit
    }
}
