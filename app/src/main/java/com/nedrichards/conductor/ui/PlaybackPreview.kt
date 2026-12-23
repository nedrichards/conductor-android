// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.

package com.nedrichards.conductor.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.nedrichards.conductor.domain.PlayStatus
import com.nedrichards.conductor.domain.PlaybackState
import com.nedrichards.conductor.domain.Preferences
import com.nedrichards.conductor.domain.QueueEntry
import com.nedrichards.conductor.domain.RouteKind
import com.nedrichards.conductor.domain.Track

@Preview(name = "Phone", widthDp = 373, showBackground = true)
@Preview(name = "Large text and dark", widthDp = 660, fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PlaybackPreview() {
    val track = Track("example-track", "The Blue Hour", "North Pier Quartet", durationMs = 208_000)
    val current = QueueEntry("example-1", track, receiverId = 1)
    val next = QueueEntry("example-2", track, receiverId = 2)
    ConductorTheme(Preferences(dynamicColour = false)) {
        Surface {
            Column(Modifier.fillMaxWidth()) {
                MiniPlayer(
                    PlaybackState(
                        route = RouteKind.CAST,
                        routeName = "Living room",
                        current = current,
                        queue = listOf(current, next),
                        positionMs = 30_000,
                        durationMs = track.durationMs,
                        status = PlayStatus.PLAYING,
                        canPlay = true,
                        canNext = true,
                    ),
                    artwork = { _, _ -> }, open = {}, toggle = {}, next = {},
                )
                TrackRow(next.track, artwork = { _, _ -> }, actions = emptyList())
            }
        }
    }
}
