// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import com.nedrichards.conductor.domain.PlayStatus
import com.nedrichards.conductor.domain.PlaybackReport
import com.nedrichards.conductor.domain.QueueEntry
import com.nedrichards.conductor.domain.ReportKind
import com.nedrichards.conductor.domain.StreamRoute

internal class PlaybackReports(
    private val elapsedMs: () -> Long,
    private val emit: (PlaybackReport) -> Unit,
) {
    private data class Observation(
        val entry: QueueEntry,
        val route: StreamRoute,
        val position: Long,
        val paused: Boolean,
        val media: ReportMedia?,
    )

    private var previous: Observation? = null
    private var lastProgressMs = 0L

    fun update(
        entry: QueueEntry?,
        route: StreamRoute?,
        status: PlayStatus,
        position: Long,
        media: ReportMedia?,
        castReconnecting: Boolean = false,
    ) {
        val before = previous
        if (castReconnecting && before?.route == StreamRoute.CAST) return
        val sameEntry = entry?.id == before?.entry?.id && route == before?.route
        val current = if (
            entry != null && route != null && (status == PlayStatus.PLAYING ||
                (sameEntry && status in listOf(PlayStatus.PAUSED, PlayStatus.BUFFERING)))
        ) {
            val paused = status == PlayStatus.PAUSED || (status == PlayStatus.BUFFERING && before?.paused == true)
            Observation(entry, route, position, paused, media)
        } else {
            null
        }
        val now = elapsedMs()
        if (before?.entry?.id != current?.entry?.id || before?.route != current?.route || before?.media != current?.media) {
            before?.let {
                val finalPosition = if (sameEntry && status == PlayStatus.ENDED) position else it.position
                it.copy(position = finalPosition).send(ReportKind.STOP)
            }
            current?.send(ReportKind.START)
            lastProgressMs = now
        } else if (current != null && before != null) {
            if (current.paused != before.paused) {
                current.send(ReportKind.PAUSE)
                lastProgressMs = now
            } else if (now - lastProgressMs >= 15_000) {
                current.send(ReportKind.PROGRESS)
                lastProgressMs = now
            }
        }
        previous = current
    }

    fun seek(position: Long) {
        val current = previous?.copy(position = position) ?: return
        previous = current
        current.send(ReportKind.SEEK)
    }

    fun clear() {
        previous = null
    }

    private fun Observation.send(kind: ReportKind) = emit(
        PlaybackReport(kind, entry.track.id, position, paused, route, media?.sourceId, media?.sessionId, media?.transcoded == true),
    )
}
