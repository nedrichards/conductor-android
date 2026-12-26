// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import com.google.android.gms.cast.MediaStatus
import com.nedrichards.conductor.domain.Account
import com.nedrichards.conductor.domain.PlayStatus
import com.nedrichards.conductor.domain.PlaybackState
import com.nedrichards.conductor.domain.QueueEntry
import com.nedrichards.conductor.domain.RepeatMode
import com.nedrichards.conductor.domain.RouteKind
import com.nedrichards.conductor.domain.Track

/** Receiver IDs can be reused across sessions, including a reconnect to the same speaker. */
internal class ObservationKey(
    private val peer: Any,
    private val accountScope: String?,
    private val ids: List<Int>,
    private val revision: Long,
) {
    fun matches(source: Any, scope: String?, order: List<Int>, metadataRevision: Long) =
        peer === source && accountScope == scope && revision == metadataRevision && ids == order
}

internal class CastQueueView(private val castQueue: CastQueueController) {
    private class CastItemsCache(val key: ObservationKey, val items: List<ObservedCastItem>)

    private var castCache: CastItemsCache? = null

    fun invalidate() {
        castCache = null
    }

    private fun castItems(peer: CastPeer, ids: List<Int>, observedAccount: Account?, scope: String?): List<ObservedCastItem> {
        val cached = castCache
        if (cached != null && cached.key.matches(peer, scope, ids, peer.metadataRevision)
        ) return cached.items
        val occurrences = mutableSetOf<String>()
        val items = ids.take(MAX_CAST_QUEUE).map { id ->
            val media = peer.mediaById[id]?.observe(id, observedAccount, scope)
            when {
                media == null -> ObservedCastItem(QueueEntry("cast-$id", Track("", ""), id), false, null)
                occurrences.add(media.entry.id) -> media
                else -> ObservedCastItem(media.entry.copy(id = "${media.entry.id}:$id"), false, null)
            }
        }
        castCache = CastItemsCache(ObservationKey(peer, scope, ids, peer.metadataRevision), items)
        return items
    }

    fun snapshot(
        peer: CastPeer,
        observedAccount: Account?,
        observedScope: String?,
        routeName: String?,
        draft: List<QueueEntry>,
        hasLocalMedia: Boolean,
        seekAvailable: Boolean,
    ): PlaybackState {
        val ids = peer.ids
        val items = castItems(peer, ids, observedAccount, observedScope)
        val currentId = peer.currentId
        val current = items.firstOrNull { it.entry.receiverId == currentId }
            ?: currentId?.let { id -> peer.mediaById[id]?.observe(id, observedAccount, observedScope) }
        val active = peer.client.hasMediaSession()
        val complete = ids.size == items.size && ids.all(peer.mediaById::containsKey) &&
            (!active || (currentId != null && currentId in ids))
        val index = currentId?.let(ids::indexOf) ?: -1
        val duration = peer.client.streamDuration.takeIf { it > 0 } ?: current?.entry?.track?.durationMs ?: 0
        val repeat = peer.client.mediaStatus?.queueRepeatMode
        val repeatsAll = repeat == MediaStatus.REPEAT_MODE_REPEAT_ALL ||
            repeat == MediaStatus.REPEAT_MODE_REPEAT_ALL_AND_SHUFFLE
        val volume = runCatching { peer.session.volume.toFloat() }.getOrNull()
            ?.takeIf(Float::isFinite)?.coerceIn(0f, 1f)
        return PlaybackState(
            route = RouteKind.CAST, routeName = routeName,
            queue = if (ids.isEmpty() && !active) draft else items.map(ObservedCastItem::entry),
            totalQueueSize = ids.size.takeIf { active || ids.isNotEmpty() },
            queueComplete = complete,
            queueEditable = complete && items.all(ObservedCastItem::owned),
            current = current?.entry,
            status = when {
                peer.client.isPlaying -> PlayStatus.PLAYING
                peer.client.isBuffering -> PlayStatus.BUFFERING
                peer.client.isPaused -> PlayStatus.PAUSED
                peer.client.idleReason == MediaStatus.IDLE_REASON_FINISHED -> PlayStatus.ENDED
                else -> PlayStatus.IDLE
            },
            positionMs = peer.client.approximateStreamPosition.coerceAtLeast(0),
            durationMs = duration,
            repeat = when (repeat) {
                MediaStatus.REPEAT_MODE_REPEAT_ALL, MediaStatus.REPEAT_MODE_REPEAT_ALL_AND_SHUFFLE -> RepeatMode.ALL
                MediaStatus.REPEAT_MODE_REPEAT_SINGLE -> RepeatMode.ONE
                else -> RepeatMode.OFF
            },
            shuffle = castQueue.shuffled || repeat == MediaStatus.REPEAT_MODE_REPEAT_ALL_AND_SHUFFLE,
            canPlay = current != null || (ids.isEmpty() && !active && draft.isNotEmpty()),
            canTransferToCast = complete && !active && ids.isEmpty() && hasLocalMedia,
            canSeek = current != null && duration > 0 && seekAvailable,
            canPrevious = index > 0 || (index == 0 && ids.size > 1 && repeatsAll),
            canNext = index >= 0 && (index < ids.lastIndex || (ids.size > 1 && repeatsAll)),
            volume = volume,
            muted = volume?.let { runCatching { peer.session.isMute }.getOrNull() },
            canResumeQueue = castQueue.canResume(peer),
        )
    }
}
