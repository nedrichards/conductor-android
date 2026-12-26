// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.

package com.nedrichards.conductor.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.nedrichards.conductor.domain.PlayStatus
import com.nedrichards.conductor.domain.PlaybackState
import com.nedrichards.conductor.domain.Preferences
import com.nedrichards.conductor.domain.QueueEntry
import com.nedrichards.conductor.domain.RouteKind
import com.nedrichards.conductor.domain.Track
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MiniPlayerTest {
    @get:Rule val compose = createComposeRule()

    private val song = QueueEntry("first", Track("track", "Quiet morning", "Demo quartet"))

    @Test
    fun miniPlayerProvidesPlaybackAndDetailsAsDistinctActions() {
        var details = 0
        var toggles = 0
        compose.setContent {
            ConductorTheme(Preferences(dynamicColour = false)) {
                MiniPlayer(
                    PlaybackState(
                        route = RouteKind.CAST, routeName = "Study", current = song,
                        queue = listOf(song), status = PlayStatus.PLAYING, canPlay = true,
                    ),
                    artwork = { _, _ -> }, open = { details++ }, toggle = { toggles++ }, next = {},
                )
            }
        }
        compose.onNodeWithText("Study").assertIsDisplayed()
        compose.onNodeWithText("Demo quartet").assertIsDisplayed()
        compose.onNodeWithContentDescription("Pause").performClick()
        compose.onNodeWithText("Quiet morning").performClick()
        compose.runOnIdle {
            assertEquals(1, toggles)
            assertEquals(1, details)
        }
    }

    @Test
    fun pendingOperationDisablesTransport() {
        compose.setContent {
            ConductorTheme(Preferences(dynamicColour = false)) {
                MiniPlayer(
                    PlaybackState(route = RouteKind.CAST, current = song, pending = true, canPlay = true, canNext = true),
                    artwork = { _, _ -> }, open = {}, toggle = {}, next = {},
                )
            }
        }
        compose.onNodeWithContentDescription("Play").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Next song").assertIsNotEnabled()
    }
}
