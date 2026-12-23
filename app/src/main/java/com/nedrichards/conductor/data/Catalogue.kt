// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.data

import com.nedrichards.conductor.domain.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.operations.ArtistApi
import org.jellyfin.sdk.api.operations.GenreApi
import org.jellyfin.sdk.api.operations.InstantMixApi
import org.jellyfin.sdk.api.operations.LibraryApi
import org.jellyfin.sdk.api.operations.PlaylistApi
import org.jellyfin.sdk.api.operations.UserDataApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemDtoQueryResult
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.MediaType
import org.jellyfin.sdk.model.api.SortOrder
import java.util.UUID

private val trackFields = listOf(ItemFields.MEDIA_SOURCES, ItemFields.MEDIA_STREAMS)
private val primaryImage = listOf(ImageType.PRIMARY)
private val audioKinds = listOf(BaseItemKind.AUDIO)
private val musicKinds = audioKinds + BaseItemKind.MUSIC_ALBUM

internal suspend fun JellyfinSession.catalogue(
    kind: MusicKind,
    offset: Int,
    limit: Int,
    term: String? = null,
    parent: MusicItem? = null,
    sort: MusicSort = MusicSort.NAME,
    namePrefix: String? = null,
): Page<MusicItem> {
    parent?.let { requireServer(it.serverId) }
    val start = offset.coerceAtLeast(0)
    val size = limit.coerceIn(1, 100)
    val query = term?.takeIf(String::isNotBlank)
    val order = if (sort == MusicSort.NAME) SortOrder.ASCENDING else SortOrder.DESCENDING
    val sortBy = if (sort == MusicSort.RECENTLY_ADDED) ItemSortBy.DATE_CREATED else ItemSortBy.SORT_NAME
    val parentId = parent?.id?.let(::requireUuid)
    if (kind == MusicKind.GENRE) return genres(start, size, query, sortBy, order)

    val result = when (kind) {
        MusicKind.ARTIST -> artistResults(start, size, query, sortBy, order, namePrefix)
        else -> LibraryApi(api).getItems(
            userId = userId,
            parentId = when {
                kind == MusicKind.PLAYLIST -> null
                parent?.kind == MusicKind.ALBUM -> parentId
                else -> libraryId
            },
            recursive = parent?.kind != MusicKind.ALBUM,
            searchTerm = query,
            nameStartsWith = namePrefix,
            includeItemTypes = listOf(kind.wireKind()),
            mediaTypes = if (kind == MusicKind.PLAYLIST) listOf(MediaType.AUDIO) else emptyList(),
            startIndex = start,
            limit = size,
            fields = listOf(ItemFields.CHILD_COUNT, ItemFields.CAN_DELETE, ItemFields.SORT_NAME),
            sortBy = listOf(sortBy),
            sortOrder = listOf(order),
            enableUserData = true,
            enableImageTypes = primaryImage,
            genreIds = if (parent?.kind == MusicKind.GENRE) listOfNotNull(parentId) else emptyList(),
            artistIds = if (parent?.kind == MusicKind.ARTIST) listOfNotNull(parentId) else emptyList(),
        ).content
    }
    val typed = result.items.filter {
        it.type == kind.wireKind()
    }.filter { kind != MusicKind.PLAYLIST || it.mediaType == MediaType.AUDIO }
    val mapped = if (kind != MusicKind.PLAYLIST) {
        typed.map { it.musicItem(kind, account.serverId) }
    } else {
        coroutineScope {
            val concurrency = Semaphore(6)
            typed.map { dto ->
                async {
                    val canEdit = concurrency.withPermit { canEditPlaylist(dto.id) }
                    dto.musicItem(kind, account.serverId).copy(editable = canEdit)
                }
            }.awaitAll()
        }
    }
    return result.page(start, mapped)
}

@Suppress("DEPRECATION") // Artist enumeration scoped to music, including track-only artists.
private suspend fun JellyfinSession.artistResults(
    offset: Int,
    limit: Int,
    term: String?,
    sortBy: ItemSortBy,
    order: SortOrder,
    namePrefix: String?,
): BaseItemDtoQueryResult = ArtistApi(api).getArtists(
    startIndex = offset,
    limit = limit,
    searchTerm = term,
    nameStartsWith = namePrefix,
    parentId = libraryId,
    includeItemTypes = musicKinds,
    userId = userId,
    sortBy = listOf(sortBy),
    sortOrder = listOf(order),
    fields = listOf(ItemFields.SORT_NAME),
    enableUserData = true,
    enableImageTypes = primaryImage,
).content

