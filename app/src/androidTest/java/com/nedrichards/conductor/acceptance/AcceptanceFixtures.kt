// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.

package com.nedrichards.conductor.acceptance

import com.nedrichards.conductor.domain.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal val fixtureAccount = Account(
    serverId = "fixture-server",
    serverName = "Music test fixture",
    serverUrl = "https://music.invalid",
    username = "test-listener",
    userId = "fixture-user",
    libraries = listOf(MusicLibrary("fixture-library", "Music")),
)

internal val fixtureTrack = Track(
    id = "track-1",
    title = "Glass Harbour",
    artist = "Fixture Ensemble",
    durationMs = 180_000,
    serverId = fixtureAccount.serverId,
)

internal val fixtureAlbum = MusicItem("album-1", "Zebra Crossing", MusicKind.ALBUM)
internal val fixtureArtist = MusicItem("artist-1", "Quiet Harbour", MusicKind.ARTIST)

internal class FixtureServer(
    initialAccount: AccountState = AccountState.SignedOut,
    private val extraMusic: List<MusicItem> = emptyList(),
    initialPlaylist: List<PlaylistEntry> = emptyList(),
) :
    AccountRepository, LibraryRepository, PlaylistRepository, SettingsRepository {
    override val state = MutableStateFlow(initialAccount)
    override val preferences = MutableStateFlow(Preferences())
    var alphabetProbes = 0
        private set
    val playlistEntries = initialPlaylist.toMutableList()
    val createdPlaylists = mutableListOf<Pair<String, List<String>>>()
    var trackResponse: CompletableDeferred<Unit>? = null
    private val song = MusicItem(
        id = fixtureTrack.id,
        title = fixtureTrack.title,
        kind = MusicKind.TRACK,
        subtitle = fixtureTrack.artist,
        serverId = fixtureAccount.serverId,
    )

    override suspend fun signIn(request: LoginRequest) {
        if (request.username != fixtureAccount.username || request.password != "fixture-password") {
            throw ConductorException(Issue.AUTHENTICATION)
        }
        state.value = AccountState.SignedIn(fixtureAccount)
    }

    override suspend fun selectLibrary(id: String?) {
        state.value = AccountState.SignedIn(fixtureAccount.copy(libraryId = id))
    }

    override suspend fun setCastEndpoint(url: String?, allowHttp: Boolean, allowCastToken: Boolean) {
        state.value = AccountState.SignedIn(fixtureAccount.copy(
            castUrl = url,
            allowHttp = allowHttp,
            allowCastToken = allowCastToken,
        ))
    }

    override suspend fun allowCasting(expected: Account) {
        check(state.value == AccountState.SignedIn(expected))
        state.value = AccountState.SignedIn(expected.copy(allowCastToken = true))
    }

    override suspend fun checkConnection() = Unit

    override suspend fun signOut(revoke: Boolean) {
        state.value = AccountState.SignedOut
    }

    override suspend fun search(query: String, kind: MusicKind, offset: Int, limit: Int): Page<MusicItem> {
        return if (offset == 0 && kind == song.kind && song.title.contains(query, ignoreCase = true)) {
            Page(listOf(song))
        } else {
            Page(emptyList())
        }
    }

    override suspend fun browse(
        kind: MusicKind,
        offset: Int,
        limit: Int,
        parent: MusicItem?,
        sort: MusicSort,
        namePrefix: String?,
        searchTerm: String?,
    ): Page<MusicItem> {
        if (limit != 40) alphabetProbes++
        val items = (listOf(song, fixtureAlbum, fixtureArtist, MusicItem("album-2", "After Hours", MusicKind.ALBUM)) +
            extraMusic).filter {
            it.kind == kind &&
                (namePrefix == null || it.title.startsWith(namePrefix, ignoreCase = true)) &&
                (searchTerm == null || it.title.contains(searchTerm, ignoreCase = true))
        }
        val sorted = items.sortedBy { (it.sortName ?: it.title).lowercase() }
            .let { if (sort == MusicSort.NAME_DESCENDING) it.reversed() else it }
        return Page(sorted.drop(offset).take(limit), (offset + limit).takeIf { it < sorted.size }, sorted.size)
    }

    override suspend fun tracks(item: MusicItem, offset: Int, limit: Int): Page<Track> {
        trackResponse?.await()
        return if (item.id == song.id && offset == 0) Page(listOf(fixtureTrack)) else Page(emptyList())
    }

    override suspend fun recent(offset: Int, limit: Int): Page<MusicItem> = Page(emptyList())
    override suspend fun favourites(offset: Int, limit: Int): Page<MusicItem> = Page(emptyList())
    override suspend fun instantMix(item: MusicItem, limit: Int) = listOf(fixtureTrack)
    override suspend fun setFavourite(item: MusicItem, favourite: Boolean): Unit = unexpectedCall()
    override suspend fun playlists(offset: Int, limit: Int): Page<MusicItem> =
        if (playlistEntries.isNotEmpty() && offset == 0) {
            Page(listOf(MusicItem("fixture-playlist", "Test playlist", MusicKind.PLAYLIST, editable = true)))
        } else Page(emptyList())

    override suspend fun entries(playlistId: String, offset: Int, limit: Int): Page<PlaylistEntry> = Page(
        playlistEntries.drop(offset).take(limit),
        (offset + limit).takeIf { it < playlistEntries.size },
        playlistEntries.size,
    )
    override suspend fun create(name: String, trackIds: List<String>): String {
        createdPlaylists.add(name to trackIds.toList())
        return "playlist-${createdPlaylists.size}"
    }
    override suspend fun rename(playlistId: String, name: String): Unit = unexpectedCall()
    override suspend fun add(playlistId: String, trackIds: List<String>): Unit = unexpectedCall()
    override suspend fun remove(playlistId: String, entryId: String): Unit = unexpectedCall()
    override suspend fun move(playlistId: String, entryId: String, toIndex: Int) {
        val from = playlistEntries.indexOfFirst { it.id == entryId }
        playlistEntries.add(toIndex, playlistEntries.removeAt(from))
    }
    override suspend fun moveToEnd(playlistId: String, entryId: String) =
        move(playlistId, entryId, playlistEntries.lastIndex)

    override suspend fun delete(playlistId: String): Unit = unexpectedCall()

    override suspend fun setTheme(theme: ThemeMode) = preferences.update { it.copy(theme = theme) }
    override suspend fun setDynamicColour(enabled: Boolean) = preferences.update { it.copy(dynamicColour = enabled) }
    override suspend fun setFormat(format: PlaybackFormat) = preferences.update { it.copy(format = format) }
    override suspend fun recordSearch(query: String) = preferences.update {
        it.copy(recentSearches = (listOf(query) + it.recentSearches).distinct())
    }
    override suspend fun clearSearches() = preferences.update { it.copy(recentSearches = emptyList()) }
    override suspend fun clearArtworkCache() = Unit
    override suspend fun rememberRoute(name: String) = preferences.update { it.copy(lastRouteName = name) }
}

