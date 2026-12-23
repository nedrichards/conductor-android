// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.cast.MediaItemConverter
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaMetadata as CastMetadata
import com.google.android.gms.cast.MediaQueueItem
import com.google.android.gms.common.images.WebImage
import com.nedrichards.conductor.domain.Account
import com.nedrichards.conductor.domain.ArtworkRef
import com.nedrichards.conductor.domain.AudioSource
import com.nedrichards.conductor.domain.QueueEntry
import com.nedrichards.conductor.domain.StreamDescriptor
import com.nedrichards.conductor.domain.Track
import org.json.JSONObject
import java.security.MessageDigest

internal data class ReportMedia(
    val sourceId: String?,
    val sessionId: String?,
    val transcoded: Boolean,
)

internal class CastMedia(
    val item: MediaQueueItem,
    val occurrence: String,
    val encodedBytes: Int,
    val transcoded: Boolean,
)

private const val Scope = "conductorAccount"
private const val ReportingOwner = "conductorOrigin"
private const val TrackId = "trackId"
private const val SourceId = "mediaSourceId"
private const val PlaySession = "playSessionId"
private const val Transcoded = "transcoded"
private const val ArtId = "artItemId"
private const val ArtTag = "artTag"

internal fun Account.castScope(): String = castIdentity("account\u0000$serverId\u0000$userId")

internal fun castIdentity(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray())
    .joinToString("") { "%02x".format(it) }

internal fun castMedia(
    entry: QueueEntry,
    stream: StreamDescriptor,
    scope: String,
    reportingOwner: String?,
): CastMedia {
    val track = entry.track
    val metadata = CastMetadata(CastMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
        putString(CastMetadata.KEY_TITLE, track.title)
        track.artist?.let { putString(CastMetadata.KEY_ARTIST, it) }
        track.album?.let { putString(CastMetadata.KEY_ALBUM_TITLE, it) }
        // Only a URL without credentials is permitted in artwork metadata.
        stream.artworkUrl?.takeUnless(::hasSecret)?.let { addImage(WebImage(Uri.parse(it))) }
    }
    val data = JSONObject().apply {
        put(Scope, scope)
        put(ReportingOwner, reportingOwner)
        put(TrackId, track.id)
        put(SourceId, stream.mediaSourceId)
        put(PlaySession, stream.playSessionId)
        put(Transcoded, stream.transcoded)
        put(ArtId, track.artwork?.itemId)
        put(ArtTag, track.artwork?.tag)
    }
    val info = MediaInfo.Builder(entry.id)
        .setContentUrl(stream.url)
        .setContentType(stream.mimeType)
        .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
        .setMetadata(metadata)
        .setCustomData(data)
        .apply { if (track.durationMs > 0) setStreamDuration(track.durationMs) }
        .build()
    val item = MediaQueueItem.Builder(info).setAutoplay(true).build()
    val bytes = 512 + listOfNotNull(
        entry.id, stream.url, stream.mimeType, scope, reportingOwner, track.id, track.title, track.artist,
        track.album, metadata.images.firstOrNull()?.url?.toString(), stream.mediaSourceId,
        stream.playSessionId, track.artwork?.itemId, track.artwork?.tag,
    ).sumOf(::encodedStringBound)
    return CastMedia(item, entry.id, bytes, stream.transcoded)
}

private val secretLabel = Regex("(?i)(api[_-]?key|access[_-]?token|authorization|x-emby-token)[=:]")
private fun hasSecret(value: String): Boolean = secretLabel.containsMatchIn(value)
private fun String.safeLabel(): String? = takeUnless(::hasSecret)?.take(500)

private fun JSONObject.value(key: String): String? = optString(key).takeIf { it.isNotBlank() && it != "null" }
private val occurrenceId = Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")

internal class ObservedCastItem(
    val entry: QueueEntry,
    val owned: Boolean,
    val reportMedia: ReportMedia?,
    val reportingOwner: String? = null,
)

internal fun MediaInfo.observe(id: Int, account: Account?, scope: String?): ObservedCastItem {
    val data = customData
    val trackId = data?.value(TrackId)
    val owned = scope != null && account != null && data?.value(Scope) == scope &&
        trackId != null && occurrenceId.matches(contentId.orEmpty())
    val report = if (owned) {
        ReportMedia(data.value(SourceId), data.value(PlaySession), data.optBoolean(Transcoded))
    } else {
        null
    }
    val art = if (owned) {
        data.value(ArtId)?.let { ArtworkRef(it, data.value(ArtTag)) }
    } else {
        null
    }
    return ObservedCastItem(
        QueueEntry(
            id = if (owned) contentId.orEmpty() else "cast-$id",
            track = Track(
                id = trackId.takeIf { owned }.orEmpty(),
                title = metadata?.getString(CastMetadata.KEY_TITLE)?.safeLabel().orEmpty(),
                artist = metadata?.getString(CastMetadata.KEY_ARTIST)?.safeLabel(),
                album = metadata?.getString(CastMetadata.KEY_ALBUM_TITLE)?.safeLabel(),
                durationMs = streamDuration.coerceAtLeast(0),
                artwork = art,
                serverId = account?.serverId.takeIf { owned },
                source = report?.sourceId?.let { AudioSource(id = it) },
            ),
            receiverId = id,
        ),
        owned,
        report,
        data?.value(ReportingOwner).takeIf { owned },
    )
}

@OptIn(UnstableApi::class)
internal object CastSessionConverter : MediaItemConverter {
    override fun toMediaQueueItem(mediaItem: MediaItem): MediaQueueItem {
        // Framework clients are granted transport commands only. All queue writes use CastMedia.
        throw UnsupportedOperationException("Use Conductor queue commands")
    }

    override fun toMediaItem(mediaQueueItem: MediaQueueItem): MediaItem {
        val info = mediaQueueItem.media
        return MediaItem.Builder()
            .setMediaId("cast-${mediaQueueItem.itemId}")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(info?.metadata?.getString(CastMetadata.KEY_TITLE)?.safeLabel())
                    .setArtist(info?.metadata?.getString(CastMetadata.KEY_ARTIST)?.safeLabel())
                    .setAlbumTitle(info?.metadata?.getString(CastMetadata.KEY_ALBUM_TITLE)?.safeLabel())
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .build(),
            )
            .build()
    }
}
