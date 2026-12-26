// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import org.junit.Assert.*
import org.junit.Test

class ObservationKeyTest {
    @Test fun reconnectWithIdenticalIdsStillRequiresFreshMetadata() {
        data class Connection(val speaker: String)
        val first = Connection("Kitchen")
        val key = ObservationKey(first, "user", listOf(1, 2), 7)
        assertTrue(key.matches(first, "user", listOf(1, 2), 7))
        assertFalse(key.matches(first.copy(), "user", listOf(1, 2), 7))
        assertFalse(key.matches(first, "other", listOf(1, 2), 7))
        assertFalse(key.matches(first, "user", listOf(2, 1), 7))
        assertFalse(key.matches(first, "user", listOf(1, 2), 8))
    }
}
