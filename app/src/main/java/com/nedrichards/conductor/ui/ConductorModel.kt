// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.

package com.nedrichards.conductor.ui

import android.os.SystemClock
import android.util.Log

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nedrichards.conductor.BuildConfig
import com.nedrichards.conductor.R
import com.nedrichards.conductor.domain.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class SelectionAction { PLAY, SHUFFLE, NEXT, APPEND, PLAYLIST, MIX }

internal data class PlaySelection(
    val tracks: List<Track>,
    val startIndex: Int = 0,
    val shuffle: Boolean = false,
)

internal fun PlaybackState.sameOutput(other: PlaybackState): Boolean =
    routeEpoch == other.routeEpoch && route == other.route && routeName == other.routeName

internal sealed interface DialogState {
    data class Output(val selection: PlaySelection? = null, val draft: PlaySelection? = null) : DialogState
    data class Confirm(
        @StringRes val title: Int,
        val message: String,
        @StringRes val button: Int,
        val run: suspend () -> Unit,
    ) : DialogState
    data class Name(
        @StringRes val title: Int,
        @StringRes val success: Int,
        val initial: String = "",
        val run: suspend (String) -> Unit,
    ) : DialogState
    data class AddToPlaylist(val tracks: List<Track>) : DialogState
}

internal class ConductorModel : ViewModel() {
    val pages = PageCache()
    var dialog by mutableStateOf<DialogState?>(null)
    var busy by mutableStateOf(false)
        private set
    var loadingSelection by mutableStateOf(false)
        private set
    var feedback by mutableStateOf<Int?>(null)
    var mutationIssue by mutableStateOf<Issue?>(null)
    var playlistRevision by mutableIntStateOf(0)
        private set
    var favouriteRevision by mutableIntStateOf(0)
        private set

    fun run(@StringRes success: Int? = null, selection: Boolean = false, work: suspend () -> Unit) {
        if (busy) {
            feedback = R.string.operation_busy
            return
        }
        busy = true
        loadingSelection = selection
        mutationIssue = null
        viewModelScope.launch {
            try {
                work()
                if (success != null) feedback = success
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutationIssue = failure.issue()
            } finally {
                busy = false
                loadingSelection = false
            }
        }
    }

    /** Runs independent playback transport or preference commands without blocking on catalogue work. */
    fun runControl(work: suspend () -> Unit) {
        mutationIssue = null
        viewModelScope.launch {
            try {
                work()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutationIssue = failure.issue()
            }
        }
    }

    fun recordSearch(settings: SettingsRepository, query: String) {
        viewModelScope.launch {
            try {
                settings.recordSearch(query)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutationIssue = failure.issue()
            }
        }
    }

    fun endSession() {
        pages.clear()
        dialog = null
        feedback = null
        mutationIssue = null
    }

    fun refreshCatalogue() {
        pages.clear()
        playlistChanged()
        favouriteChanged()
    }

    fun playlistChanged() { playlistRevision++ }
    fun favouriteChanged() { favouriteRevision++ }
}

