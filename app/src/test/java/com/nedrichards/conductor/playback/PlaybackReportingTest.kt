// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import com.nedrichards.conductor.domain.*
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.test.runTest

class PlaybackReportingTest {
    @Test fun dropsQueuedReportsOnAccountChangeAndSurvivesDeliveryFailure() = runTest {
        val sent = mutableListOf<String>()
        val reporting = PlaybackReporting(this, PlaybackReporter {
            sent += it.trackId
            if (sent.size == 1) error("offline")
        }, "owner") { 0L }
        fun play(id: String) {
            val entry = QueueEntry(id, Track(id, "Song"))
            reporting.observe(PlaybackState(route = RouteKind.LOCAL, current = entry,
                status = PlayStatus.PLAYING), "server", null, null)
        }
        play("previous")
        reporting.clear()
        play("first")
        play("second")
        reporting.close()
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("first", "first", "second"), sent)
    }
}
