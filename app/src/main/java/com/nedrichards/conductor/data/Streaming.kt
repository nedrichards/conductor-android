// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.data

import com.nedrichards.conductor.domain.AudioSource
import com.nedrichards.conductor.domain.PlaybackFormat
import com.nedrichards.conductor.domain.PlaybackReport
import com.nedrichards.conductor.domain.ReportKind
import com.nedrichards.conductor.domain.StreamDescriptor
import com.nedrichards.conductor.domain.StreamRoute
import com.nedrichards.conductor.domain.Track
import okhttp3.HttpUrl
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.operations.SessionApi
import org.jellyfin.sdk.model.api.PlayMethod
import org.jellyfin.sdk.model.api.PlaybackOrder
import org.jellyfin.sdk.model.api.PlaybackProgressInfo
import org.jellyfin.sdk.model.api.PlaybackStartInfo
import org.jellyfin.sdk.model.api.PlaybackStopInfo
import org.jellyfin.sdk.model.api.RepeatMode
import java.util.Locale
import java.util.UUID

internal enum class AudioFormat(val extension: String, val mimeType: String) {
    MP3("mp3", "audio/mpeg"),
    AAC("aac", "audio/aac"),
    M4A("m4a", "audio/mp4"),
    FLAC("flac", "audio/flac"),
}

internal fun directFormat(source: AudioSource?): AudioFormat? {
    if (source == null || source.channels !in 1..2 || source.sampleRate !in 8_000..48_000 ||
        source.bitrate !in 1..3_000_000
    ) return null
    val containers = source.container.orEmpty().lowercase(Locale.ROOT).split(',')
    return when (source.codec?.lowercase(Locale.ROOT)) {
        "mp3" -> AudioFormat.MP3.takeIf { "mp3" in containers && source.bitrate in 1..320_000 }
        "aac" -> when {
            source.bitrate !in 1..320_000 -> null
            "aac" in containers || "adts" in containers -> AudioFormat.AAC
            containers.any { it in setOf("mov", "mp4", "m4a") } -> AudioFormat.M4A
            else -> null
        }
        "flac" -> AudioFormat.FLAC.takeIf { "flac" in containers && source.bitDepth in 1..16 }
        else -> null
    }
}

internal fun JellyfinSession.streamFor(
    track: Track,
    base: HttpUrl,
    route: StreamRoute,
    format: PlaybackFormat,
): StreamDescriptor {
    val id = requireUuid(track.id)
    val selectedFormat = if (format == PlaybackFormat.AUTO) directFormat(track.source) else null
    val target = selectedFormat ?: AudioFormat.MP3
    val transcode = selectedFormat == null
    val playSession = UUID.randomUUID().toString().replace("-", "")
    val isCast = route == StreamRoute.CAST
    // Use Jellyfin's progressive audio endpoint for both static/range playback and
    // forced transcoding, so the URL and reporting use the same play session ID.
    val url = base.apiPath("Audio", id.toString(), "stream.${target.extension}")
        .addQueryParameter("static", (!transcode).toString())
        .addQueryParameter("deviceId", device.id)
        .addQueryParameter("playSessionId", playSession)
        .apply {
            track.source?.id?.let { addQueryParameter("mediaSourceId", it) }
            if (transcode) {
                addQueryParameter("audioCodec", "mp3")
                addQueryParameter("audioBitRate", "192000")
                addQueryParameter("audioSampleRate", "44100")
                addQueryParameter("audioChannels", "2")
                addQueryParameter("enableAudioVbrEncoding", "false")
                addQueryParameter("enableAutoStreamCopy", "false")
                addQueryParameter("allowAudioStreamCopy", "false")
            }
            if (isCast) addQueryParameter(ApiClient.QUERY_ACCESS_TOKEN, saved.token)
        }.build()
    val artwork = track.artwork?.let { ref ->
        parseUuid(ref.itemId)?.let { artworkUrl(base, it, ref.tag, 512).toString() }
    }
    return StreamDescriptor(
        url = url.toString(),
        mimeType = target.mimeType,
        headers = if (isCast) emptyMap() else mapOf("Authorization" to authorization),
        artworkUrl = artwork,
        mediaSourceId = track.source?.id,
        playSessionId = playSession,
        transcoded = transcode,
    )
}

internal suspend fun JellyfinSession.sendReport(event: PlaybackReport) {
    val sessionApi = SessionApi(api)
    val trackId = requireUuid(event.trackId)
    val ticks = event.positionMs.coerceIn(0, Long.MAX_VALUE / 10_000L) * 10_000L
    val method = if (event.transcoded) PlayMethod.TRANSCODE else PlayMethod.DIRECT_PLAY
    when (event.kind) {
        ReportKind.START -> sessionApi.reportPlaybackStart(PlaybackStartInfo(
            itemId = trackId,
            canSeek = true,
            positionTicks = ticks,
            isPaused = event.paused,
            isMuted = false,
            mediaSourceId = event.mediaSourceId,
            playSessionId = event.playSessionId,
            playMethod = method,
            repeatMode = RepeatMode.REPEAT_NONE,
            playbackOrder = PlaybackOrder.DEFAULT,
        ))
        ReportKind.STOP -> sessionApi.reportPlaybackStopped(PlaybackStopInfo(
            itemId = trackId,
            positionTicks = ticks,
            mediaSourceId = event.mediaSourceId,
            playSessionId = event.playSessionId,
            failed = false,
        ))
        ReportKind.PROGRESS, ReportKind.PAUSE, ReportKind.SEEK ->
            sessionApi.reportPlaybackProgress(PlaybackProgressInfo(
                itemId = trackId,
                canSeek = true,
                positionTicks = ticks,
                isPaused = event.paused,
                isMuted = false,
                mediaSourceId = event.mediaSourceId,
                playSessionId = event.playSessionId,
                playMethod = method,
                repeatMode = RepeatMode.REPEAT_NONE,
                playbackOrder = PlaybackOrder.DEFAULT,
            ))
    }
}
