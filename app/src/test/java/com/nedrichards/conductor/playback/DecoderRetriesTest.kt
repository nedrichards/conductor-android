// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import com.nedrichards.conductor.domain.*
import org.junit.Assert.*
import org.junit.Test

class DecoderRetriesTest {
    @Test fun retriesOnlyUnsupportedDirectMediaOncePerOccurrence() {
        val retries = DecoderRetries()
        assertFalse(retries.claim("a", true, false, PlaybackFormat.AUTO))
        assertFalse(retries.claim("a", false, true, PlaybackFormat.AUTO))
        assertFalse(retries.claim("a", true, true, PlaybackFormat.MP3))
        assertTrue(retries.claim("a", true, true, PlaybackFormat.AUTO))
        assertFalse(retries.claim("a", true, true, PlaybackFormat.AUTO))
        assertTrue(retries.claim("b", true, true, PlaybackFormat.AUTO))
    }
}
