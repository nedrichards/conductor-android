// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.

package com.nedrichards.conductor.acceptance

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nedrichards.conductor.domain.AccountState
import com.nedrichards.conductor.domain.PlayStatus
import com.nedrichards.conductor.domain.PlaybackReport
import com.nedrichards.conductor.domain.PlaybackReporter
import com.nedrichards.conductor.domain.ReportKind
import com.nedrichards.conductor.domain.RouteKind
import com.nedrichards.conductor.domain.StreamDescriptor
import com.nedrichards.conductor.domain.StreamResolver
import com.nedrichards.conductor.domain.StreamRoute
import com.nedrichards.conductor.playback.PlaybackEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue

@RunWith(AndroidJUnit4::class)
class LocalPlaybackJourneyTest {
    @Test
    fun localQueueStaysSilentUntilExplicitPlayAndReportsDecodedAudio() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val backend = FixtureServer(AccountState.SignedIn(fixtureAccount))
        val requests = ConcurrentLinkedQueue<String>()
        val reports = ConcurrentLinkedQueue<PlaybackReport>()
        val wave = silentWave()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.header("X-Emby-Token") == "fixture-stream-token")
            check(request.url.query == null)
            requests.add(request.url.encodedPath)
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Length", wave.size.toString())
                .body(wave.toResponseBody("audio/wav".toMediaType()))
                .build()
        }.build()

        val resolver = object : StreamResolver {
            override suspend fun resolve(
                track: com.nedrichards.conductor.domain.Track,
                route: StreamRoute,
                format: com.nedrichards.conductor.domain.PlaybackFormat,
            ): StreamDescriptor {
                assertEquals(StreamRoute.LOCAL, route)
                assertEquals(fixtureTrack.id, track.id)
                return StreamDescriptor(
                    url = "https://music.invalid/audio/track-1",
                    mimeType = "audio/wav",
                    headers = mapOf("X-Emby-Token" to "fixture-stream-token"),
                    mediaSourceId = "fixture-source",
                    playSessionId = "fixture-play",
                )
            }
        }
        val engine = withContext(Dispatchers.Main) {
            PlaybackEngine(
                context = context,
                resolver = resolver,
                reporter = PlaybackReporter { reports.add(it) },
                settings = backend,
                account = backend,
                castAvailable = false,
                httpClient = client,
            )
        }
        try {
            withContext(Dispatchers.Main) {
                engine.enqueue(listOf(fixtureTrack))
                assertEquals(RouteKind.NONE, engine.state.value.route)
                assertEquals(listOf(fixtureTrack), engine.state.value.queue.map { it.track })
                engine.selectPhone()
                check(engine.state.value.status != PlayStatus.PLAYING)
                check(requests.isEmpty())
                val target = engine.state.value.queue.single().id
                engine.enqueue(listOf(fixtureTrack), next = true)
                assertEquals(target, engine.state.value.queue.last().id)
                engine.jump(target)
                assertEquals(target, engine.state.value.current?.id)
            }

            val playing = withTimeout(12_000) { engine.state.first { it.status == PlayStatus.PLAYING } }
            assertEquals(RouteKind.LOCAL, playing.route)
            assertEquals(fixtureTrack.id, playing.current?.track?.id)
            assertEquals(listOf("/audio/track-1"), requests.toList())

            withContext(Dispatchers.Main) { engine.togglePlay() }
            withTimeout(4_000) { engine.state.first { it.status == PlayStatus.PAUSED } }
            withTimeout(4_000) {
                while (reports.none { it.kind == ReportKind.START }) kotlinx.coroutines.delay(20)
            }
            val start = reports.first { it.kind == ReportKind.START }
            assertEquals(fixtureTrack.id, start.trackId)
            assertEquals(StreamRoute.LOCAL, start.route)
            assertEquals("fixture-source", start.mediaSourceId)
            assertEquals("fixture-play", start.playSessionId)
        } finally {
            withContext(Dispatchers.Main) { engine.close() }
        }
    }

    private fun silentWave(): ByteArray {
        val rate = 8_000
        val size = 16 * rate * Short.SIZE_BYTES
        return ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + size)
            put("WAVEfmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(rate)
            putInt(rate * Short.SIZE_BYTES)
            putShort(Short.SIZE_BYTES.toShort())
            putShort(16)
            put("data".toByteArray())
            putInt(size)
        }.array()
    }
}
