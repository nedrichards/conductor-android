// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.

@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.nedrichards.conductor.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nedrichards.conductor.R
import com.nedrichards.conductor.domain.ArtworkRef
import com.nedrichards.conductor.domain.ConductorException
import com.nedrichards.conductor.domain.Issue
import com.nedrichards.conductor.domain.MusicItem
import com.nedrichards.conductor.domain.MusicKind
import com.nedrichards.conductor.domain.Page
import com.nedrichards.conductor.domain.Track
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

internal typealias ArtworkSlot = @Composable (ArtworkRef, Modifier) -> Unit

internal fun Issue.label(): Int = when (this) {
    Issue.INVALID_ADDRESS -> R.string.issue_invalid_address
    Issue.HTTP_CONSENT_REQUIRED -> R.string.issue_http
    Issue.CAST_CONSENT_REQUIRED -> R.string.issue_cast_consent
    Issue.NETWORK_PERMISSION -> R.string.issue_permission
    Issue.NETWORK -> R.string.issue_network
    Issue.SPEAKER_SERVER_UNREACHABLE -> R.string.issue_speaker_server_unreachable
    Issue.INVALID_SERVER_RESPONSE -> R.string.issue_invalid_server_response
    Issue.AUTHENTICATION -> R.string.issue_auth
    Issue.EXPIRED -> R.string.issue_expired
    Issue.FORBIDDEN -> R.string.issue_forbidden
    Issue.NOT_FOUND -> R.string.issue_not_found
    Issue.WRONG_SERVER -> R.string.issue_wrong_server
    Issue.NO_MUSIC_LIBRARY -> R.string.issue_no_library
    Issue.UNSUPPORTED -> R.string.issue_unsupported
    Issue.CAST_UNAVAILABLE -> R.string.device_unavailable
    Issue.CAST_CONNECTION_FAILED -> R.string.issue_cast_connection
    Issue.NO_ROUTE -> R.string.issue_no_route
    Issue.ROUTE_CHANGED -> R.string.issue_route_changed
    Issue.QUEUE_CHANGED -> R.string.issue_queue_changed
    Issue.QUEUE_PARTIAL -> R.string.issue_queue_partial
    Issue.QUEUE_LIMIT -> R.string.issue_queue_limit
    Issue.AMBIGUOUS_PLAYLIST_ENTRY -> R.string.issue_ambiguous_playlist_entry
    Issue.COLLECTION_CHANGED -> R.string.collection_changed
    Issue.PLAYLIST_PARTIAL -> R.string.playlist_partial
    Issue.PLAYBACK -> R.string.issue_playback
    Issue.STREAM -> R.string.issue_stream
    Issue.TIMEOUT -> R.string.issue_timeout
    Issue.UNKNOWN -> R.string.issue_unknown
}

internal fun Exception.issue(): Issue = (this as? ConductorException)?.issue ?: Issue.UNKNOWN

internal fun MusicKind.label(): Int = when (this) {
    MusicKind.TRACK -> R.string.tracks
    MusicKind.ALBUM -> R.string.albums
    MusicKind.ARTIST -> R.string.artists
    MusicKind.GENRE -> R.string.genres
    MusicKind.PLAYLIST -> R.string.playlists
}

internal fun Track.musicItem() = MusicItem(id, title, MusicKind.TRACK, artist, artwork, favourite, serverId = serverId)

internal fun Long.clockText(): String {
    val seconds = coerceAtLeast(0) / 1000
    return if (seconds >= 3600) {
        String.format(Locale.getDefault(), "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    } else {
        String.format(Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60)
    }
}

internal data class MenuAction(@StringRes val label: Int, val tag: String? = null, val run: () -> Unit)

@Composable
internal fun ActionsMenu(title: String, actions: List<MenuAction>, tag: String? = null) {
    if (actions.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { expanded = true },
            modifier = if (tag == null) Modifier else Modifier.testTag(tag),
        ) {
            Icon(Icons.Filled.MoreVert, stringResource(R.string.more_for, title))
        }
        DropdownMenu(expanded, { expanded = false }) {
            actions.forEach { action ->
                DropdownMenuItem(
                    text = { Text(stringResource(action.label)) },
                    onClick = {
                        expanded = false
                        action.run()
                    },
                    modifier = action.tag?.let { Modifier.testTag(it) } ?: Modifier,
                )
            }
        }
    }
}