internal suspend fun JellyfinSession.tracksFor(item: MusicItem, offset: Int, limit: Int): Page<Track> {
    requireServer(item.serverId)
    val id = requireUuid(item.id)
    val start = offset.coerceAtLeast(0)
    val size = limit.coerceIn(1, 100)
    if (item.kind == MusicKind.PLAYLIST) {
        val entries = playlistEntries(item.id, start, size)
        return Page(entries.items.map { it.track }, entries.nextOffset, entries.total)
    }
    val album = item.kind == MusicKind.ALBUM
    val result = LibraryApi(api).getItems(
        userId = userId,
        parentId = if (album) id else libraryId,
        recursive = !album,
        includeItemTypes = audioKinds,
        ids = if (item.kind == MusicKind.TRACK) listOf(id) else emptyList(),
        genreIds = if (item.kind == MusicKind.GENRE) listOf(id) else emptyList(),
        artistIds = if (item.kind == MusicKind.ARTIST) listOf(id) else emptyList(),
        startIndex = start,
        limit = size,
        fields = trackFields,
        enableUserData = true,
        enableImageTypes = primaryImage,
        sortBy = when (item.kind) {
            MusicKind.ALBUM -> listOf(ItemSortBy.PARENT_INDEX_NUMBER, ItemSortBy.INDEX_NUMBER)
            MusicKind.ARTIST -> listOf(ItemSortBy.PLAY_COUNT, ItemSortBy.SORT_NAME)
            else -> listOf(ItemSortBy.SORT_NAME)
        },
        sortOrder = if (item.kind == MusicKind.ARTIST) listOf(SortOrder.DESCENDING, SortOrder.ASCENDING)
            else listOf(SortOrder.ASCENDING),
    ).content
    return result.page(start, result.items.mapNotNull { it.track(account.serverId) })
}

internal suspend fun JellyfinSession.recentTracks(offset: Int, limit: Int): Page<MusicItem> =
    personalTracks(offset, limit, played = true)

internal suspend fun JellyfinSession.favouriteTracks(offset: Int, limit: Int): Page<MusicItem> =
    personalTracks(offset, limit, played = false)

private suspend fun JellyfinSession.personalTracks(offset: Int, limit: Int, played: Boolean): Page<MusicItem> {
    val start = offset.coerceAtLeast(0)
    val acceptedKinds = if (played) audioKinds else musicKinds + BaseItemKind.MUSIC_ARTIST
    val result = LibraryApi(api).getItems(
        userId = userId,
        parentId = libraryId,
        recursive = true,
        includeItemTypes = acceptedKinds,
        startIndex = start,
        limit = limit.coerceIn(1, 100),
        isPlayed = true.takeIf { played },
        isFavorite = true.takeUnless { played },
        sortBy = listOf(if (played) ItemSortBy.DATE_PLAYED else ItemSortBy.SORT_NAME),
        sortOrder = listOf(if (played) SortOrder.DESCENDING else SortOrder.ASCENDING),
        enableUserData = true,
        enableImageTypes = primaryImage,
    ).content
    return result.page(start, result.items.mapNotNull {
        val kind = when (it.type) {
            BaseItemKind.AUDIO -> MusicKind.TRACK
            BaseItemKind.MUSIC_ALBUM -> MusicKind.ALBUM
            BaseItemKind.MUSIC_ARTIST -> MusicKind.ARTIST
            else -> return@mapNotNull null
        }
        if (it.type in acceptedKinds) it.musicItem(kind, account.serverId) else null
    })
}

internal suspend fun JellyfinSession.mix(item: MusicItem, limit: Int): List<Track> {
    requireServer(item.serverId)
    val id = requireUuid(item.id)
    val size = limit.coerceIn(1, 100)
    val mix = InstantMixApi(api)
    val result = try {
        mix.getInstantMixFromItem(id, userId, size, fields = trackFields, enableUserData = true)
            .content
    } catch (error: InvalidStatusException) {
        if (error.status == 405 || error.status == 501) throw ConductorException(Issue.UNSUPPORTED)
        throw error
    }
    return result.items.mapNotNull { it.track(account.serverId) }
}

internal suspend fun JellyfinSession.setItemFavourite(item: MusicItem, favourite: Boolean) {
    requireServer(item.serverId)
    if (item.kind == MusicKind.GENRE || item.kind == MusicKind.PLAYLIST) throw ConductorException(Issue.UNSUPPORTED)
    val id = requireUuid(item.id)
    val userData = UserDataApi(api)
    if (favourite) userData.markFavoriteItem(id, userId) else userData.unmarkFavoriteItem(id, userId)
}

private suspend fun JellyfinSession.canEditPlaylist(id: UUID): Boolean = try {
    PlaylistApi(api).getPlaylistUser(id, userId).content.canEdit
} catch (error: InvalidStatusException) {
    if (error.status in listOf(403, 404, 405, 501)) false else throw error
}

internal fun <T> BaseItemDtoQueryResult.page(offset: Int, mapped: List<T>): Page<T> =
    Page(mapped, (offset + items.size).takeIf { items.isNotEmpty() && it < totalRecordCount }, totalRecordCount)

private fun MusicKind.wireKind(): BaseItemKind = when (this) {
    MusicKind.TRACK -> BaseItemKind.AUDIO
    MusicKind.ALBUM -> BaseItemKind.MUSIC_ALBUM
    MusicKind.ARTIST -> BaseItemKind.MUSIC_ARTIST
    MusicKind.GENRE -> BaseItemKind.MUSIC_GENRE
    MusicKind.PLAYLIST -> BaseItemKind.PLAYLIST
}

