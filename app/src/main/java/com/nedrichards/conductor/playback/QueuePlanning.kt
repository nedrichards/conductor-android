// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import com.nedrichards.conductor.domain.ConductorException
import com.nedrichards.conductor.domain.Issue
import com.nedrichards.conductor.domain.QueueEntry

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
