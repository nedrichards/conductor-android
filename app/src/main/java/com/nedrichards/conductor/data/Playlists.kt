// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.data

import com.nedrichards.conductor.domain.ConductorException
import com.nedrichards.conductor.domain.Issue
import com.nedrichards.conductor.domain.Page
import com.nedrichards.conductor.domain.PlaylistEntry
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.operations.LibraryApi
import org.jellyfin.sdk.api.operations.PlaylistApi
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CreatePlaylistDto
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.MediaType
import org.jellyfin.sdk.model.api.UpdatePlaylistDto
import java.util.UUID

internal suspend fun JellyfinSession.playlistEntries(
    playlistId: String,
    offset: Int,
    limit: Int,
): Page<PlaylistEntry> {
    val start = offset.coerceAtLeast(0)
    val result = PlaylistApi(api).getPlaylistItems(
        playlistId = requireUuid(playlistId),
        userId = userId,
        startIndex = start,
        limit = limit.coerceIn(1, 100),
        fields = listOf(ItemFields.MEDIA_SOURCES, ItemFields.MEDIA_STREAMS),
        enableImages = true,
        enableUserData = true,
        enableImageTypes = listOf(ImageType.PRIMARY),
    ).content
    val entries = result.items.map { item ->
        val track = item.track(account.serverId) ?: throw ConductorException(Issue.UNSUPPORTED)
        val entry = item.playlistItemId?.takeIf(String::isNotBlank) ?: throw ConductorException(Issue.UNSUPPORTED)
        PlaylistEntry(entry, track)
    }
    return result.page(start, entries)
}

internal suspend fun JellyfinSession.createMusicPlaylist(name: String, trackIds: List<String>): String {
    return PlaylistApi(api).createPlaylist(CreatePlaylistDto(
        name = playlistName(name),
        ids = trackIds.map(::requireUuid),
        userId = userId,
        mediaType = MediaType.AUDIO,
        users = emptyList(),
        isPublic = false,
    )).content.id.also { requireUuid(it) }
}

internal suspend fun JellyfinSession.renamePlaylist(playlistId: String, name: String) {
    PlaylistApi(api).updatePlaylist(requireUuid(playlistId), UpdatePlaylistDto(name = playlistName(name)))
}

internal suspend fun JellyfinSession.addPlaylistTracks(playlistId: String, trackIds: List<String>) {
    val id = requireUuid(playlistId)
    val tracks = trackIds.map(::requireUuid)
    // IDs are sent in the query. Keep each request comfortably below the default
    // request line limit and never replay a mutation after an uncertain result.
    var confirmed = 0
    tracks.chunked(80).forEach { chunk ->
        try {
            PlaylistApi(api).addItemToPlaylist(id, ids = chunk, userId = userId)
            confirmed += chunk.size
        } catch (error: Exception) {
            if (confirmed == 0 || error is kotlinx.coroutines.CancellationException ||
                error is InvalidStatusException && error.status == 401
            ) throw error
            throw ConductorException(Issue.PLAYLIST_PARTIAL)
        }
    }
}

internal suspend fun JellyfinSession.removePlaylistEntry(playlistId: String, entryId: String) {
    val id = requireUuid(playlistId)
    val entry = entryKey(entryId)
    requireUniqueEntry(id, entry)
    PlaylistApi(api).removeItemFromPlaylist(id.toString(), listOf(entry))
}

internal suspend fun JellyfinSession.movePlaylistEntry(playlistId: String, entryId: String, toIndex: Int?) {
    val id = requireUuid(playlistId)
    val entry = entryKey(entryId)
    val size = requireUniqueEntry(id, entry)
    val destination = toIndex ?: (size - 1)
    if (destination !in 0 until size) {
        throw ConductorException(Issue.NOT_FOUND)
    }
    PlaylistApi(api).moveItem(id.toString(), entry, destination)
}

// Jellyfin 12.4 uses the linked track ID as the playlist item ID. Removing
// that ID deletes every match and moving it acts on the first match. Read
// all visible entries before either write, including entries beyond the UI page.
private suspend fun JellyfinSession.requireUniqueEntry(playlistId: UUID, entryId: String): Int {
    val playlists = PlaylistApi(api)
    var offset = 0
    var matches = 0
    var expectedTotal: Int? = null
    do {
        val page = playlists.getPlaylistItems(
            playlistId,
            userId,
            startIndex = offset,
            limit = 100,
            enableImages = false,
            enableUserData = false,
        ).content
        if ((expectedTotal != null && page.totalRecordCount != expectedTotal) ||
            (offset < page.totalRecordCount && page.items.isEmpty())
        ) throw ConductorException(Issue.QUEUE_CHANGED)
        expectedTotal = page.totalRecordCount
        matches += page.items.count { it.playlistItemId.equals(entryId, ignoreCase = true) }
        if (matches > 1) throw ConductorException(Issue.AMBIGUOUS_PLAYLIST_ENTRY)
        offset += page.items.size
    } while (offset < expectedTotal)
    if (matches != 1) throw ConductorException(Issue.NOT_FOUND)
    return offset
}

internal suspend fun JellyfinSession.deletePlaylist(playlistId: String) {
    val id = requireUuid(playlistId)
    // Jellyfin exposes deletion through the generic library operation.
    // Recheck the actual item type and the owner-only permissions endpoint.
    val library = LibraryApi(api)
    val playlist = library.getItem(id, userId).content
    if (playlist.type != BaseItemKind.PLAYLIST || playlist.mediaType != MediaType.AUDIO) {
        throw ConductorException(Issue.FORBIDDEN)
    }
    PlaylistApi(api).getPlaylistUsers(id)
    try {
        library.deleteItem(id)
    } catch (error: InvalidStatusException) {
        if (error.status == 401) throw ConductorException(Issue.FORBIDDEN)
        throw error
    }
}

private fun playlistName(name: String): String =
    name.trim().takeIf { it.isNotEmpty() && it.length <= 250 } ?: throw ConductorException(Issue.UNSUPPORTED)

private fun entryKey(id: String): String =
    id.takeIf { it.isNotBlank() && it.length <= 128 && it.all { ch -> ch.isLetterOrDigit() || ch == '-' || ch == '_' } }
        ?: throw ConductorException(Issue.NOT_FOUND)
