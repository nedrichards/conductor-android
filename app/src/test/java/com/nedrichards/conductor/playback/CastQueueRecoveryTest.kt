// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import org.junit.Assert.*
import org.junit.Test

class CastQueueRecoveryTest {
    @Test fun recoverySkipsAcknowledgedAndUncertainBatches() {
        val batches = listOf("accepted", "unknown", "pending", "last")
        assertEquals(listOf("pending", "last"), unsentSuffix(batches, 1, null))
        assertNull(unsentSuffix(batches, 3, null))
    }

    @Test fun finalBatchCanStillLeaveAutoplayPending() {
        assertEquals(emptyList<Int>(), unsentSuffix(listOf(10, 11), 1, 42))
    }
}
