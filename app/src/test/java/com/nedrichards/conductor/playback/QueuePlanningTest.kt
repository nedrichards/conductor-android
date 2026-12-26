// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import com.nedrichards.conductor.domain.ConductorException
import com.nedrichards.conductor.domain.Issue
import com.nedrichards.conductor.domain.QueueEntry
import com.nedrichards.conductor.domain.Track
import com.nedrichards.conductor.domain.PlaybackState
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class QueuePlanningTest {
    @Test fun missingMetadataBacksOffAndStopsUntilTheQueueChanges() {
        val retries = MetadataRetries()
        for (time in listOf(0L, 1000L, 3000L, 7000L)) {
            assertTrue(retries.request(1, time))
            assertTrue(!retries.request(1, time + 500))
        }
        assertTrue(!retries.request(1, 60_000))
        assertTrue(retries.request(2, 60_000))
        retries.retain(setOf(2))
        assertTrue(retries.request(1, 60_001))
    }

    @Test
    fun queuedControlsStayOnTheirOriginalOutputAndSeeksStayOnTheirOccurrence() = runTest {
        val song = QueueEntry("first", Track("song", "Song"), 10)
        val queue = listOf(song, song.copy(id = "second", receiverId = 11))
        val initial = PlaybackState(routeEpoch = 1, current = song, queue = queue)
        suspend fun attempt(next: PlaybackState, seek: Boolean, edit: Boolean = false): Issue? {
            var state = initial
            val lock = Mutex(locked = true)
            val result = async(start = CoroutineStart.UNDISPATCHED) {
                try {
                    lock.onPlaybackTarget<Issue?>({ state }, seek, edit) { null }
                } catch (error: ConductorException) {
                    error.issue
                }
            }
            state = next
            lock.unlock()
            return result.await()
        }
        assertEquals(Issue.ROUTE_CHANGED, attempt(initial.copy(routeEpoch = 2), false))
        val duplicate = initial.copy(current = song.copy(id = "second", receiverId = 11))
        assertEquals(Issue.QUEUE_CHANGED, attempt(duplicate, true))
        assertEquals(Issue.QUEUE_CHANGED, attempt(initial.copy(current = song.copy(receiverId = 12)), true))
        assertEquals(Issue.QUEUE_CHANGED, attempt(initial.copy(queue = queue.reversed()), false, edit = true))
        assertNull(attempt(initial.copy(queue = queue.map { it.copy() }), false, edit = true))
        assertNull(attempt(duplicate, false))
        assertNull(attempt(initial.copy(positionMs = 500), true))
    }

    @Test
    fun staleReceiverOrderOrAdvancedTrackBlocksIndexBasedEdits() {
        val first = QueueEntry("first", Track("song", "Song"), 10)
        val state = PlaybackState(current = first, queue = listOf(first, first.copy(id = "second", receiverId = 11)))
        state.requireReceiverOrder(listOf(10, 11), 10)
        for ((ids, current) in listOf(listOf(11, 10) to 10, listOf(10) to 10, listOf(10, 11) to 11)) {
            val error = runCatching { state.requireReceiverOrder(ids, current) }.exceptionOrNull()
            assertEquals(Issue.QUEUE_CHANGED, (error as ConductorException).issue)
        }
    }

    @Test
    fun `batches retain every occurrence of 1 100 and 1000 tracks within budget`() {
        for (size in listOf(1, 100, 1000)) {
            val occurrences = (1..size).toList()
            val bytes = encodedStringBound("♫🎻\\\"".repeat(100)) + 512
            val batches = castBatches(occurrences) { bytes }
            assertEquals(occurrences, batches.flatten())
            assertTrue(batches.all { it.size * bytes <= CAST_MESSAGE_BUDGET && it.size <= 40 })
        }
    }

    @Test
    fun `simulated receiver shows how startup wait scales with acknowledged batches`() = runTest {
        for ((size, expectedBatches) in listOf(100 to 3, 1_000 to 25)) {
            val entries = List(size) { index -> "music item $index" }
            val batches = castBatches(entries) { title -> 880 + encodedStringBound(title) }
            val start = testScheduler.currentTime
            val receiverQueue = mutableListOf<String>()
            for (batch in batches) {
                delay(45)
                receiverQueue += batch
            }
            val beforePlay = testScheduler.currentTime - start
            // Model the separate Play command acknowledgement. A real receiver's audio path is outside this test.
            delay(45)
            assertEquals(expectedBatches, batches.size)
            assertEquals(entries, receiverQueue)
            assertEquals(expectedBatches * 45L, beforePlay)
            println("Simulated Cast: $size tracks, ${batches.size} queue messages, " +
                "$beforePlay ms until Play can be sent, ${testScheduler.currentTime - start} ms until Play acknowledgement")
        }
    }

    @Test
    fun `payload accounts for escaping supplementary letters and URLs`() {
        assertEquals(2 + 6 + 12 + 2 + 2, encodedStringBound("線🎻\\\""))
        val url = "http://example.invalid/audio?api_key=" + "%2B".repeat(500)
        val longStrings = List(1000) { "$url&index=$it" }
        val batches = castBatches(longStrings, ::encodedStringBound)
        assertEquals(longStrings, batches.flatten())
        assertTrue(batches.all { batch -> batch.sumOf(::encodedStringBound) <= CAST_MESSAGE_BUDGET })
        val error = assertThrows(ConductorException::class.java) {
            castBatches(listOf("雪".repeat(CAST_MESSAGE_BUDGET)), ::encodedStringBound)
        }
        assertEquals(Issue.QUEUE_LIMIT, error.issue)
    }

    @Test
    fun `acknowledgement includes exact order of existing and appended receiver IDs`() {
        val previous = listOf(1, 3, 2)
        assertEquals(listOf(4, 5), insertionIds(previous, listOf(1, 3, 4, 5, 2), 2, 2))
        assertEquals(listOf(4), insertionIds(previous, previous + 4, null, 1))
        assertNull(insertionIds(previous, listOf(1, 2, 4, 5, 3), 2, 2))
        assertNull(insertionIds(previous, listOf(1, 3, 1, 1, 2), 2, 2))
        assertNull(insertionIds(previous, previous, null, 1))
    }

    @Test
    fun `same track keeps independent queue occurrences on shuffle or move`() {
        val track = Track("track", "Prelude")
        val original = (1..20).map { QueueEntry(it.toString(), track) }
        val (shuffled, index) = shuffledSelection(original, 5, shuffle = true)
        assertEquals(0, index)
        assertEquals(original.toSet(), shuffled.toSet())
        assertEquals(original[3], original.moved(3, 5)[5])
        assertEquals(original, shuffledSelection(original, 5, shuffle = false).first)
    }
}