@Composable
internal fun Art(ref: ArtworkRef?, artwork: ArtworkSlot, modifier: Modifier, large: Boolean = false) {
    Box(
        modifier.clip(RoundedCornerShape(if (large) 16.dp else 8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Filled.MusicNote,
            contentDescription = null,
            modifier = Modifier.size(if (large) 56.dp else 22.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (ref != null) artwork(ref, Modifier.matchParentSize())
    }
}

@Composable
internal fun Heading(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        modifier = modifier.semantics { heading() }.padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

@Composable
internal fun Message(title: String, detail: String? = null) {
    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
internal fun Loading() {
    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(24.dp))
    }
}

@Composable
internal fun ErrorNotice(issue: Issue, retry: (() -> Unit)? = null) {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(issue.label()),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (retry != null) TextButton(onClick = retry) { Text(stringResource(R.string.retry)) }
    }
}

@Composable
internal fun MediaRow(
    title: String,
    subtitle: String?,
    art: ArtworkRef?,
    artwork: ArtworkSlot,
    onOpen: (() -> Unit)?,
    actions: List<MenuAction>,
    modifier: Modifier = Modifier,
    end: @Composable () -> Unit = {},
) {
    ListItem(
        headlineContent = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = subtitle?.let { { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
        leadingContent = { Art(art, artwork, Modifier.size(48.dp)) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                end()
                ActionsMenu(title, actions)
            }
        },
        modifier = if (onOpen == null) modifier else modifier.clickable(onClick = onOpen),
    )
}

internal data class Paged<T>(
    val items: List<T>,
    val busy: Boolean,
    val error: Issue?,
    val hasMore: Boolean,
    val load: () -> Unit,
)

internal class PageCache {
    private val snapshots = object : LinkedHashMap<Any, Snapshot<*>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Any, Snapshot<*>>?) = size > 24
    }

    data class Snapshot<T>(
        val rows: List<T>,
        val next: Int?,
        val savedAt: Long = System.nanoTime(),
    )

    // Each call site uses a stable, model-specific key independent of any request in another screen.
    @Suppress("UNCHECKED_CAST")
    fun <T> get(key: Any): Snapshot<T>? = (snapshots[key] as? Snapshot<T>)?.takeIf {
        System.nanoTime() - it.savedAt < 30_000_000_000L
    }

    fun <T> put(key: Any, snapshot: Snapshot<T>) {
        snapshots[key] = snapshot
        while (snapshots.values.sumOf { it.rows.size } > 4_000) snapshots.remove(snapshots.keys.first())
    }

    fun clear() = snapshots.clear()
}

@Composable
internal fun <T> rememberPaged(
    key: Any,
    delayMs: Long = 0,
    cache: PageCache? = null,
    request: suspend (Int) -> Page<T>,
): Paged<T> {
    val snapshot = remember(key) { cache?.get<T>(key) }
    var entries by remember(key) { mutableStateOf(snapshot?.rows.orEmpty()) }
    var next by remember(key) { mutableStateOf(if (snapshot == null) 0 else snapshot.next) }
    var requested by remember(key) { mutableIntStateOf(0) }
    var busy by remember(key) { mutableStateOf(snapshot == null) }
    var error by remember(key) { mutableStateOf<Issue?>(null) }
    val fetch by rememberUpdatedState(request)
    LaunchedEffect(key, requested) {
        if (requested == 0 && snapshot != null) return@LaunchedEffect
        val offset = next ?: return@LaunchedEffect
        busy = true
        error = null
        try {
            if (offset == 0 && delayMs > 0) delay(delayMs)
            val page = fetch(offset)
            entries = entries + page.items
            next = page.nextOffset?.takeIf { it > offset }
            cache?.put(key, PageCache.Snapshot(entries, next))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.issue()
        } finally {
            busy = false
        }
    }
    return Paged(entries, busy, error, next != null) {
        if (!busy && next != null) {
            busy = true
            requested++
        }
    }
}

@Composable
internal fun <T> PageEnd(page: Paged<T>, showEmpty: Boolean = true, auto: Boolean = false) {
    if (auto && !page.busy && page.hasMore && page.error == null) {
        LaunchedEffect(page.items.size) { page.load() }
    }
    when {
        page.error != null -> ErrorNotice(page.error, page.load)
        page.busy -> Loading()
        page.hasMore -> TextButton(onClick = page.load, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(stringResource(R.string.load_more))
        }
        page.items.isEmpty() && showEmpty -> Message(stringResource(R.string.nothing_here))
    }
}
