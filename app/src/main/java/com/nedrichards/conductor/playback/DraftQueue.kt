// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import com.nedrichards.conductor.domain.QueueEntry

/** A silent selection until an explicit play command hands it to a player. */
internal class DraftQueue {
    var entries: List<QueueEntry> = emptyList()
        private set

    fun enqueue(batch: List<QueueEntry>, next: Boolean) {
        entries = if (next) batch + entries else entries + batch
    }

    fun move(from: Int, to: Int) { entries = entries.moved(from, to) }
    fun remove(id: String) { entries = entries.filterNot { it.id == id } }
    fun clear() { entries = emptyList() }
}