private fun BaseItemDto.artwork(): ArtworkRef? =
    imageTags?.get(ImageType.PRIMARY)?.let { ArtworkRef(id.toString(), it) }
        ?: albumId?.let { album -> albumPrimaryImageTag?.let { ArtworkRef(album.toString(), it) } }
        ?: parentPrimaryImageItemId?.let { parent -> parentPrimaryImageTag?.let { ArtworkRef(parent.toString(), it) } }

private fun BaseItemDto.musicItem(kind: MusicKind, server: String): MusicItem =
    MusicItem(
        id = id.toString(),
        title = name.orEmpty(),
        kind = kind,
        subtitle = when (kind) {
            MusicKind.TRACK -> artists.orEmpty().joinToString(", ").ifBlank { album }
            MusicKind.ALBUM -> albumArtist ?: artists.orEmpty().joinToString(", ").ifBlank { null }
            else -> null
        },
        artwork = artwork(),
        favourite = userData?.isFavorite == true,
        count = childCount ?: songCount,
        sortName = sortName,
        serverId = server,
    )

internal fun BaseItemDto.track(server: String): Track? {
    if (type != BaseItemKind.AUDIO) return null
    val source = mediaSources.orEmpty().firstOrNull { !it.isRemote }
    val audio = (source?.mediaStreams ?: mediaStreams).orEmpty().firstOrNull { it.type == MediaStreamType.AUDIO }
    return Track(
        id = id.toString(),
        title = name.orEmpty(),
        artist = artists.orEmpty().joinToString(", ").ifBlank { albumArtist },
        album = album,
        durationMs = (runTimeTicks ?: 0L).coerceAtLeast(0L) / 10_000L,
        discNumber = parentIndexNumber,
        trackNumber = indexNumber,
        artwork = artwork(),
        favourite = userData?.isFavorite == true,
        source = source?.let {
            AudioSource(it.id, it.container, audio?.codec, audio?.bitRate ?: it.bitrate,
                audio?.sampleRate, audio?.channels, audio?.bitDepth)
        },
        serverId = server,
    )
}

private suspend fun JellyfinSession.genres(
    offset: Int,
    limit: Int,
    term: String?,
    sortBy: ItemSortBy,
    order: SortOrder,
): Page<MusicItem> {
    val parents = libraryId?.let(::listOf) ?: account.libraries.map { requireUuid(it.id) }
    val genres = GenreApi(api)
    suspend fun page(parentId: UUID, start: Int, size: Int): BaseItemDtoQueryResult = genres.getGenres(
        startIndex = start,
        limit = size,
        searchTerm = term,
        // Jellyfin 12.4 only selects the music genre index for a music-folder parent.
        parentId = parentId,
        includeItemTypes = audioKinds,
        userId = userId,
        fields = listOf(ItemFields.DATE_CREATED, ItemFields.SORT_NAME),
        sortBy = listOf(sortBy),
        sortOrder = listOf(order),
        enableImageTypes = primaryImage,
    ).content

    fun BaseItemDto.toMusicGenre() = musicItem(MusicKind.GENRE, account.serverId)

    if (parents.isEmpty()) return Page(emptyList(), total = 0)
    if (parents.size == 1) {
        val result = page(parents.single(), offset, limit)
        return result.page(offset, result.items.map { it.toMusicGenre() })
    }

    // Without a selected library there is no server-side combined music genre
    // index. Merge short ordered pages and only fetch more from exhausted sources.
    val cursors = parents.map(::GenreCursor)
    val compare = when (sortBy) {
        ItemSortBy.DATE_CREATED -> compareBy<BaseItemDto> { it.dateCreated }
        else -> compareBy(String.CASE_INSENSITIVE_ORDER) { item: BaseItemDto -> item.sortName ?: item.name.orEmpty() }
    }.let { if (order == SortOrder.DESCENDING) it.reversed() else it }
    val seen = mutableSetOf<UUID>()
    val selected = mutableListOf<MusicItem>()
    while (true) {
        coroutineScope {
            cursors.filter { !it.complete && it.items.isEmpty() }.map { cursor ->
                async {
                    val next = page(cursor.parent, cursor.offset, limit)
                    cursor.items.addAll(next.items)
                    cursor.offset += next.items.size
                    cursor.complete = next.items.isEmpty() || cursor.offset >= next.totalRecordCount
                }
            }.awaitAll()
        }
        val cursor = cursors.filter { it.items.isNotEmpty() }
            .minWithOrNull { a, b -> compare.compare(a.items.first(), b.items.first()) } ?: break
        val dto = cursor.items.removeFirst()
        if (!seen.add(dto.id)) continue
        if (seen.size <= offset) continue
        if (selected.size == limit) return Page(selected, offset + limit)
        selected += dto.toMusicGenre()
    }
    return Page(selected, total = seen.size)
}

private class GenreCursor(val parent: UUID) {
    val items = ArrayDeque<BaseItemDto>()
    var offset = 0
    var complete = false
}
