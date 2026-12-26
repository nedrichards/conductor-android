// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import com.nedrichards.conductor.domain.ConductorException
import com.nedrichards.conductor.domain.Issue
import com.nedrichards.conductor.domain.QueueEntry
import com.nedrichards.conductor.domain.PlaybackState
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// A receiver can change while an earlier command waits for acknowledgement.
// Capture the target before waiting and validate it inside the critical section.
internal suspend fun <T> Mutex.onPlaybackTarget(
    snapshot: () -> PlaybackState,
    requireSameTrack: Boolean,
    requireSameQueue: Boolean = false,
    action: suspend () -> T,
): T {
    val requested = snapshot()
    return withLock {
        val active = snapshot()
        if (active.routeEpoch != requested.routeEpoch) throw ConductorException(Issue.ROUTE_CHANGED)
        if (requireSameQueue && requested.queue !== active.queue &&
            (requested.queue.size != active.queue.size || requested.queue.indices.any { index ->
                val before = requested.queue[index]
                val after = active.queue[index]
                before.id != after.id || before.receiverId != after.receiverId
            })
        ) throw ConductorException(Issue.QUEUE_CHANGED)
        if (requireSameTrack && (requested.current?.id != active.current?.id ||
                requested.current?.receiverId != active.current?.receiverId)
        ) throw ConductorException(Issue.QUEUE_CHANGED)
        action()
    }
}

// The supported transport limit is 64 KiB. Leave room for SDK framing and queue fields.
internal const val CAST_MESSAGE_BUDGET = 48 * 1024
private const val MAX_BATCH_COUNT = 40

internal fun <T> castBatches(items: List<T>, bytes: (T) -> Int): List<List<T>> = buildList {
    var batch = mutableListOf<T>()
    var size = 0
    for (item in items) {
        val count = bytes(item)
        if (count > CAST_MESSAGE_BUDGET) throw ConductorException(Issue.QUEUE_LIMIT)
        if (batch.size == MAX_BATCH_COUNT || size + count > CAST_MESSAGE_BUDGET) {
            add(batch)
            batch = mutableListOf()
            size = 0
        }
        batch.add(item)
        size += count
    }
    if (batch.isNotEmpty()) add(batch)
}

// Conservative JSON string bound, including quotes, JSON escapes and UTF-8. Non-ASCII characters
// are counted as escaped UTF-16 code units even when the sender emits smaller UTF-8 sequences.
internal fun encodedStringBound(value: String): Int = 2 + value.sumOf { character ->
    when {
        character.code < 0x20 || character.code > 0x7e -> 6
        character in "\\\"/" -> 2
        else -> 1
    }
}

internal fun <T> List<T>.moved(from: Int, to: Int): List<T> = toMutableList().apply {
    add(to, removeAt(from))
}

internal fun shuffledSelection(entries: List<QueueEntry>, startIndex: Int, shuffle: Boolean): Pair<List<QueueEntry>, Int> {
    if (!shuffle) return entries to startIndex
    return entries.shuffled() to 0
}

internal fun insertionIds(
    old: List<Int>,
    observed: List<Int>,
    before: Int?,
    count: Int,
): List<Int>? {
    if (observed.size != old.size + count) return null
    val start = before?.let(old::indexOf) ?: old.size
    if (start < 0) return null
    val inserted = observed.subList(start, start + count)
    return inserted.takeIf {
        old == observed.take(start) + observed.drop(start + count) &&
            inserted.distinct().size == count && inserted.none(old.toHashSet()::contains)
    }
}


// SDK updates may arrive much faster than the receiver can answer a metadata request.
internal class MetadataRetries {
    private data class Attempt(val count: Int, val nextMs: Long)
    private val attempts = mutableMapOf<Int, Attempt>()
    fun available(id: Int) = (attempts[id]?.count ?: 0) < 4
    fun request(id: Int, now: Long): Boolean {
        val previous = attempts[id]
        if (!available(id) || now < (previous?.nextMs ?: 0)) return false
        val count = previous?.count ?: 0
        attempts[id] = Attempt(count + 1, now + (1_000L shl count))
        return true
    }
    fun received(id: Int) { attempts.remove(id) }
    fun retain(ids: Set<Int>) { attempts.keys.retainAll(ids) }
    fun clear() = attempts.clear()
}

/** The SDK may already have a newer queue than the last published snapshot. */
internal fun PlaybackState.requireReceiverOrder(ids: List<Int>, currentId: Int? = current?.receiverId) {
    if (currentId != current?.receiverId || ids.size != queue.size ||
        ids.indices.any { ids[it] != queue[it].receiverId }
    ) throw ConductorException(Issue.QUEUE_CHANGED)
}
