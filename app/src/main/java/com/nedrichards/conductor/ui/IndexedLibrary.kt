// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.ui

import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nedrichards.conductor.BuildConfig
import com.nedrichards.conductor.R
import com.nedrichards.conductor.domain.Issue
import com.nedrichards.conductor.domain.MusicItem
import com.nedrichards.conductor.domain.Page
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

private const val BrowsePageSize = 40
private const val LetterScanSize = 16

private data class AlphabetPosition(val index: Int, val offset: Int, val letter: Char)

@Composable
internal fun IndexedLibrary(
    albums: Boolean,
    descending: Boolean,
    state: LazyGridState,
    fetch: suspend (Int, Int) -> Page<MusicItem>,
    itemContent: @Composable (MusicItem) -> Unit,
) {
    val request by rememberUpdatedState(fetch)
    val pages = remember { mutableStateMapOf<Int, List<MusicItem>>() }
    var total by remember { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf<Issue?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var jump by remember { mutableStateOf<Char?>(null) }
    var jumpError by remember { mutableStateOf<Issue?>(null) }
    var jumpRetry by remember { mutableIntStateOf(0) }
    var fingerLetter by remember { mutableStateOf<Char?>(null) }
    var alphabetPosition by remember { mutableStateOf<AlphabetPosition?>(null) }

    LaunchedEffect(state) {
        snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }.collect { (index, offset) ->
            val landed = alphabetPosition
            if (landed != null && (landed.index != index || landed.offset != offset)) {
                alphabetPosition = null
            }
        }
    }

    LaunchedEffect(state, retry) {
        snapshotFlow {
            val first = state.firstVisibleItemIndex / BrowsePageSize * BrowsePageSize
            val lastVisible = state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: first
            val last = minOf(lastVisible + 6, (total ?: 1) - 1) / BrowsePageSize * BrowsePageSize
            if (total == null) listOf(0) else (first..last step BrowsePageSize).toList()
        }.collectLatest { offsets ->
            error = null
            try {
                for (offset in offsets) {
                    if (offset in pages) continue
                    val page = request(offset, BrowsePageSize)
                    pages[offset] = page.items
                    total = page.total ?: page.nextOffset ?: (offset + page.items.size)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.issue()
            }
        }
    }

    val count = total
    val letterOffsets = remember(count) { mutableMapOf<Char, Int?>() }
    LaunchedEffect(jump, jumpRetry, count) {
        val letter = jump ?: return@LaunchedEffect
        val size = count ?: return@LaunchedEffect
        jumpError = null
        val startedAt = if (BuildConfig.DEBUG) SystemClock.elapsedRealtime() else 0L
        var probes = 0
        // Nearby swipes resolve from the local page immediately. Coalesce remote probes while dragging.
        val cached = pages.entries.firstNotNullOfOrNull { (offset, items) ->
            val index = items.indexOfFirst { it.indexLetter() == letter }
            (offset + index).takeIf { index > 0 || index == 0 && offset == 0 }
        }
        try {
            val target = if (letter in letterOffsets) letterOffsets[letter] else {
                val offset = cached ?: run {
                    if (fingerLetter != null) delay(90)
                    findLetterOffset(letter, size, descending, scan = { start, limit ->
                        val pageOffset = start / BrowsePageSize * BrowsePageSize
                        val localStart = start - pageOffset
                        val cachedPage = pages[pageOffset]
                        if (cachedPage != null && localStart + limit <= cachedPage.size) {
                            cachedPage.subList(localStart, localStart + limit)
                        } else {
                            probes++
                            request(start, limit).items
                        }
                    }) { index ->
                        pages[index / BrowsePageSize * BrowsePageSize]?.getOrNull(index % BrowsePageSize)
                            ?: run {
                                probes++
                                request(index, 1).items.firstOrNull()
                            }
                    }
                }
                letterOffsets[letter] = offset
                offset
            }
            target?.let {
                state.scrollToItem(it)
                alphabetPosition = AlphabetPosition(
                    state.firstVisibleItemIndex,
                    state.firstVisibleItemScrollOffset,
                    letter,
                )
            }
            if (BuildConfig.DEBUG) {
                val elapsed = SystemClock.elapsedRealtime() - startedAt
                Log.d("ConductorTiming", "Alphabet jump items=$size probes=$probes found=${target != null} elapsedMs=$elapsed")
            }
            jump = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            jumpError = failure.issue()
        }
    }

    when {
        count == null && error != null -> ErrorNotice(requireNotNull(error)) { retry++ }
        count == null -> Loading()
        count == 0 -> Message(stringResource(R.string.nothing_here))
        else -> Column(Modifier.fillMaxSize()) {
            error?.let { issue -> ErrorNotice(issue) { retry++ } }
            jumpError?.let { issue -> ErrorNotice(issue) { jumpRetry++ } }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                Row(Modifier.fillMaxSize()) {
                    LazyVerticalGrid(
                        columns = if (albums) GridCells.Adaptive(146.dp) else GridCells.Fixed(1),
                        state = state,
                        modifier = Modifier.weight(1f).fillMaxHeight().testTag("indexed-library"),
                        contentPadding = if (albums) PaddingValues(start = 16.dp, top = 12.dp, bottom = 16.dp)
                            else PaddingValues(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(if (albums) 12.dp else 0.dp),
                    ) {
                        items(count) { index ->
                            val item = pages[index / BrowsePageSize * BrowsePageSize]?.getOrNull(index % BrowsePageSize)
                            if (item != null) itemContent(item)
                            else Box(
                                if (albums) Modifier.fillMaxWidth().aspectRatio(0.8f)
                                else Modifier.fillMaxWidth().height(72.dp),
                            )
                        }
                    }
                    val visibleLetter by remember(state, pages) {
                        derivedStateOf {
                            val index = state.firstVisibleItemIndex
                            pages[index / BrowsePageSize * BrowsePageSize]
                                ?.getOrNull(index % BrowsePageSize)?.indexLetter()
                        }
                    }
                    Box(Modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {
                        AlphabetRail(
                            letters = if (descending) "ZYXWVUTSRQPONMLKJIHGFEDCBA" else "ABCDEFGHIJKLMNOPQRSTUVWXYZ",
                            active = fingerLetter ?: alphabetPosition?.letter ?: visibleLetter,
                            onJump = { jump = it },
                            onTouch = { fingerLetter = it },
                        )
                    }
                }
                val visiblePage by remember(state) {
                    derivedStateOf { state.firstVisibleItemIndex / BrowsePageSize * BrowsePageSize }
                }
                if ((visiblePage !in pages && error == null) ||
                    (jump != null && jumpError == null && fingerLetter == null)
                ) {
                    CircularProgressIndicator(Modifier.align(Alignment.Center).size(24.dp), strokeWidth = 2.dp)
                }
                fingerLetter?.let { letter ->
                    Surface(
                        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 56.dp).size(48.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        shape = CircleShape,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(letter.toString(), style = MaterialTheme.typography.titleLarge,
                                modifier = Modifier.clearAndSetSemantics {})
                        }
                    }
                }
            }
        }
    }
}

private fun MusicItem.indexLetter(): Char =
    (sortName?.takeUnless(String::isBlank) ?: title).firstOrNull()?.uppercaseChar() ?: '\u0000'

internal suspend fun findLetterOffset(
    letter: Char,
    count: Int,
    descending: Boolean,
    scan: (suspend (start: Int, limit: Int) -> List<MusicItem>)? = null,
    itemAt: suspend (Int) -> MusicItem?,
): Int? {
    var low = 0
    var high = count
    var match: Int? = null
    while (low < high) {
        if (scan != null && high - low <= LetterScanSize) {
            val first = scan(low, high - low).indexOfFirst { it.indexLetter() == letter }
            return if (first < 0) match else low + first
        }
        val middle = low + (high - low) / 2
        val initial = itemAt(middle)?.indexLetter() ?: return null
        val before = if (descending) initial > letter else initial < letter
        if (before) {
            low = middle + 1
        } else {
            high = middle
            match = middle.takeIf { initial == letter }
        }
    }
    return match
}

@Composable
private fun AlphabetRail(
    letters: String,
    active: Char?,
    onJump: (Char) -> Unit,
    onTouch: (Char?) -> Unit,
) {
    val jump by rememberUpdatedState(onJump)
    val touch by rememberUpdatedState(onTouch)
    val description = stringResource(R.string.library_alphabet_index)
    val actionFormat = stringResource(R.string.library_jump_to_letter)
    Column(
        Modifier.width(48.dp).heightIn(max = 468.dp).fillMaxHeight()
            .testTag("library-alphabet")
            .semantics {
                contentDescription = description
                customActions = letters.map { letter ->
                    CustomAccessibilityAction(actionFormat.format(letter)) {
                        jump(letter)
                        true
                    }
                }
            }
            .pointerInput(letters) {
                fun letterAt(y: Float): Char =
                    letters[(y / size.height * letters.length).toInt().coerceIn(letters.indices)]
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    var selected = letterAt(down.position.y)
                    touch(selected)
                    jump(selected)
                    try {
                        do {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            val next = letterAt(change.position.y)
                            if (change.pressed && next != selected) {
                                selected = next
                                touch(selected)
                                jump(selected)
                            }
                            change.consume()
                        } while (change.pressed)
                    } finally {
                        touch(null)
                    }
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for ((index, letter) in letters.withIndex()) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val selected = active == letter
                val density = LocalDensity.current
                val showGlyph = maxHeight >= 9.dp || index % 2 == 0 || selected
                val scaledFont = ((maxHeight * 0.8f).coerceIn(6.dp, 12.dp).value / density.fontScale).sp
                val scaledLine = (maxHeight.coerceAtLeast(1.dp).value / density.fontScale).sp
                if (showGlyph) {
                    Surface(
                        shape = CircleShape,
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surface,
                        contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                    ) {
                        Text(
                            text = letter.toString(),
                            modifier = Modifier.padding(horizontal = 5.dp).clearAndSetSemantics {},
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = scaledFont,
                            lineHeight = scaledLine,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
