// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import com.nedrichards.conductor.domain.*
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PlaybackPresentationTest {
    @Test fun visibilityChangesCadenceAndPausingStopsTicks() = runTest {
        var reads = 0
        val view = PlaybackPresentation(backgroundScope, true, { (++reads).toLong() }, { false }, {}, {})
        val playing = PlaybackState(route = RouteKind.LOCAL, status = PlayStatus.PLAYING)
        view.publish(playing)
        advanceTimeBy(15_000)
        assertEquals(0, reads)
        runCurrent()
        assertEquals(1, reads)
        val ui = backgroundScope.launch { view.state.collect {} }
        runCurrent()
        assertEquals(2, reads)
        advanceTimeBy(501)
        assertEquals(3, reads)
        assertSame(playing.queue, view.state.value.queue)
        ui.cancel()
        advanceTimeBy(1000)
        assertEquals(3, reads)
        view.publish(playing.copy(status = PlayStatus.PAUSED))
        advanceTimeBy(30_001)
        assertEquals(3, reads)
    }

    @Test fun backgroundMetadataFetchStartsPromptlyAndStopsOnDisconnect() = runTest {
        var missing = false
        var refreshes = 0
        val view = PlaybackPresentation(backgroundScope, true, { 0L }, { missing }, { refreshes++ }, {})
        val playing = PlaybackState(route = RouteKind.CAST, status = PlayStatus.PLAYING)
        view.publish(playing)
        advanceTimeBy(1000)
        missing = true
        view.publish(playing)
        advanceTimeBy(501)
        assertEquals(1, refreshes)
        view.publish(PlaybackState())
        advanceTimeBy(30_000)
        assertEquals(1, refreshes)
    }
}
