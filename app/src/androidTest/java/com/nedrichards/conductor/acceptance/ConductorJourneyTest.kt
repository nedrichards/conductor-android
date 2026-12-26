// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.

package com.nedrichards.conductor.acceptance

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nedrichards.conductor.R
import com.nedrichards.conductor.domain.AccountState
import com.nedrichards.conductor.domain.Issue
import com.nedrichards.conductor.domain.MusicItem
import com.nedrichards.conductor.domain.MusicKind
import com.nedrichards.conductor.domain.QueueEntry
import com.nedrichards.conductor.domain.PlaylistEntry
import com.nedrichards.conductor.domain.RouteKind
import com.nedrichards.conductor.ui.ConductorApp
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
class ConductorJourneyTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val receiver = FixturePlayback()

    @Test
    fun recoverSignInAndPlayOnlyAfterSelectingPhone() {
        val server = FixtureServer()
        launch(server)

        compose.onNodeWithText("Jellyfin server").performScrollTo().performTextInput(fixtureAccount.serverUrl)
        compose.onNodeWithText("Username").performScrollTo().performTextInput(fixtureAccount.username)
        compose.onNodeWithText("Password").performScrollTo().performTextInput("wrong-fixture-password")
        compose.onNodeWithText("Sign in").performScrollTo().performClick()
        compose.onNodeWithText("Sign-in failed. Check your Jellyfin username and password.")
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Password").performScrollTo().performTextReplacement("fixture-password")
        compose.onNodeWithText("Sign in").performScrollTo().performClick()
        compose.onNodeWithTag("search-query").performTextInput("Harbour")
        compose.onNodeWithTag("search-query").performImeAction()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(fixtureTrack.title).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(fixtureTrack.title).assertIsDisplayed()

        compose.runOnIdle {
            assertEquals(AccountState.SignedIn(fixtureAccount), server.state.value)
            assertEquals(listOf("Harbour"), server.preferences.value.recentSearches)
            assertEquals(emptyList<String>(), receiver.commands)
        }
        compose.onNodeWithText(fixtureTrack.title).performClick()
        compose.onNodeWithText("Play now").performClick()
        compose.onNodeWithTag("choose-output").assertIsDisplayed()
        compose.runOnIdle { assertEquals(emptyList<String>(), receiver.commands) }
        compose.onNodeWithText("This phone").performClick()
        compose.runOnIdle {
            assertEquals(listOf("phone", "play"), receiver.commands)
            assertEquals(RouteKind.LOCAL, receiver.state.value.route)
            assertEquals(fixtureTrack, receiver.state.value.current?.track)
        }
    }

    @Test
    fun receiverReconnectionReflectsExternalQueueAndRemovesOnlyOneOccurrence() {
        val server = FixtureServer(AccountState.SignedIn(fixtureAccount))
        val current = QueueEntry("playing", fixtureTrack.copy(id = "now", title = "First Light"), 1)
        val original = QueueEntry("original", fixtureTrack, 2)
        val duplicate = QueueEntry("duplicate", fixtureTrack, 3)
        receiver.replaceReceiverState(listOf(current, original, duplicate), current)
        launch(server)

        compose.onNodeWithTag("destination-queue").performClick()
        val queue = compose.onNodeWithTag("queue-contents")
        queue.performScrollToNode(hasTestTag("queue-entry-original"))
        queue.performScrollToNode(hasTestTag("queue-entry-duplicate"))

        compose.runOnIdle { receiver.suspendReceiver() }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(emptyList<String>(), receiver.commands)
            receiver.replaceReceiverState(listOf(current, duplicate, original), current)
        }
        compose.runOnIdle {
            receiver.state.value = receiver.state.value.copy(queueComplete = false)
        }
        queue.performScrollToNode(hasText("Save queue as playlist"))
        compose.onNodeWithText("Save queue as playlist").assertIsNotEnabled()
        compose.runOnIdle {
            receiver.replaceReceiverState(listOf(current, duplicate, original), current)
        }
        compose.onNodeWithText("Save queue as playlist").performClick()
        compose.onNodeWithText("Playlist name").performTextInput("Receiver programme")
        compose.onNodeWithText("Save", ignoreCase = true).performClick()
        compose.runOnIdle {
            assertEquals(listOf("Receiver programme" to listOf("now", "track-1", "track-1")), server.createdPlaylists)
        }

        queue.performScrollToNode(hasTestTag("queue-entry-duplicate"))
        compose.onNodeWithTag("queue-entry-menu-duplicate", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("remove-queue-entry").performClick()

        compose.runOnIdle {
            assertEquals(listOf("remove:duplicate"), receiver.commands)
            assertEquals(listOf(current, original), receiver.state.value.queue)
            assertEquals(current, receiver.state.value.current)
        }
    }

    @Test
    fun dragReordersOneDuplicateBeyondTheQueueViewport() {
        launch(FixtureServer(AccountState.SignedIn(fixtureAccount)))
        val current = QueueEntry("current", fixtureTrack, 1)
        val duplicate = QueueEntry("dragged", fixtureTrack, 2)
        val entries = listOf(current, duplicate) +
            List(35) { QueueEntry("entry-$it", fixtureTrack, it + 3) }
        compose.runOnIdle { receiver.replaceReceiverState(entries, current) }
        compose.onNodeWithTag("destination-queue").performClick()
        val list = compose.onNodeWithTag("queue-contents")
        list.performScrollToIndex(2)
        compose.onNodeWithTag("mini-player").assertIsDisplayed()
        dragToBottomEdge(list, "reorder-queue-entry-dragged")
        compose.runOnIdle {
            val queue = receiver.state.value.queue
            assertEquals(current, queue.first())
            org.junit.Assert.assertTrue(queue.indexOf(duplicate) > 8)
            assertEquals(entries.filterNot { it == duplicate }, queue.filterNot { it == duplicate })
        }
    }

    @Test
    fun queueMovesOneOccurrenceToEitherEndOfUpNext() {
        launch(FixtureServer(AccountState.SignedIn(fixtureAccount)))
        val current = QueueEntry("current", fixtureTrack, 1)
        val first = QueueEntry("first", fixtureTrack, 2)
        val moved = QueueEntry("moved", fixtureTrack, 3)
        val last = QueueEntry("last", fixtureTrack, 4)
        compose.runOnIdle { receiver.replaceReceiverState(listOf(current, first, moved, last), current) }
        compose.onNodeWithTag("destination-queue").performClick()
        val list = compose.onNodeWithTag("queue-contents")
        list.performScrollToNode(hasTestTag("queue-entry-moved"))
        compose.onNodeWithTag("queue-entry-menu-moved", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Move to top").performClick()
        compose.runOnIdle { assertEquals(listOf(current, moved, first, last), receiver.state.value.queue) }
        list.performScrollToNode(hasTestTag("queue-entry-moved"))
        compose.onNodeWithTag("queue-entry-moved")
            .performCustomAccessibilityActionWithLabel("Move to bottom")
        compose.runOnIdle { assertEquals(listOf(current, first, last, moved), receiver.state.value.queue) }
    }

    @Test
    fun playlistMovesToTheEndEvenWhenOnlyTheFirstPageIsOpen() {
        val entries = List(110) { PlaylistEntry("entry-$it", fixtureTrack) }
        val server = FixtureServer(AccountState.SignedIn(fixtureAccount), initialPlaylist = entries)
        launch(server)
        compose.onNodeWithTag("destination-playlists").performClick()
        compose.onNodeWithText("Test playlist").performClick()
        compose.onNodeWithTag("playlist-0-entry-0")
            .performCustomAccessibilityActionWithLabel("Move to bottom")
        compose.runOnIdle { assertEquals(entries.drop(1) + entries.first(), server.playlistEntries) }
        compose.onNodeWithTag("playlist-1-entry-2")
            .performCustomAccessibilityActionWithLabel("Move to top")
        compose.runOnIdle { assertEquals(entries[2], server.playlistEntries.first()) }
    }

    @Test
    fun playlistMoveDownActsOnTheChosenDuplicate() {
        val entries = List(3) { PlaylistEntry("entry-$it", fixtureTrack) }
        val server = FixtureServer(AccountState.SignedIn(fixtureAccount), initialPlaylist = entries)
        launch(server)
        compose.onNodeWithTag("destination-playlists").performClick()
        compose.onNodeWithText("Test playlist").performClick()
        compose.onNodeWithTag("playlist-0-entry-0")
            .performCustomAccessibilityActionWithLabel("Move down")
        compose.runOnIdle {
            assertEquals(listOf(entries[1], entries[0], entries[2]), server.playlistEntries)
        }
    }

    @Test
    fun dragReordersOneDuplicateBeyondThePlaylistViewport() {
        val entries = List(35) { PlaylistEntry("entry-$it", fixtureTrack) }
        val server = FixtureServer(AccountState.SignedIn(fixtureAccount), initialPlaylist = entries)
        launch(server)
        compose.onNodeWithTag("destination-playlists").performClick()
        compose.onNodeWithText("Test playlist").performClick()
        val list = compose.onNodeWithTag("playlist-entries")
        list.performScrollToIndex(1)
        dragToBottomEdge(list, "reorder-playlist-0-entry-0")
        compose.runOnIdle {
            org.junit.Assert.assertTrue(server.playlistEntries.indexOf(entries.first()) > 8)
            assertEquals(entries.drop(1), server.playlistEntries.filterNot { it == entries.first() })
        }
    }

    private fun dragToBottomEdge(list: SemanticsNodeInteraction, handleTag: String) {
        val viewport = list.fetchSemanticsNode().boundsInRoot
        val grip = compose.onNodeWithTag(handleTag, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.center - viewport.topLeft
        val edge = Offset(grip.x, viewport.height - 8f)
        compose.mainClock.autoAdvance = false
        try {
            list.performTouchInput {
                down(grip)
                moveTo(grip + Offset(0f, 36f))
                moveTo(edge)
            }
            compose.mainClock.advanceTimeBy(2_000)
            list.performTouchInput { up() }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun librarySearchFocusesTheFieldAndFiltersTheCurrentList() {
        launch(FixtureServer(AccountState.SignedIn(fixtureAccount)))
        compose.onNodeWithTag("destination-library").performClick()
        compose.onNodeWithContentDescription("Search library").performClick()
        val field = compose.onNodeWithTag("library-search-query")
        field.assertIsFocused().performTextInput("Zebra")
        compose.waitUntil(5_000) { compose.onAllNodesWithText(fixtureAlbum.title).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(fixtureAlbum.title).assertIsDisplayed()
        compose.onNodeWithText("After Hours").assertDoesNotExist()
        field.performTextReplacement("no such album")
        val noMatches = "No matches for “no such album”"
        compose.waitUntil(5_000) { compose.onAllNodesWithText(noMatches).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(noMatches).assertIsDisplayed()
        compose.onNodeWithContentDescription("Close library search").performClick()
        field.assertDoesNotExist()
        compose.onNodeWithText("After Hours").assertIsDisplayed()
    }

    @Test
    fun libraryAlphabetDragJumpsPastTheFirstPageAndKeepsTheCatalogueScrollable() {
        val albums = List(85) { MusicItem("extra-$it", "Moonlight $it", MusicKind.ALBUM) } +
            MusicItem("accented", "The Élans", MusicKind.ALBUM, sortName = "elans") +
            MusicItem("numeric", "42", MusicKind.ALBUM, sortName = "0000000042")
        val server = FixtureServer(AccountState.SignedIn(fixtureAccount), extraMusic = albums)
        launch(server)
        compose.onNodeWithTag("destination-library").performClick()
        compose.onNodeWithTag("library-alphabet").performTouchInput {
            swipe(Offset(centerX, height * 0.1f), Offset(centerX, height * 0.98f))
        }
        compose.onNodeWithText(fixtureAlbum.title).assertIsDisplayed()
        compose.onNodeWithContentDescription("Alphabet index")
            .performCustomAccessibilityActionWithLabel("Jump to E")
        compose.onNodeWithText("The Élans").assertIsDisplayed()
        val coldProbes = compose.runOnIdle { server.alphabetProbes }
        org.junit.Assert.assertTrue(coldProbes > 0)
        compose.onNodeWithContentDescription("Alphabet index")
            .performCustomAccessibilityActionWithLabel("Jump to Z")
        compose.onNodeWithText(fixtureAlbum.title).assertIsDisplayed()
        compose.runOnIdle { assertEquals(coldProbes, server.alphabetProbes) }
        compose.onNodeWithTag("indexed-library").performScrollToIndex(0)
        compose.onNodeWithText("42").assertIsDisplayed()
        compose.onNodeWithText("After Hours").assertIsDisplayed()

        compose.onNodeWithText("Artists").performClick()
        compose.onNodeWithContentDescription("Alphabet index").assertIsDisplayed()
        compose.onNodeWithText(fixtureArtist.title).assertIsDisplayed()
    }

    @Test
    fun librarySortAndFavouritesRemainReachable() {
        launch(FixtureServer(AccountState.SignedIn(fixtureAccount)))
        compose.onNodeWithTag("destination-library").performClick()
        compose.onNodeWithText("A–Z").performScrollTo().performClick()
        compose.onNodeWithText("Name, Z–A").performClick()
        compose.onNodeWithText("Z–A").assertIsDisplayed()
        compose.onNodeWithText(fixtureAlbum.title).assertIsDisplayed()
        compose.onNodeWithContentDescription("Alphabet index")
            .performCustomAccessibilityActionWithLabel("Jump to A")
        compose.onNodeWithText("After Hours").assertIsDisplayed()
        compose.onNodeWithText("Z–A").performClick()
        compose.onNodeWithText("Recently added").performClick()
        compose.onNodeWithText("Recently added").assertIsDisplayed()
        compose.onNodeWithContentDescription("Alphabet index").assertDoesNotExist()
        compose.onNodeWithText("Favourites").performScrollTo().performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.nothing_here)).assertIsDisplayed()
    }

    @Test
    fun failedSpeakerSelectionShowsConnectionErrorInOutputChooser() {
        launch(FixtureServer(AccountState.SignedIn(fixtureAccount)))
        compose.onNodeWithTag("search-query").performTextInput("Harbour")
        compose.waitUntil(5_000) { compose.onAllNodesWithText(fixtureTrack.title).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Actions for ${fixtureTrack.title}").performClick()
        compose.onNodeWithText("Play now").performClick()
        compose.onNodeWithTag("choose-output").assertIsDisplayed()

        compose.runOnIdle {
            receiver.state.value = receiver.state.value.copy(issue = Issue.CAST_CONNECTION_FAILED)
        }

        compose.onNodeWithText(compose.activity.getString(R.string.issue_cast_connection))
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("This phone").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { assertEquals(emptyList<String>(), receiver.commands) }
    }

    @Test
    fun receiverJoiningDuringTrackFetchRequiresNewPlayIntent() {
        val response = CompletableDeferred<Unit>()
        val server = FixtureServer(AccountState.SignedIn(fixtureAccount)).apply { trackResponse = response }
        launch(server)
        compose.onNodeWithTag("search-query").performTextInput("Harbour")
        compose.waitUntil(5_000) { compose.onAllNodesWithText(fixtureTrack.title).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Actions for ${fixtureTrack.title}").performClick()
        compose.onNodeWithText("Play now").performClick()
        compose.runOnIdle {
            receiver.replaceReceiverState(emptyList(), null)
            response.complete(Unit)
        }
        compose.onNodeWithTag("choose-output").assertIsDisplayed()
        compose.runOnIdle { assertEquals(emptyList<String>(), receiver.commands) }
        compose.onNodeWithText("Play on Fixture speaker").performClick()
        compose.onNodeWithText("Allow casting").assertIsDisplayed()
        compose.runOnIdle { assertEquals(emptyList<String>(), receiver.commands) }
        compose.onNodeWithText("Allow casting").performClick()
        compose.runOnIdle { assertEquals(listOf("play"), receiver.commands) }
    }

    @Test
    fun changedPlaylistDoesNotPlayAnotherSongAtTheOldIndex() {
        val second = fixtureTrack.copy(id = "second", title = "Second song")
        val server = FixtureServer(AccountState.SignedIn(fixtureAccount), initialPlaylist = listOf(
            PlaylistEntry("a", fixtureTrack), PlaylistEntry("b", second),
        ))
        receiver.replaceReceiverState(emptyList(), null)
        launch(server)
        compose.onNodeWithTag("destination-playlists").performClick()
        compose.onNodeWithText("Test playlist").performClick()
        compose.onNodeWithText(second.title).assertExists()
        compose.runOnIdle { server.playlistEntries.reverse() }
        compose.onNodeWithText(second.title).performClick()
        compose.runOnIdle { assertEquals(emptyList<String>(), receiver.commands) }
    }

    @Test
    fun browseOutputOpensChooserWithoutPlayingAndRefreshReadsNewPlaylists() {
        val server = FixtureServer(AccountState.SignedIn(fixtureAccount))
        launch(server)
        compose.onNodeWithTag("current-output").performClick()
        compose.onNodeWithTag("choose-output").assertIsDisplayed()
        compose.onNodeWithText("Done").performClick()
        compose.onNodeWithTag("destination-playlists").performClick()
        compose.runOnIdle { server.playlistEntries.add(PlaylistEntry("new", fixtureTrack)) }
        compose.onNodeWithContentDescription("Refresh from Jellyfin").performClick()
        compose.onNodeWithText("Test playlist").assertIsDisplayed()
        compose.runOnIdle { assertEquals(emptyList<String>(), receiver.commands) }
    }

    private fun launch(server: FixtureServer) {
        compose.setContent {
            ConductorApp(
                accountRepository = server,
                libraryRepository = server,
                playlistRepository = server,
                settingsRepository = server,
                playbackController = receiver,
                castButton = { Text("Fixture route picker") },
                artwork = { _, _ -> },
                versionName = "0.1-test",
            )
        }
    }
}
