// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import com.google.android.gms.cast.MediaError
import com.google.android.gms.cast.MediaQueueItem
import com.google.android.gms.cast.MediaStatus
import com.nedrichards.conductor.domain.Account
import com.nedrichards.conductor.domain.ConductorException
import com.nedrichards.conductor.domain.Issue
import com.nedrichards.conductor.domain.PlaybackFormat
import com.nedrichards.conductor.domain.PlaybackState
import com.nedrichards.conductor.domain.QueueEntry
import com.nedrichards.conductor.domain.QueueOperation
import com.nedrichards.conductor.domain.RepeatMode
import com.nedrichards.conductor.domain.SettingsRepository
import com.nedrichards.conductor.domain.StreamResolver
import com.nedrichards.conductor.domain.StreamRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun <T> unsentSuffix(batches: List<T>, uncertainIndex: Int, autoplayId: Int?): List<T>? =
    batches.drop(uncertainIndex + 1).takeIf { it.isNotEmpty() || autoplayId != null }

/** Serialized by PlaybackEngine. Receiver observations confirm each write before the next one. */
internal class CastQueueController(
    private val resolver: StreamResolver,
    private val settings: SettingsRepository,
    private val reportingOwner: String?,
    private val requireAccount: () -> Account,
    private val revision: () -> Long,
    private val requireRoute: (Long) -> Unit,
    private val showOperation: (QueueOperation) -> Unit,
    private val clearDraft: () -> Unit,
) {
    private val routeRevision get() = revision()
    private var castFallback: CastFallback? = null
    private var castShuffleOrder: List<Int>? = null
    private var resume: Remaining? = null

    val shuffled get() = castShuffleOrder != null

    fun canResume(peer: CastPeer) = resume?.let { it.peer === peer && it.confirmed() } == true

    fun reset() {
        resume = null
        castFallback = null
        castShuffleOrder = null
    }

    private class Insertion(val media: List<CastMedia>, val before: Int?)

    private class Remaining(
        val peer: CastPeer,
        val previousIds: List<Int>,
        val uncertain: Insertion,
        val remaining: List<Insertion>,
        val autoplayId: Int?,
    ) {
        fun confirmed(): Boolean = peer.active && (autoplayId == null || peer.currentId == autoplayId) &&
            peer.confirmsInsertion(previousIds, uncertain.before, uncertain.media)
    }

    private class CastFallback(
        val peer: CastPeer,
        val entry: QueueEntry,
        val shouldPlay: Boolean,
        val repeat: RepeatMode,
    )

    suspend fun enqueue(activePeer: CastPeer, entries: List<QueueEntry>, next: Boolean) {
        val ids = activePeer.ids
        val revision = routeRevision
        if (ids.size + entries.size > MAX_CAST_QUEUE) throw ConductorException(Issue.QUEUE_LIMIT)
        val batches = prepare(entries)
        requireRoute(revision)
        if (activePeer.ids != ids) throw ConductorException(Issue.QUEUE_CHANGED)
        val index = activePeer.currentId?.let(ids::indexOf) ?: -1
        val before = if (next && index >= 0) ids.getOrNull(index + 1) else null
        submitBatches(activePeer, batches.map { Insertion(it, before) })
        castShuffleOrder = null
    }

    suspend fun move(activePeer: CastPeer, snapshot: PlaybackState, moving: Int, from: Int, toIndex: Int) {
        val ids = activePeer.ids
        snapshot.requireReceiverOrder(ids)
        val newOrder = ids.moved(from, toIndex)
        val anchor = newOrder.getOrNull(toIndex + 1) ?: MediaQueueItem.INVALID_ITEM_ID
        activePeer.command { queueReorderItems(intArrayOf(moving), anchor, null) }
        activePeer.waitForOrder(newOrder)
        castShuffleOrder = null
    }

    suspend fun remove(activePeer: CastPeer, id: Int) {
        val expected = activePeer.ids - id
        activePeer.command { queueRemoveItem(id, null) }
        activePeer.waitForOrder(expected)
        castShuffleOrder = null
    }

    suspend fun clearUpcoming(activePeer: CastPeer, snapshot: PlaybackState, currentIndex: Int) {
        val ids = activePeer.ids
        snapshot.requireReceiverOrder(ids, activePeer.currentId)
        val expected = ids.take(currentIndex + 1)
        val remove = ids.drop(currentIndex + 1).toIntArray()
        if (remove.isNotEmpty()) {
            activePeer.command { queueRemoveItems(remove, null) }
            activePeer.waitForOrder(expected)
        }
        castShuffleOrder = null
    }

    suspend fun setShuffle(activePeer: CastPeer, enabled: Boolean) {
        val receiverRepeat = activePeer.client.mediaStatus?.queueRepeatMode
        val receiverShuffle = receiverRepeat == MediaStatus.REPEAT_MODE_REPEAT_ALL_AND_SHUFFLE
        if (!enabled && receiverShuffle) {
            activePeer.command { queueSetRepeatMode(MediaStatus.REPEAT_MODE_REPEAT_ALL, null) }
        }
        val ids = activePeer.ids
        val start = (activePeer.currentId?.let(ids::indexOf) ?: -1) + 1
        if (start == 0 || enabled == shuffled) return
        val upcoming = ids.drop(start)
        val original = castShuffleOrder.orEmpty()
        val revised = if (enabled) upcoming.shuffled() else {
            original.filter(upcoming.toHashSet()::contains) + upcoming.filterNot(original.toHashSet()::contains)
        }
        if (revised.isNotEmpty()) {
            activePeer.command { queueReorderItems(revised.toIntArray(), MediaQueueItem.INVALID_ITEM_ID, null) }
            activePeer.waitForOrder(ids.take(start) + revised)
        }
        castShuffleOrder = if (enabled) upcoming else null
    }

    suspend fun resumeQueue(activePeer: CastPeer) {
        showOperation(QueueOperation.RECONCILING)
        val plan = resume ?: throw ConductorException(Issue.QUEUE_CHANGED)
        if (activePeer !== plan.peer || !plan.confirmed()) throw ConductorException(Issue.QUEUE_CHANGED)
        submitBatches(activePeer, plan.remaining, plan.autoplayId)
    }

    suspend fun prepare(entries: List<QueueEntry>): List<List<CastMedia>> {
        showOperation(QueueOperation.PREPARING)
        if (entries.size > MAX_CAST_QUEUE) throw ConductorException(Issue.QUEUE_LIMIT)
        val scope = requireAccount().castScope()
        val format = settings.preferences.value.format
        return withContext(Dispatchers.Default) {
            val media = entries.map {
                castMedia(it, resolver.resolve(it.track, StreamRoute.CAST, format), scope, reportingOwner)
            }
            castBatches(media, CastMedia::encodedBytes)
        }
    }

    suspend fun start(
        activePeer: CastPeer,
        batches: List<List<CastMedia>>,
        selected: QueueEntry,
        position: Long,
        shouldPlay: Boolean,
        repeat: RepeatMode,
    ) {
        val batchIndex = batches.indexOfFirst { batch -> batch.any { it.occurrence == selected.id } }
        val first = batches[batchIndex]
        val before = batches.take(batchIndex)
        val after = batches.drop(batchIndex + 1)
        resume = null
        castShuffleOrder = null
        castFallback = if (batches.size == 1 && first.size == 1 && !first.single().transcoded &&
            settings.preferences.value.format == PlaybackFormat.AUTO
        ) {
            CastFallback(activePeer, selected, shouldPlay, repeat)
        } else {
            null
        }
        val revision = routeRevision
        showOperation(QueueOperation.WAITING)
        activePeer.load(first, first.indexOfFirst { it.occurrence == selected.id }, position, repeat, false)
        requireRoute(revision)
        clearDraft()
        val firstId = activePeer.ids.firstOrNull() ?: throw ConductorException(Issue.QUEUE_CHANGED)
        val expectedCurrent = activePeer.currentId ?: throw ConductorException(Issue.QUEUE_CHANGED)
        val insertions = before.map { Insertion(it, firstId) } + after.map { Insertion(it, before = null) }
        submitBatches(activePeer, insertions, expectedCurrent.takeIf { shouldPlay })
    }

    private suspend fun submitBatches(
        activePeer: CastPeer,
        insertions: List<Insertion>,
        autoplayId: Int? = null,
    ) {
        val revision = routeRevision
        resume = null
        if (insertions.isNotEmpty()) showOperation(QueueOperation.ADDING)
        insertions.forEachIndexed { index, insertion ->
            requireRoute(revision)
            val prior = activePeer.ids
            try {
                activePeer.insert(insertion.media, insertion.before)
            } catch (failure: ConductorException) {
                // Keep the unsent suffix only. A timed-out or rejected command is never repeated.
                // Resume becomes available if the receiver later confirms where the batch landed.
                val tail = unsentSuffix(insertions, index, autoplayId)
                if (activePeer.active && revision == routeRevision && tail != null) {
                    resume = Remaining(activePeer, prior, insertion, tail, autoplayId)
                }
                throw failure
            }
        }
        requireRoute(revision)
        if (autoplayId != null) {
            if (activePeer.currentId != autoplayId) throw ConductorException(Issue.QUEUE_CHANGED)
            showOperation(QueueOperation.WAITING)
            activePeer.command { play() }
        }
    }

    fun claimRetry(): (suspend () -> Unit)? {
        val candidate = castFallback ?: return null
        val activePeer = candidate.peer
        val code = activePeer.mediaErrorCode
        if (code != MediaError.DetailedErrorCode.MEDIA_DECODE && code != MediaError.DetailedErrorCode.MEDIA_SRC_NOT_SUPPORTED) return null
        val revision = routeRevision
        val currentId = activePeer.currentId ?: return null
        val confirmed = listOf(currentId)
        if (activePeer.ids != confirmed || activePeer.mediaById[currentId]?.contentId != candidate.entry.id) return null
        castFallback = null
        return retry@{
            requireRoute(revision)
            if (activePeer.ids != confirmed || activePeer.currentId != currentId || activePeer.client.isPlaying) return@retry
            val format = resolver.resolve(candidate.entry.track, StreamRoute.CAST, PlaybackFormat.MP3)
            requireRoute(revision)
            if (activePeer.ids != confirmed || activePeer.currentId != currentId || activePeer.client.isPlaying) return@retry
            val fallback = castMedia(candidate.entry, format, requireAccount().castScope(), reportingOwner)
            if (fallback.encodedBytes > CAST_MESSAGE_BUDGET) throw ConductorException(Issue.QUEUE_LIMIT)
            val position = activePeer.client.approximateStreamPosition.coerceAtLeast(0)
            activePeer.load(listOf(fallback), 0, position, candidate.repeat, candidate.shouldPlay)
            clearDraft()
        }
    }
}
