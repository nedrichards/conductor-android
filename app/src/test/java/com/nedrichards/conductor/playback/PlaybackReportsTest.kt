// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import com.nedrichards.conductor.domain.PlayStatus
import com.nedrichards.conductor.domain.PlaybackReport
import com.nedrichards.conductor.domain.QueueEntry
import com.nedrichards.conductor.domain.ReportKind
import com.nedrichards.conductor.domain.StreamRoute
import com.nedrichards.conductor.domain.Track
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackReportsTest {
    @Test
    fun reconnectAndProgressDoNotInventNewStart() {
        var elapsed = 0L
        val sent = mutableListOf<PlaybackReport>()
        val reporter = PlaybackReports({ elapsed }, sent::add)
        val entry = QueueEntry("occurrence", Track("track", "Variation"))
        val media = ReportMedia("source", "play-session", false)
        reporter.update(entry, StreamRoute.CAST, PlayStatus.PAUSED, 1000, media)
        assertEquals(emptyList<PlaybackReport>(), sent)
        reporter.update(entry, StreamRoute.CAST, PlayStatus.PLAYING, 1000, media)
        reporter.update(null, null, PlayStatus.IDLE, 0, null, castReconnecting = true)
        elapsed = 16_000
        reporter.update(entry, StreamRoute.CAST, PlayStatus.PLAYING, 5000, media)
        assertEquals(listOf(ReportKind.START, ReportKind.PROGRESS), sent.map(PlaybackReport::kind))
        assertEquals(listOf(1000L, 5000L), sent.map(PlaybackReport::positionMs))
        assertEquals(listOf("play-session", "play-session"), sent.map(PlaybackReport::playSessionId))
    }

    @Test
    fun sameTrackOccurrenceHasIndependentReportingAndHonoursPauseAndSeek() {
        val sent = mutableListOf<PlaybackReport>()
        val reporter = PlaybackReports({ 0 }, sent::add)
        val track = Track("track", "Variation")
        val first = QueueEntry("first", track)
        val second = QueueEntry("second", track)
        reporter.update(first, StreamRoute.LOCAL, PlayStatus.PLAYING, 100, null)
        reporter.update(first, StreamRoute.LOCAL, PlayStatus.PAUSED, 500, null)
        reporter.seek(700)
        reporter.update(second, StreamRoute.LOCAL, PlayStatus.PLAYING, 0, null)
        reporter.update(second, StreamRoute.LOCAL, PlayStatus.ENDED, 1000, null)
        assertEquals(
            listOf(ReportKind.START, ReportKind.PAUSE, ReportKind.SEEK, ReportKind.STOP, ReportKind.START, ReportKind.STOP),
            sent.map(PlaybackReport::kind),
        )
        assertEquals(listOf(100L, 500L, 700L, 700L, 0L, 1000L), sent.map(PlaybackReport::positionMs))
        assertEquals(true, sent[1].paused)
    }
}
