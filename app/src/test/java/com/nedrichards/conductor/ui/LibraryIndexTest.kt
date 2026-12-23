// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.ui

import com.nedrichards.conductor.domain.MusicItem
import com.nedrichards.conductor.domain.MusicKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryIndexTest {
    @Test
    fun jumpsToFirstMatchWithBoundedProbesUsingServerSortName() = runTest {
        val names = List(1_000) { "a" } + listOf("m", "m", "z")
        var probes = 0
        val offset = findLetterOffset('M', names.size, descending = false) { index ->
            probes++
            MusicItem(index.toString(), "The Album", MusicKind.ALBUM, sortName = names[index])
        }
        assertEquals(1_000, offset)
        assertTrue(probes <= 12)
    }

    @Test
    fun coldJumpThroughRealisticSortKeysMeasuresSerialProbeCost() = runTest {
        val names = listOf("42" to "0000000042", "The Blue Notes" to "blue notes", "Élan" to "elan") +
            List(9_996) { "March $it" to "march ${it.toString().padStart(5, '0')}" } +
            listOf("Žene" to "zene")
        var probes = 0
        fun item(index: Int): MusicItem {
            val (title, sortName) = names[index]
            return MusicItem(index.toString(), title, MusicKind.ALBUM, sortName = sortName)
        }
        suspend fun request(start: Int, limit: Int): List<MusicItem> {
            probes++
            delay(35)
            return (start until start + limit).map(::item)
        }
        val offset = findLetterOffset('Z', names.size, descending = false, scan = ::request) { index ->
            request(index, 1).single()
        }
        assertEquals(9_999, offset)
        assertTrue(probes <= 11)
        assertEquals(probes * 35L, testScheduler.currentTime)
        println("Cold alphabet jump: ${names.size} titles, $probes probes, ${testScheduler.currentTime} ms simulated network time")
    }

    @Test
    fun descendingFindsFirstMatchAndSkipsAbsentLetters() = runTest {
        val names = listOf("Zulu", "Monochrome", "Mercury", "Arches", "01")
        suspend fun offset(letter: Char) =
            findLetterOffset(letter, names.size, descending = true) { index ->
                MusicItem(index.toString(), names[index], MusicKind.ARTIST)
            }

        assertEquals(1, offset('M'))
        assertEquals(3, offset('A'))
        assertNull(offset('J'))
    }
}