internal class FixturePlayback : PlaybackController {
    override val state = MutableStateFlow(PlaybackState(castAvailable = true))
    val commands = mutableListOf<String>()

    fun replaceReceiverState(entries: List<QueueEntry>, current: QueueEntry?) {
        state.value = PlaybackState(
            route = RouteKind.CAST,
            routeName = "Fixture speaker",
            routeEpoch = state.value.routeEpoch + 1,
            castAvailable = true,
            queue = entries,
            totalQueueSize = entries.size,
            current = current,
            durationMs = current?.track?.durationMs ?: 0,
            status = if (current == null) PlayStatus.IDLE else PlayStatus.PLAYING,
            canSeek = current != null,
        )
    }

    fun suspendReceiver() = state.update { it.copy(route = RouteKind.SUSPENDED) }

    override suspend fun selectPhone(transfer: Boolean) {
        commands.add("phone")
        state.update { it.copy(route = RouteKind.LOCAL, routeName = "This phone", routeEpoch = it.routeEpoch + 1) }
    }

    override suspend fun play(
        tracks: List<Track>,
        startIndex: Int,
        shuffle: Boolean,
        replaceConfirmed: Boolean,
        expectedRouteEpoch: Long?,
    ) {
        check(state.value.route == RouteKind.LOCAL || state.value.route == RouteKind.CAST)
        check(expectedRouteEpoch == state.value.routeEpoch)
        commands.add("play")
        val queue = tracks.mapIndexed { index, track -> QueueEntry("started-$index", track) }
        state.update { it.copy(queue = queue, current = queue[startIndex], status = PlayStatus.PLAYING) }
    }

    override suspend fun remove(entryId: String) {
        commands.add("remove:$entryId")
        state.update { old ->
            val retained = old.queue.filterNot { it.id == entryId }
            old.copy(queue = retained, totalQueueSize = retained.size)
        }
    }

    override suspend fun transferToCast(): Unit = unexpectedCall()
    override suspend fun disconnectCast(stop: Boolean): Unit = unexpectedCall()
    override suspend fun enqueue(tracks: List<Track>, next: Boolean, expectedRouteEpoch: Long?): Unit = unexpectedCall()
    override suspend fun togglePlay(expectedRouteEpoch: Long?): Unit = unexpectedCall()
    override suspend fun previous(): Unit = unexpectedCall()
    override suspend fun next(): Unit = unexpectedCall()
    override suspend fun seek(positionMs: Long): Unit = unexpectedCall()
    override suspend fun jump(entryId: String): Unit = unexpectedCall()
    override suspend fun move(entryId: String, toIndex: Int) {
        state.update { previous ->
            val queue = previous.queue.toMutableList()
            val index = queue.indexOfFirst { it.id == entryId }
            queue.add(toIndex, queue.removeAt(index))
            previous.copy(queue = queue)
        }
    }
    override suspend fun clearUpcoming(): Unit = unexpectedCall()
    override suspend fun setRepeat(mode: RepeatMode): Unit = unexpectedCall()
    override suspend fun setShuffle(enabled: Boolean): Unit = unexpectedCall()
    override suspend fun setVolume(volume: Float): Unit = unexpectedCall()
    override suspend fun setMuted(muted: Boolean): Unit = unexpectedCall()
    override suspend fun resumeQueue(): Unit = unexpectedCall()
}

private fun unexpectedCall(): Nothing = error("Unexpected command in the acceptance journey")
