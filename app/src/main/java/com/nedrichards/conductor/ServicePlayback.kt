// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor

import com.nedrichards.conductor.domain.ConductorException
import com.nedrichards.conductor.domain.Issue
import com.nedrichards.conductor.domain.PlaybackController
import com.nedrichards.conductor.domain.PlaybackState
import com.nedrichards.conductor.domain.RepeatMode
import com.nedrichards.conductor.domain.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withTimeoutOrNull

/** Keeps the UI bound to the service instance without retaining either of its players. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ServicePlayback(scope: CoroutineScope) : PlaybackController {
    private val engine = MutableStateFlow<PlaybackController?>(null)

    override val state = engine.flatMapLatest { it?.state ?: flowOf(PlaybackState()) }
        .stateIn(scope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), PlaybackState())

    override fun snapshot(): PlaybackState = engine.value?.snapshot() ?: PlaybackState()

    fun attach(controller: PlaybackController) {
        engine.value = controller
    }

    fun detach(controller: PlaybackController) {
        engine.compareAndSet(controller, null)
    }

    private suspend fun controller(): PlaybackController =
        withTimeoutOrNull(2_000) { engine.filterNotNull().first() } ?: throw ConductorException(Issue.UNSUPPORTED)

    override suspend fun selectPhone(transfer: Boolean) = controller().selectPhone(transfer)
    override suspend fun transferToCast() = controller().transferToCast()
    override suspend fun disconnectCast(stop: Boolean) = controller().disconnectCast(stop)
    override suspend fun play(
        tracks: List<Track>,
        startIndex: Int,
        shuffle: Boolean,
        replaceConfirmed: Boolean,
        expectedRouteEpoch: Long?,
    ) = controller().play(tracks, startIndex, shuffle, replaceConfirmed, expectedRouteEpoch)

    override suspend fun enqueue(tracks: List<Track>, next: Boolean, expectedRouteEpoch: Long?) =
        controller().enqueue(tracks, next, expectedRouteEpoch)

    override suspend fun togglePlay(expectedRouteEpoch: Long?) = controller().togglePlay(expectedRouteEpoch)
    override suspend fun previous() = controller().previous()
    override suspend fun next() = controller().next()
    override suspend fun seek(positionMs: Long) = controller().seek(positionMs)
    override suspend fun jump(entryId: String) = controller().jump(entryId)
    override suspend fun move(entryId: String, toIndex: Int) = controller().move(entryId, toIndex)
    override suspend fun remove(entryId: String) = controller().remove(entryId)
    override suspend fun clearUpcoming() = controller().clearUpcoming()
    override suspend fun setRepeat(mode: RepeatMode) = controller().setRepeat(mode)
    override suspend fun setShuffle(enabled: Boolean) = controller().setShuffle(enabled)
    override suspend fun setVolume(volume: Float) = controller().setVolume(volume)
    override suspend fun setMuted(muted: Boolean) = controller().setMuted(muted)
    override suspend fun resumeQueue() = controller().resumeQueue()
}
