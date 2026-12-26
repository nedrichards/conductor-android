// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.domain

import kotlinx.coroutines.flow.StateFlow

interface AccountRepository {
    val state: StateFlow<AccountState>
    suspend fun signIn(request: LoginRequest)
    suspend fun selectLibrary(id: String?)
    suspend fun setCastEndpoint(url: String?, allowHttp: Boolean, allowCastToken: Boolean)
    suspend fun allowCasting(expected: Account)
    suspend fun checkConnection()
    suspend fun signOut(revoke: Boolean)
}

interface LibraryRepository {
    suspend fun search(query: String, kind: MusicKind, offset: Int = 0, limit: Int = 30): Page<MusicItem>
    suspend fun browse(
        kind: MusicKind,
        offset: Int = 0,
        limit: Int = 40,
        parent: MusicItem? = null,
        sort: MusicSort = MusicSort.NAME,
        namePrefix: String? = null,
        searchTerm: String? = null,
    ): Page<MusicItem>
    suspend fun tracks(item: MusicItem, offset: Int = 0, limit: Int = 100): Page<Track>
    suspend fun recent(offset: Int = 0, limit: Int = 20): Page<MusicItem>
    suspend fun favourites(offset: Int = 0, limit: Int = 40): Page<MusicItem>
    suspend fun instantMix(item: MusicItem, limit: Int = 50): List<Track>
    suspend fun setFavourite(item: MusicItem, favourite: Boolean)
}

interface PlaylistRepository {
    suspend fun canEdit(item: MusicItem): Boolean = item.editable
    suspend fun playlists(offset: Int = 0, limit: Int = 40): Page<MusicItem>
    suspend fun entries(playlistId: String, offset: Int = 0, limit: Int = 100): Page<PlaylistEntry>
    suspend fun create(name: String, trackIds: List<String> = emptyList()): String
    suspend fun rename(playlistId: String, name: String)
    suspend fun add(playlistId: String, trackIds: List<String>)
    suspend fun remove(playlistId: String, entryId: String)
    suspend fun move(playlistId: String, entryId: String, toIndex: Int)
    suspend fun moveToEnd(playlistId: String, entryId: String)
    suspend fun delete(playlistId: String)
}

interface SettingsRepository {
    val preferences: StateFlow<Preferences>
    suspend fun setTheme(theme: ThemeMode)
    suspend fun setDynamicColour(enabled: Boolean)
    suspend fun setFormat(format: PlaybackFormat)
    suspend fun recordSearch(query: String)
    suspend fun clearSearches()
    suspend fun clearArtworkCache()
    suspend fun rememberRoute(name: String)
}

interface PlaybackController {
    val state: StateFlow<PlaybackState>
    fun snapshot(): PlaybackState = state.value
    suspend fun selectPhone(transfer: Boolean = false)
    suspend fun transferToCast()
    suspend fun disconnectCast(stop: Boolean)
    suspend fun play(
        tracks: List<Track>,
        startIndex: Int = 0,
        shuffle: Boolean = false,
        replaceConfirmed: Boolean = false,
        expectedRouteEpoch: Long? = null,
    )
    suspend fun enqueue(tracks: List<Track>, next: Boolean = false, expectedRouteEpoch: Long? = null)
    suspend fun togglePlay(expectedRouteEpoch: Long? = null)
    suspend fun previous()
    suspend fun next()
    suspend fun seek(positionMs: Long)
    suspend fun jump(entryId: String)
    suspend fun move(entryId: String, toIndex: Int)
    suspend fun remove(entryId: String)
    suspend fun clearUpcoming()
    suspend fun setRepeat(mode: RepeatMode)
    suspend fun setShuffle(enabled: Boolean)
    suspend fun setVolume(volume: Float)
    suspend fun setMuted(muted: Boolean)
    suspend fun resumeQueue()
}

internal interface StreamResolver {
    suspend fun resolve(track: Track, route: StreamRoute, format: PlaybackFormat): StreamDescriptor
}

internal fun interface PlaybackReporter {
    suspend fun report(event: PlaybackReport)
}
