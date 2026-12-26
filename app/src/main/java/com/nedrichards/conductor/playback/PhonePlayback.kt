// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import android.content.Context
import android.media.AudioManager
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.nedrichards.conductor.domain.ConductorException
import com.nedrichards.conductor.domain.Issue
import com.nedrichards.conductor.domain.PlayStatus
import com.nedrichards.conductor.domain.PlaybackFormat
import com.nedrichards.conductor.domain.PlaybackState
import com.nedrichards.conductor.domain.QueueEntry
import com.nedrichards.conductor.domain.RepeatMode
import com.nedrichards.conductor.domain.RouteKind
import com.nedrichards.conductor.domain.SettingsRepository
import com.nedrichards.conductor.domain.StreamResolver
import com.nedrichards.conductor.domain.StreamRoute
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

@OptIn(UnstableApi::class)
internal class PhonePlayback(
    context: Context,
    httpClient: OkHttpClient,
    private val resolver: StreamResolver,
    private val settings: SettingsRepository,
    private val requireAccount: () -> Unit,
) {
    private val localClient = httpClient.newBuilder().followRedirects(false).followSslRedirects(false).build()
    val player = ExoPlayer.Builder(context).setDeviceVolumeControlEnabled(true).build().apply {
        setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
            true,
        )
        setHandleAudioBecomingNoisy(true)
    }
    private val audio = context.getSystemService(AudioManager::class.java)
    private val phoneMedia = mutableMapOf<String, LocalMedia>()
    private val phoneFallbacks = DecoderRetries()
    private var phoneShuffleOrder: List<String>? = null

    class LocalMedia(val entry: QueueEntry, val source: MediaSource, val report: ReportMedia)

    fun entries(): List<QueueEntry> =
        (0 until player.mediaItemCount).mapNotNull { phoneMedia[player.getMediaItemAt(it).mediaId]?.entry }

    suspend fun prepare(
        entries: List<QueueEntry>,
        format: PlaybackFormat = settings.preferences.value.format,
    ): List<LocalMedia> {
        requireAccount()
        return withContext(Dispatchers.Default) {
            entries.map { entry ->
                val stream = resolver.resolve(entry.track, StreamRoute.LOCAL, format)
                val media = MediaItem.Builder().setMediaId(entry.id).setUri(stream.url).setMimeType(stream.mimeType)
                    .setMediaMetadata(
                        MediaMetadata.Builder().setTitle(entry.track.title).setArtist(entry.track.artist)
                            .setAlbumTitle(entry.track.album).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build(),
                    ).build()
                val factory = OkHttpDataSource.Factory(localClient).setDefaultRequestProperties(stream.headers)
                LocalMedia(
                    entry,
                    ProgressiveMediaSource.Factory(factory).createMediaSource(media),
                    ReportMedia(stream.mediaSourceId, stream.playSessionId, stream.transcoded),
                )
            }
        }
    }

    fun start(media: List<LocalMedia>, index: Int, position: Long, shouldPlay: Boolean, repeat: RepeatMode) {
        phoneShuffleOrder = null
        phoneFallbacks.clear()
        replacePhoneSources(media, index, position, shouldPlay, repeat)
    }

    private fun replacePhoneSources(media: List<LocalMedia>, index: Int, position: Long, shouldPlay: Boolean, repeat: RepeatMode) {
        player.pause()
        phoneMedia.clear()
        media.forEach { phoneMedia[it.entry.id] = it }
        player.setMediaSources(media.map(LocalMedia::source), index, position)
        player.repeatMode = repeat.playerRepeat()
        player.prepare()
        if (shouldPlay) player.play()
    }

    fun snapshot(drafts: List<QueueEntry>): PlaybackState {
        val entries = entries()
        val current = phoneMedia[player.currentMediaItem?.mediaId]?.entry
        val duration = player.duration.takeIf { it > 0 } ?: current?.track?.durationMs ?: 0
        val volume = if (audio.isVolumeFixed) null else {
            audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() /
                audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        }
        return PlaybackState(
            route = RouteKind.LOCAL,
            queue = entries.ifEmpty { drafts },
            current = current,
            status = when {
                player.isPlaying -> PlayStatus.PLAYING
                player.playbackState == Player.STATE_BUFFERING -> PlayStatus.BUFFERING
                player.playbackState == Player.STATE_READY -> PlayStatus.PAUSED
                player.playbackState == Player.STATE_ENDED -> PlayStatus.ENDED
                else -> PlayStatus.IDLE
            },
            positionMs = player.currentPosition.coerceAtLeast(0),
            durationMs = duration,
            repeat = player.repeatMode.toRepeat(),
            shuffle = phoneShuffleOrder != null,
            canPlay = entries.isNotEmpty() || drafts.isNotEmpty(),
            canSeek = current != null && duration > 0 && player.isCurrentMediaItemSeekable,
            canPrevious = current != null && player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS),
            canNext = player.hasNextMediaItem(),
            volume = volume,
            muted = volume?.let { audio.isStreamMute(AudioManager.STREAM_MUSIC) },
        )
    }

    private fun Int.toRepeat(): RepeatMode = when (this) {
        Player.REPEAT_MODE_ALL -> RepeatMode.ALL
        Player.REPEAT_MODE_ONE -> RepeatMode.ONE
        else -> RepeatMode.OFF
    }

    private fun RepeatMode.playerRepeat(): Int = when (this) {
        RepeatMode.ALL -> Player.REPEAT_MODE_ALL
        RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        RepeatMode.OFF -> Player.REPEAT_MODE_OFF
    }

    var repeat: RepeatMode
        get() = player.repeatMode.toRepeat()
        set(value) { player.repeatMode = value.playerRepeat() }

    fun report(id: String) = phoneMedia[id]?.report

    fun clear() {
        phoneShuffleOrder = null
        phoneFallbacks.clear()
        phoneMedia.clear()
        player.stop()
        player.clearMediaItems()
    }

    fun toggle() {
        if (player.playWhenReady && player.playbackState in listOf(Player.STATE_BUFFERING, Player.STATE_READY)) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition(0)
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        }
    }

    fun move(from: Int, toIndex: Int) {
        player.moveMediaItem(from, toIndex)
        phoneShuffleOrder = null
    }

    fun remove(index: Int, id: String) {
        player.removeMediaItem(index)
        phoneMedia.remove(id)
        phoneFallbacks.remove(id)
        phoneShuffleOrder = null
    }

    fun clearUpcoming(index: Int) {
        val removed = entries().drop(index + 1)
        player.removeMediaItems(index + 1, player.mediaItemCount)
        removed.forEach { phoneMedia.remove(it.id); phoneFallbacks.remove(it.id) }
        phoneShuffleOrder = null
    }

    fun insert(prepared: List<LocalMedia>, next: Boolean) {
        val index = if (next) player.currentMediaItemIndex + 1 else player.mediaItemCount
        prepared.forEach { phoneMedia[it.entry.id] = it }
        player.addMediaSources(index, prepared.map(LocalMedia::source))
        phoneShuffleOrder = null
    }

    fun shuffle(enabled: Boolean) {
        val entries = entries().map(QueueEntry::id)
        val start = player.currentMediaItemIndex + 1
        val original = phoneShuffleOrder
        if (enabled == (original != null) || start !in 0..entries.size) return
        val upcoming = entries.drop(start)
        val revised = if (enabled) upcoming.shuffled() else original.orEmpty().filter(upcoming.toHashSet()::contains)
        if (revised != upcoming) {
            val sources = revised.map { phoneMedia.getValue(it).source }
            // Leave the active source and its buffered position intact.
            player.removeMediaItems(start, entries.size)
            player.addMediaSources(sources)
        }
        phoneShuffleOrder = if (enabled) upcoming else null
    }

    fun setVolume(value: Float) {
        if (audio.isVolumeFixed) throw ConductorException(Issue.UNSUPPORTED)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (value * audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).roundToInt(), 0)
    }

    fun setMuted(muted: Boolean) {
        if (audio.isVolumeFixed) throw ConductorException(Issue.UNSUPPORTED)
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (muted) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE, 0)
    }

    class Retry(val id: String, val error: PlaybackException, val shouldPlay: Boolean)

    fun fallback(error: PlaybackException): Retry? {
        val id = player.currentMediaItem?.mediaId ?: return null
        val direct = phoneMedia[id]?.report?.transcoded == false
        val unsupported = error.errorCode in listOf(
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        )
        if (!phoneFallbacks.claim(id, direct, unsupported, settings.preferences.value.format)) return null
        return Retry(id, error, player.playWhenReady)
    }

    suspend fun retry(request: Retry, checkRoute: () -> Unit) {
        val id = request.id
        val error = request.error
        if (player.currentMediaItem?.mediaId != id || player.playerError !== error) return
        val current = phoneMedia[id]?.entry ?: return
        val fallback = prepare(listOf(current), PlaybackFormat.MP3).single()
        checkRoute()
        if (player.currentMediaItem?.mediaId != id || player.playerError !== error) return
        val order = entries()
        val index = order.indexOfFirst { it.id == id }
        val sources = order.map { if (it.id == id) fallback else phoneMedia.getValue(it.id) }
        replacePhoneSources(sources, index, player.currentPosition, request.shouldPlay, repeat)
    }
}

internal class DecoderRetries {
    private val attempted = mutableSetOf<String>()

    fun claim(id: String, direct: Boolean, unsupported: Boolean, format: PlaybackFormat) =
        direct && unsupported && format == PlaybackFormat.AUTO && attempted.add(id)

    fun remove(id: String) { attempted.remove(id) }
    fun clear() = attempted.clear()
}
