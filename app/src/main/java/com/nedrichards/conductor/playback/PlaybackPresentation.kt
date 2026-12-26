// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import com.nedrichards.conductor.domain.PlayStatus
import com.nedrichards.conductor.domain.PlaybackState
import com.nedrichards.conductor.domain.QueueOperation
import com.nedrichards.conductor.domain.RouteKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Main-thread state publication. Progress ticks reuse the last observed queue. */
internal class PlaybackPresentation(
    private val scope: CoroutineScope,
    castAvailable: Boolean,
    private val position: (RouteKind) -> Long?,
    private val fetching: () -> Boolean,
    private val refresh: () -> Unit,
    private val observe: (PlaybackState) -> Unit,
) {
    private val mutableState = MutableStateFlow(PlaybackState(castAvailable = castAvailable))
    val state = mutableState.asStateFlow()
    private var ticker: Job? = null
    private var fetchingItems = false

    fun showOperation(value: QueueOperation) {
        mutableState.value = state.value.copy(operation = value)
    }

    fun publish(snapshot: PlaybackState) {
        mutableState.value = snapshot
        observe(snapshot)
        val active = snapshot.status == PlayStatus.PLAYING || snapshot.status == PlayStatus.BUFFERING
        val playing = active && (snapshot.route == RouteKind.LOCAL || snapshot.route == RouteKind.CAST)
        val loading = snapshot.route == RouteKind.CAST && fetching()
        if (!playing && !loading) {
            ticker?.cancel()
            ticker = null
            return
        }
        if (ticker?.isActive == true && loading == fetchingItems) return
        // Metadata arriving while backgrounded must not wait for the next 15-second heartbeat.
        ticker?.cancel()
        fetchingItems = loading
        ticker = scope.launch {
            mutableState.subscriptionCount.map { it > 0 }.distinctUntilChanged().collectLatest { visible ->
                if (visible) updatePosition()
                while (true) {
                    delay(if (visible || loading) 500L else 15_000L)
                    if (loading && fetching()) refresh() else updatePosition()
                }
            }
        }
    }

    private fun updatePosition() {
        val snapshot = state.value
        val elapsed = position(snapshot.route) ?: return
        val updated = snapshot.copy(positionMs = elapsed.coerceAtLeast(0))
        mutableState.value = updated
        observe(updated)
    }
}
