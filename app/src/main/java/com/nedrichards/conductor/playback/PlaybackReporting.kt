// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import com.nedrichards.conductor.domain.PlaybackReport
import com.nedrichards.conductor.domain.PlaybackReporter
import com.nedrichards.conductor.domain.PlaybackState
import com.nedrichards.conductor.domain.RouteKind
import com.nedrichards.conductor.domain.StreamRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** Main-thread observation and ordered, best-effort delivery for one engine. */
internal class PlaybackReporting(
    scope: CoroutineScope,
    reporter: PlaybackReporter,
    private val reportingOwner: String?,
    clock: () -> Long,
) {
    private var generation = 0L
    private val reports = Channel<Pair<Long, PlaybackReport>>(capacity = 64)
    private val reporting = PlaybackReports(clock) { reports.trySend(generation to it) }

    init {
        scope.launch {
            for ((epoch, event) in reports) {
                if (epoch != generation) continue
                try {
                    reporter.report(event)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A reporting failure must never interrupt playback.
                }
            }
        }
    }

    fun clear() {
        generation++
        reporting.clear()
    }

    fun close() { reports.close() }
    fun seek(position: Long) = reporting.seek(position)

    fun observe(
        snapshot: PlaybackState,
        serverId: String,
        localMedia: ReportMedia?,
        castObservation: ObservedCastItem?,
    ) {
        val entry = snapshot.current?.takeIf {
            it.track.id.isNotBlank() && (it.track.serverId == null || it.track.serverId == serverId)
        }
        val playbackRoute = when (snapshot.route) {
            RouteKind.LOCAL -> StreamRoute.LOCAL
            RouteKind.CAST -> StreamRoute.CAST
            else -> null
        }
        val canReportCast = reportingOwner != null && castObservation?.reportingOwner == reportingOwner
        val reportable = entry?.takeIf { playbackRoute != StreamRoute.CAST || canReportCast }
        val media = when (playbackRoute) {
            StreamRoute.LOCAL -> reportable?.let { localMedia }
            StreamRoute.CAST -> castObservation?.reportMedia
            null -> null
        }
        reporting.update(
            reportable, playbackRoute, snapshot.status, snapshot.positionMs, media,
            castReconnecting = snapshot.route == RouteKind.SUSPENDED || snapshot.route == RouteKind.CONNECTING,
        )
    }
}
