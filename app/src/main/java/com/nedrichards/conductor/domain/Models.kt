// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.domain

data class ArtworkRef(val itemId: String, val tag: String? = null)

enum class MusicKind { TRACK, ALBUM, ARTIST, GENRE, PLAYLIST }
enum class MusicSort { NAME, NAME_DESCENDING, RECENTLY_ADDED }

data class MusicItem(
    val id: String,
    val title: String,
    val kind: MusicKind,
    val subtitle: String? = null,
    val artwork: ArtworkRef? = null,
    val favourite: Boolean = false,
    val count: Int? = null,
    val editable: Boolean = false,
    val serverId: String? = null,
    val sortName: String? = null,
)

data class Track(
    val id: String,
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    val durationMs: Long = 0,
    val discNumber: Int? = null,
    val trackNumber: Int? = null,
    val artwork: ArtworkRef? = null,
    val favourite: Boolean = false,
    val source: AudioSource? = null,
    val serverId: String? = null,
)

data class AudioSource(
    val id: String? = null,
    val container: String? = null,
    val codec: String? = null,
    val bitrate: Int? = null,
    val sampleRate: Int? = null,
    val channels: Int? = null,
    val bitDepth: Int? = null,
)

data class PlaylistEntry(val id: String, val track: Track)

data class Page<T>(val items: List<T>, val nextOffset: Int? = null, val total: Int? = null)

data class MusicLibrary(val id: String, val name: String)

data class Account(
    val serverId: String,
    val serverName: String,
    val serverUrl: String,
    val username: String,
    val userId: String,
    val castUrl: String? = null,
    val allowHttp: Boolean = false,
    val allowCastToken: Boolean = false,
    val libraries: List<MusicLibrary> = emptyList(),
    val libraryId: String? = null,
)

sealed interface AccountState {
    data object Loading : AccountState
    data object SignedOut : AccountState
    data object Expired : AccountState
    data class SignedIn(val account: Account) : AccountState
}

class LoginRequest(
    val serverUrl: String,
    val username: String,
    val password: String,
    val allowHttp: Boolean,
    val allowCastToken: Boolean,
    val castUrl: String? = null,
) {
    override fun toString(): String = "LoginRequest([redacted])"
}

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class PlaybackFormat { AUTO, MP3 }

data class Preferences(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColour: Boolean = true,
    val format: PlaybackFormat = PlaybackFormat.AUTO,
    val recentSearches: List<String> = emptyList(),
    val lastRouteName: String? = null,
)

enum class Issue {
    INVALID_ADDRESS, HTTP_CONSENT_REQUIRED, CAST_CONSENT_REQUIRED, NETWORK_PERMISSION,
    NETWORK, SPEAKER_SERVER_UNREACHABLE, INVALID_SERVER_RESPONSE, AUTHENTICATION, EXPIRED, FORBIDDEN, NOT_FOUND, WRONG_SERVER,
    NO_MUSIC_LIBRARY, UNSUPPORTED, CAST_UNAVAILABLE, CAST_CONNECTION_FAILED, NO_ROUTE, ROUTE_CHANGED,
    QUEUE_CHANGED, QUEUE_PARTIAL, QUEUE_LIMIT, AMBIGUOUS_PLAYLIST_ENTRY, COLLECTION_CHANGED, PLAYLIST_PARTIAL, PLAYBACK, STREAM, TIMEOUT, UNKNOWN,
}

class ConductorException(val issue: Issue) : Exception(issue.name)

data class QueueEntry(val id: String, val track: Track, val receiverId: Int? = null)

enum class RouteKind { NONE, LOCAL, CONNECTING, CAST, SUSPENDED }
enum class QueueOperation { PREPARING, WAITING, ADDING, RECONCILING }
enum class PlayStatus { IDLE, BUFFERING, PAUSED, PLAYING, ENDED }
enum class RepeatMode { OFF, ALL, ONE }

data class PlaybackState(
    val route: RouteKind = RouteKind.NONE,
    val routeName: String? = null,
    val routeEpoch: Long = 0,
    val castAvailable: Boolean = false,
    val queue: List<QueueEntry> = emptyList(),
    val totalQueueSize: Int? = null,
    val queueComplete: Boolean = true,
    val queueEditable: Boolean = true,
    val current: QueueEntry? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val status: PlayStatus = PlayStatus.IDLE,
    val repeat: RepeatMode = RepeatMode.OFF,
    val shuffle: Boolean = false,
    val volume: Float? = null,
    val muted: Boolean? = null,
    val canSeek: Boolean = false,
    val canPlay: Boolean = false,
    val canTransferToCast: Boolean = false,
    val canPrevious: Boolean = false,
    val canNext: Boolean = false,
    val pending: Boolean = false,
    val operation: QueueOperation? = null,
    val issue: Issue? = null,
    val canResumeQueue: Boolean = false,
)

enum class StreamRoute { LOCAL, CAST }

internal class StreamDescriptor(
    val url: String,
    val mimeType: String,
    val headers: Map<String, String> = emptyMap(),
    val artworkUrl: String? = null,
    val mediaSourceId: String? = null,
    val playSessionId: String? = null,
    val transcoded: Boolean = false,
) {
    override fun toString(): String = "StreamDescriptor([redacted])"
}

internal enum class ReportKind { START, PROGRESS, PAUSE, SEEK, STOP }

internal data class PlaybackReport(
    val kind: ReportKind,
    val trackId: String,
    val positionMs: Long,
    val paused: Boolean,
    val route: StreamRoute,
    val mediaSourceId: String? = null,
    val playSessionId: String? = null,
    val transcoded: Boolean = false,
)
