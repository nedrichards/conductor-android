// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import com.nedrichards.conductor.domain.*
import org.junit.Assert.*
import org.junit.Test

class DraftQueueTest {
    @Test fun nextPreservesBatchOrderAndEditsOnlyOneOccurrence() {
        val queue = DraftQueue()
        val track = Track("track", "Song")
        val entries = listOf("a", "b", "c").map { QueueEntry(it, track) }
        queue.enqueue(entries.takeLast(1), next = false)
        queue.enqueue(entries.take(2), next = true)
        val snapshot = queue.entries
        queue.move(2, 0)
        queue.remove("a")
        assertEquals(entries, snapshot)
        assertEquals(listOf("c", "b"), queue.entries.map { it.id })
        queue.clear()
        assertTrue(queue.entries.isEmpty())
    }
}