internal class MusicActions(
    private val model: ConductorModel,
    private val library: LibraryRepository,
    private val playlists: PlaylistRepository,
    private val playback: PlaybackController,
    private val replaceMessage: String,
    private val accounts: AccountRepository,
    private val consent: String,
) {
    fun menu(item: MusicItem, selected: Track? = null): List<MenuAction> {
        val options = mutableListOf(
            MenuAction(R.string.play_now) { select(item, SelectionAction.PLAY, selected) },
            MenuAction(R.string.play_next) { select(item, SelectionAction.NEXT, selected) },
            MenuAction(R.string.add_to_queue) { select(item, SelectionAction.APPEND, selected) },
            MenuAction(R.string.add_to_playlist) { select(item, SelectionAction.PLAYLIST, selected) },
        )
        if (item.kind != MusicKind.TRACK) {
            options.add(1, MenuAction(R.string.shuffle_play) { select(item, SelectionAction.SHUFFLE) })
        }
        if (item.kind in setOf(MusicKind.TRACK, MusicKind.ALBUM, MusicKind.ARTIST)) {
            options += MenuAction(if (item.favourite) R.string.unfavourite else R.string.favourite) {
                model.run {
                    library.setFavourite(item, !item.favourite)
                    model.favouriteChanged()
                }
            }
        }
        if (item.kind != MusicKind.PLAYLIST) {
            options += MenuAction(R.string.instant_mix) { select(item, SelectionAction.MIX) }
        }
        return options
    }

    fun select(item: MusicItem, action: SelectionAction, selected: Track? = null, offset: Int = 0, expectedOrder: List<String>? = null) {
        val requestedOutput = playback.snapshot()
        val start = if (BuildConfig.DEBUG && action == SelectionAction.PLAY && requestedOutput.route == RouteKind.CAST) {
            SystemClock.elapsedRealtime()
        } else null
        model.run(selection = true) {
            val limit = if (requestedOutput.route == RouteKind.CAST && action != SelectionAction.PLAYLIST) {
                val occupied = if (action == SelectionAction.NEXT || action == SelectionAction.APPEND) {
                    requestedOutput.queue.size
                } else 0
                com.nedrichards.conductor.playback.MAX_CAST_QUEUE - occupied
            } else Int.MAX_VALUE
            val tracks = when {
                action == SelectionAction.MIX -> library.instantMix(item)
                item.kind == MusicKind.TRACK && selected != null -> listOf(selected)
                item.kind == MusicKind.PLAYLIST ->
                    readAll<PlaylistEntry>(limit, if (expectedOrder == null) {
                        model.pages.get(listOf("playlist-entries", item.id, model.playlistRevision))
                    } else null) { playlists.entries(item.id, it) }.also { entries ->
                        verifySelection(expectedOrder, entries.map { it.id })
                    }.map(PlaylistEntry::track)
                else -> readAll<Track>(limit, if (expectedOrder == null) {
                    model.pages.get(listOf("detail-tracks", item.id, model.favouriteRevision))
                } else null) { library.tracks(item, it) }.also { tracks ->
                    verifySelection(expectedOrder, tracks.map { it.id })
                }
            }
            start?.let {
                Log.d("ConductorTiming", "Cast selection resolved tracks=${tracks.size} elapsedMs=${SystemClock.elapsedRealtime() - it}")
            }
            if (tracks.isEmpty()) {
                model.feedback = R.string.no_collection_tracks
                return@run
            }
            when (action) {
                SelectionAction.PLAYLIST -> model.dialog = DialogState.AddToPlaylist(tracks)
                SelectionAction.NEXT, SelectionAction.APPEND -> {
                    if (!requestedOutput.sameOutput(playback.snapshot())) throw ConductorException(Issue.ROUTE_CHANGED)
                    withCastConsent(requestedOutput) {
                        val next = action == SelectionAction.NEXT
                        playback.enqueue(tracks, next = next, expectedRouteEpoch = requestedOutput.routeEpoch)
                        model.feedback = if (next) R.string.added_next else R.string.added_queue
                    }
                }
                else -> playOrConfirm(
                    PlaySelection(tracks, offset, action == SelectionAction.SHUFFLE),
                    requestedOutput,
                )
            }
        }
    }

    private fun verifySelection(expected: List<String>?, actual: List<String>) {
        if (expected != null && actual.take(expected.size) != expected) {
            model.playlistChanged()
            model.favouriteChanged()
            throw ConductorException(Issue.COLLECTION_CHANGED)
        }
    }

    suspend fun withCastConsent(state: PlaybackState, action: suspend () -> Unit) {
        val account = (accounts.state.value as? AccountState.SignedIn)?.account
            ?: throw ConductorException(Issue.EXPIRED)
        if (state.route != RouteKind.CAST || account.allowCastToken) return action()
        fun checkTarget() {
            val current = playback.snapshot()
            if (!current.sameOutput(state)) throw ConductorException(Issue.ROUTE_CHANGED)
            if (current.current?.id != state.current?.id || current.queue != state.queue) {
                throw ConductorException(Issue.QUEUE_CHANGED)
            }
        }
        model.dialog = DialogState.Confirm(R.string.cast_consent, consent, R.string.allow_cast) {
            checkTarget()
            accounts.allowCasting(account)
            checkTarget()
            action()
        }
    }

    suspend fun toggleOn(state: PlaybackState) {
        if (state.current == null && state.queue.isNotEmpty()) {
            withCastConsent(state) { playback.togglePlay(state.routeEpoch) }
        } else playback.togglePlay(state.routeEpoch)
    }

    fun toggle() {
        val state = playback.snapshot()
        if (state.route == RouteKind.NONE && state.queue.isNotEmpty()) {
            model.dialog = DialogState.Output(draft = PlaySelection(state.queue.map(QueueEntry::track)))
        } else if (state.route == RouteKind.LOCAL || state.route == RouteKind.CAST) {
            model.runControl { toggleOn(state) }
        }
    }

    suspend fun playOrConfirm(selection: PlaySelection, requestedOutput: PlaybackState) {
        val state = playback.snapshot()
        if (!requestedOutput.sameOutput(state) || state.route !in listOf(RouteKind.LOCAL, RouteKind.CAST)) {
            model.dialog = DialogState.Output(selection)
            return
        }
        withCastConsent(state) { playOn(selection, state) }
    }

    private suspend fun playOn(selection: PlaySelection, state: PlaybackState) {
        if (state.current == null && state.queue.isEmpty() && state.queueComplete && state.queueEditable) {
            playback.play(selection.tracks, selection.startIndex, selection.shuffle, expectedRouteEpoch = state.routeEpoch)
            return
        }
        val id = state.current?.id
        val receiverQueue = state.queue.map(QueueEntry::id)
        model.dialog = DialogState.Confirm(R.string.replace_queue, replaceMessage, R.string.replace) {
            val latest = playback.snapshot()
            if (!state.sameOutput(latest)) {
                throw ConductorException(Issue.ROUTE_CHANGED)
            }
            if (id != latest.current?.id || receiverQueue != latest.queue.map(QueueEntry::id)) {
                throw ConductorException(Issue.QUEUE_CHANGED)
            }
            playback.play(
                selection.tracks, selection.startIndex, selection.shuffle,
                replaceConfirmed = true, expectedRouteEpoch = state.routeEpoch,
            )
        }
    }

    private suspend fun <T> readAll(
        limit: Int,
        cached: PageCache.Snapshot<T>?,
        read: suspend (Int) -> Page<T>,
    ): List<T> {
        val list = cached?.rows.orEmpty().toMutableList()
        if (list.size > limit) throw ConductorException(Issue.QUEUE_LIMIT)
        var offset: Int? = if (cached == null) 0 else cached.next
        while (offset != null) {
            val page = read(offset)
            if ((page.total ?: 0) > limit || list.size + page.items.size > limit) {
                throw ConductorException(Issue.QUEUE_LIMIT)
            }
            list += page.items
            val previous = offset
            offset = page.nextOffset?.takeIf { it > previous }
        }
        return list
    }
}
